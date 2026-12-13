package com.example.webdavplayer.ui.player

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.Player
import com.example.webdavplayer.common.Result
import com.example.webdavplayer.data.network.NetworkMonitor
import com.example.webdavplayer.data.remote.WebDavClient
import com.example.webdavplayer.data.player.ImageSampling
import com.example.webdavplayer.domain.model.PlayableMedia
import com.example.webdavplayer.domain.model.EngineListener
import com.example.webdavplayer.domain.model.EngineType
import com.example.webdavplayer.domain.model.MediaType
import com.example.webdavplayer.domain.model.PlayMode
import com.example.webdavplayer.domain.model.PlaybackState
import com.example.webdavplayer.domain.model.PlaybackPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resumeWithException
import com.example.webdavplayer.domain.model.PlaylistItem
import com.example.webdavplayer.domain.player.PlaylistController
import com.example.webdavplayer.domain.repository.PlayerRepository
import com.example.webdavplayer.domain.repository.PlaylistRepository
import com.example.webdavplayer.domain.usecase.ClearProgressUseCase
import com.example.webdavplayer.domain.usecase.PlayMediaUseCase
import com.example.webdavplayer.domain.usecase.ReplacePlaybackQueueUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.TimeoutCancellationException
import java.io.File
import okhttp3.Request
import javax.inject.Inject

/**
 * 播放页 ViewModel（方案 C：视频直连，去掉 MediaSession / MediaController / PlaybackService）。
 *
 * - 引擎（ExoPlayerEngine）由 [PlayerRepository] 单例持有，UI 直接操作；
 * - 视频渲染：PlayerSurface 直接绑定 [PlayerRepository.getPlayer] 返回的 ExoPlayer 实例；
 * - 播放状态/进度：由引擎 [EngineListener] 回调驱动（ExoPlayerEngine 内部 200ms 进度回调）。
 */
@HiltViewModel
class PlayerViewModel @Inject constructor(
    private val playerRepository: PlayerRepository,
    private val playlistRepository: PlaylistRepository,
    private val playlistController: PlaylistController,
    private val playMedia: PlayMediaUseCase,
    private val replacePlaybackQueue: ReplacePlaybackQueueUseCase,
    private val clearProgress: ClearProgressUseCase,
    private val networkMonitor: NetworkMonitor,
    private val webDavClient: WebDavClient,
    @ApplicationContext private val context: Context,
) : ViewModel() {

    private val _title = MutableStateFlow("")
    val title: StateFlow<String> = _title.asStateFlow()

    private val _state = MutableStateFlow<PlaybackState>(PlaybackState.IDLE)
    val state: StateFlow<PlaybackState> = _state.asStateFlow()

    private val _position = MutableStateFlow(0L)
    val position: StateFlow<Long> = _position.asStateFlow()

    private val _duration = MutableStateFlow(0L)
    val duration: StateFlow<Long> = _duration.asStateFlow()

    private val _engineType = MutableStateFlow<EngineType>(EngineType.MEDIA3)
    val engineType: StateFlow<EngineType> = _engineType.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    val playbackPreferences: StateFlow<PlaybackPreferences> = playerRepository.observePlaybackPreferences()
        .reportFailures("播放偏好读取失败，请恢复存储后重试")
        .stateIn(viewModelScope, SharingStarted.Eagerly, PlaybackPreferences())

    /** 当前播放倍速（1.0 = 正常）。 */
    private val _speed = MutableStateFlow(1.0f)
    val speed: StateFlow<Float> = _speed.asStateFlow()

    /** 当前媒体类型（用于视频手势层门控 / 图片查看分支）。 */
    private val _currentMediaType = MutableStateFlow(MediaType.OTHER)
    val currentMediaType: StateFlow<MediaType> = _currentMediaType.asStateFlow()

    /** 底层 ExoPlayer 实例（PlayerSurface 直接绑定渲染；引擎 prepare 后才非空）。 */
    private val _player = MutableStateFlow<Player?>(null)
    val player: StateFlow<Player?> = _player.asStateFlow()

    /** 当前图片的 Bitmap（图片查看分支）。 */
    private val _imageBitmap = MutableStateFlow<Bitmap?>(null)
    val imageBitmap: StateFlow<Bitmap?> = _imageBitmap.asStateFlow()

    /** 视频原始宽高比（width/height，0 表示未知/纯音频），用于 PlayerSurface aspectRatio 适配防拉伸。 */
    private val _videoAspect = MutableStateFlow(0f)
    val videoAspect: StateFlow<Float> = _videoAspect.asStateFlow()

    /** 当前正在播放的列表项 ID（用于 UI 高亮当前播放项）。 */
    private val _currentItemId = MutableStateFlow<String?>(null)
    val currentItemId: StateFlow<String?> = _currentItemId.asStateFlow()

    val items: StateFlow<List<PlaylistItem>> = playlistRepository.observeItems()
        .reportFailures("播放队列读取失败，请恢复存储后重试")
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val mode: StateFlow<PlayMode> = playlistRepository.observeMode()
        .reportFailures("播放模式读取失败，请恢复存储后重试")
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), PlayMode.SEQUENTIAL)

    /** 网络连接状态（UI 用来显示离线提示）。 */
    val isOnline: StateFlow<Boolean> = networkMonitor.isOnline

    /** 当前 playItem 协程（用于防重入取消）。 */
    private var playJob: Job? = null
    /** 图片下载协程（#25：快速切图时取消旧协程，避免旧图晚返回覆盖新图）。 */
    private var imageJob: Job? = null
    private var mediaGeneration = 0L
    private var preparingMedia = false
    private val _playRequested = MutableStateFlow(false)
    val playRequested: StateFlow<Boolean> = _playRequested.asStateFlow()
    private var selectedItem: PlaylistItem? = null
    private var cleared = false
    private var queueSelectionJob: Job? = null
    private var queueSelectionGeneration = 0L

    /** 引擎事件监听（方案 C：直连引擎后由它驱动状态/进度/自然结束）。 */
    private val engineListener = object : EngineListener {
        override fun onStateChange(state: PlaybackState) {
            if (!cleared && _currentMediaType.value != MediaType.IMAGE) _state.value = state
        }

        override fun onProgress(positionMs: Long, durationMs: Long) {
            _position.value = positionMs
            if (durationMs > 0) _duration.value = durationMs
        }

        override fun onEnded() {
            // 自然结束：按播放模式计算下一首并自动播放（原 PlaybackService 职责）
            val next = playlistController.onItemEnded()
            if (next != null) playItem(next) else _state.value = PlaybackState.ENDED
        }

        override fun onError(throwable: Throwable) {
            if (cleared || throwable is CancellationException) return
            _state.value = PlaybackState.ERROR
            _errorMessage.value = "播放失败，请检查连接或媒体格式后重试"
        }

        override fun onVideoSizeChanged(width: Int, height: Int) {
            _videoAspect.value = if (height > 0) width.toFloat() / height else 0f
        }
    }

    init {
        _engineType.value = playerRepository.getEngineType()
        playerRepository.setListener(engineListener)
        _state.value = playerRepository.getState()
        _position.value = playerRepository.getCurrentPosition()
        _duration.value = playerRepository.getDurationMs()
        observeSafely("播放器状态订阅读取失败") {
            playerRepository.observePlayer().collect { _player.value = it }
        }
        observeSafely("播放倍速订阅读取失败") {
            playerRepository.observeSpeed().collect { _speed.value = it }
        }
        observeSafely("播放队列订阅读取失败，请恢复存储后重试") {
            playlistRepository.observeItems().collect { items ->
                playlistController.sync(items)
                // 清空队列同时结束自有任务与会话，避免迷你栏消失后仍继续出声。
                if (items.isEmpty()) {
                    ++mediaGeneration
                    preparingMedia = false
                    _playRequested.value = false
                    selectedItem = null
                    playJob?.cancel()
                    imageJob?.cancel()
                    playJob = null
                    imageJob = null
                    playerRepository.release()
                    _currentItemId.value = null
                    _currentMediaType.value = MediaType.OTHER
                    _title.value = ""
                    _player.value = null
                    _imageBitmap.value = null
                    _position.value = 0L
                    _duration.value = 0L
                    _videoAspect.value = 0f
                    // 空队列成功快照不能抹掉并行偏好订阅刚报告的读取错误。
                    _state.value = PlaybackState.IDLE
                }
            }
        }
        observeSafely("播放模式订阅读取失败，请恢复存储后重试") {
            playlistRepository.observeMode().collect { playlistController.setMode(it) }
        }
    }

    /** 不发出替代数据：读取失败保留最后成功快照，尤其不能用空队列触发 release。 */
    private fun <T> Flow<T>.reportFailures(message: String): Flow<T> = catch { error ->
        reportObservationFailure(error, message)
    }

    private fun observeSafely(message: String, observe: suspend () -> Unit) = viewModelScope.launch {
        try {
            observe()
        } catch (error: Exception) {
            reportObservationFailure(error, message)
        }
    }

    private fun reportObservationFailure(error: Throwable, message: String) {
        if (error is CancellationException) throw error
        _errorMessage.value = message
    }

    /** 下载可跨服务器；等 UI 队列也已切换后统一启播，再导航，避免旧队列自动抢播。 */
    fun playFromDownloads(item: PlaylistItem, onReady: () -> Unit) {
        queueSelectionJob?.cancel()
        val selectionGeneration = ++queueSelectionGeneration
        queueSelectionJob = viewModelScope.launch {
            try {
                replacePlaybackQueue(item)
                withTimeout(10_000) {
                    items.first { queue -> queue.any { it.id == item.id && it.serverId == item.serverId } }
                }
                currentCoroutineContext().ensureActive()
                if (selectionGeneration != queueSelectionGeneration) return@launch
                playItem(item)
                onReady()
            } catch (timeout: TimeoutCancellationException) {
                if (selectionGeneration == queueSelectionGeneration) {
                    engineListener.onError(IOException("播放队列切换超时", timeout))
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (selectionGeneration == queueSelectionGeneration) engineListener.onError(error)
            }
        }
    }

    /** 播放某一列表项（方案 C：直连引擎，无 MediaController 中转）。 */
    fun playItem(item: PlaylistItem) {
        ++queueSelectionGeneration
        val generation = ++mediaGeneration
        playJob?.cancel()
        imageJob?.cancel()
        imageJob = null
        selectedItem = item
        preparingMedia = true
        _playRequested.value = true
        _errorMessage.value = null
        _state.value = PlaybackState.PREPARING
        _title.value = item.name
        _currentItemId.value = item.id
        _currentMediaType.value = item.mediaType
        // 切歌清空旧画面状态——PlayerSurface/loading 分支不再看到上次残留
        _player.value = null
        _position.value = 0L
        _duration.value = 0L
        _videoAspect.value = 0f
        // 清掉旧图片 Bitmap——避免切到视频后旧 Bitmap 内存不释放
        _imageBitmap.value = null
        playJob = viewModelScope.launch {
            try {
                playerRepository.release()
                val result = playMedia(item) { generation == mediaGeneration && _playRequested.value }
                currentCoroutineContext().ensureActive()
                if (generation != mediaGeneration) return@launch
                when (result) {
                    is Result.Success -> {
                        if (result.data.mediaType == MediaType.IMAGE) {
                            _player.value = null
                            loadImage(result.data, generation)
                        } else {
                            _player.value = playerRepository.getPlayer()
                        }
                    }
                    is Result.Error -> {
                        if (result.throwable is CancellationException) throw result.throwable
                        engineListener.onError(result.throwable)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (generation == mediaGeneration) engineListener.onError(error)
            } finally {
                if (generation == mediaGeneration) preparingMedia = false
            }
        }
    }

    /** 图片复用解析时的配置快照；远端先限量落盘，再按像素预算采样。 */
    private fun loadImage(media: PlayableMedia, generation: Long) {
        imageJob?.cancel()
        _imageBitmap.value = null
        _state.value = PlaybackState.PREPARING
        imageJob = viewModelScope.launch {
            var unownedBitmap: Bitmap? = null
            try {
                val bitmap = if (media.uri.startsWith("http://", true) || media.uri.startsWith("https://", true)) {
                    downloadImage(media)
                } else {
                    withContext(Dispatchers.IO) {
                        val path = android.net.Uri.parse(media.uri).let { if (it.scheme == "file") it.path else media.uri }
                            ?: throw IOException("图片路径无效")
                        val decodeContext = currentCoroutineContext()
                        decodeImage(File(path)) { decodeContext.ensureActive() }.also { unownedBitmap = it }
                    }
                }
                unownedBitmap = bitmap
                currentCoroutineContext().ensureActive()
                if (generation != mediaGeneration) return@launch
                _imageBitmap.value = bitmap
                unownedBitmap = null
                _state.value = PlaybackState.PLAYING
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (generation == mediaGeneration) {
                    _state.value = PlaybackState.ERROR
                    _errorMessage.value = "图片加载失败，请检查连接或图片格式后重试"
                }
            } finally {
                unownedBitmap?.recycle()
            }
        }
    }

    private val imageDecodeLock = Any()

    private fun decodeImage(file: File, checkActive: () -> Unit): Bitmap = synchronized(imageDecodeLock) {
        checkActive()
        if (file.length() > ImageSampling.MAX_ENCODED_BYTES) throw IOException("图片文件过大")
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        val options = BitmapFactory.Options().apply {
            inSampleSize = ImageSampling.sampleSize(bounds.outWidth, bounds.outHeight)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        checkActive()
        val bitmap = BitmapFactory.decodeFile(file.path, options) ?: throw IOException("图片无法解码")
        if (!ImageSampling.fits(bitmap.width, bitmap.height)) {
            bitmap.recycle()
            throw IOException("图片解码尺寸超出限制")
        }
        try { checkActive() } catch (cancelled: CancellationException) {
            bitmap.recycle()
            throw cancelled
        }
        bitmap
    }

    /** OkHttp IO 回调中流式落盘和解码；取消关闭响应，每次读取检查取消并最终删除临时文件。 */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private suspend fun downloadImage(media: PlayableMedia): Bitmap {
        val config = media.serverConfig ?: throw IllegalStateException("图片缺少解析配置快照")
        require(config.id == media.serverId) { "图片与配置归属不一致" }
        val client = webDavClient.connect(config).streamingHttpClient()
        currentCoroutineContext().ensureActive()
        val request = Request.Builder().url(media.uri).apply {
            media.headers.forEach { (key, value) -> header(key, value) }
        }.build()
        return suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }
                override fun onResponse(call: Call, response: Response) {
                    var temp: File? = null
                    try {
                        val bitmap = response.use {
                            if (!continuation.isActive) throw CancellationException("图片请求已取消")
                            if (!it.isSuccessful) throw IOException("图片请求失败：HTTP ${it.code}")
                            val body = it.body ?: throw IOException("图片响应为空")
                            if (body.contentLength() > ImageSampling.MAX_ENCODED_BYTES) throw IOException("图片文件过大")
                            val file = File.createTempFile("image-", ".part", context.cacheDir)
                            temp = file
                            body.byteStream().use { input ->
                                file.outputStream().use { output ->
                                    ImageSampling.copyLimited(input, output) {
                                        if (!continuation.isActive) throw CancellationException("图片请求已取消")
                                    }
                                }
                            }
                            if (!continuation.isActive) throw CancellationException("图片请求已取消")
                            decodeImage(file) {
                                if (!continuation.isActive) throw CancellationException("图片请求已取消")
                            }
                        }
                        if (continuation.isActive) {
                            continuation.resume(bitmap) { bitmap.recycle() }
                        } else bitmap.recycle()
                    } catch (error: Exception) {
                        if (continuation.isActive) continuation.resumeWithException(error)
                    } finally {
                        temp?.delete()
                    }
                }
            })
        }
    }

    fun play() {
        _playRequested.value = true
        if (!preparingMedia) playerRepository.play()
    }

    fun pause() {
        _playRequested.value = false
        if (!preparingMedia) playerRepository.pause()
    }

    fun seekTo(ms: Long) {
        if (!preparingMedia && _currentMediaType.value != MediaType.IMAGE) playerRepository.seekTo(ms)
    }

    fun togglePlay() {
        if (if (preparingMedia) _playRequested.value else playerRepository.getPlayWhenReady()) pause() else play()
    }

    /** 设置播放倍速。 */
    fun setSpeed(speed: Float) {
        if (!speed.isFinite() || speed !in PlaybackPreferences.MIN_SPEED..PlaybackPreferences.MAX_SPEED) {
            _errorMessage.value = "播放倍速必须在 0.25 至 3.0 之间"
            return
        }
        playerRepository.setSpeed(speed)
        _speed.value = speed
    }

    fun next() {
        viewModelScope.launch { playNext() }
    }

    fun previous() {
        viewModelScope.launch {
            val prev = playlistController.previous()
            if (prev != null) playItem(prev)
        }
    }

    private suspend fun playNext() {
        val next = playlistController.next()
        if (next != null) {
            playItem(next)
        } else {
            // SEQUENTIAL 模式末尾：暂停底层引擎避免 UI 显示 ENDED 但实际还在播末首
            playerRepository.pause()
            _state.value = PlaybackState.ENDED
        }
    }

    fun setMode(mode: PlayMode) {
        viewModelScope.launch { playlistRepository.setMode(mode) }
    }

    /** 应用内切换内核（§1.2）。 */
    fun switchEngine(type: EngineType) {
        viewModelScope.launch {
            try {
                playerRepository.setEngineType(type)
                _engineType.value = playerRepository.getEngineType()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                engineListener.onError(error)
            }
        }
    }

    fun setPlaybackPreferences(preferences: PlaybackPreferences) {
        viewModelScope.launch {
            try {
                playerRepository.setPlaybackPreferences(preferences)
                _engineType.value = preferences.engineType
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                engineListener.onError(error)
            }
        }
    }

    fun clearError() { _errorMessage.value = null }

    /**
     * 清除当前项的播放进度断点并“从头播放”（C3 UI 菜单项）。
     */
    fun clearProgressAndRestart() {
        val item = selectedItem ?: return
        val generation = mediaGeneration
        viewModelScope.launch {
            try {
                clearProgress(item.serverId, item.path)
                currentCoroutineContext().ensureActive()
                if (generation != mediaGeneration || selectedItem != item) return@launch
                seekTo(0)
                play()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (generation == mediaGeneration) engineListener.onError(error)
            }
        }
    }

    override fun onCleared() {
        cleared = true
        ++mediaGeneration
        try {
            playJob?.cancel()
            imageJob?.cancel()
            playerRepository.releaseIfOwned(engineListener)
        } catch (_: Exception) {
            _errorMessage.value = "播放器会话释放失败"
        } finally {
            _player.value = null
            _imageBitmap.value = null
            // Activity ViewModel 真正结束才走这里；旋转沿用原 VM，页面导航也不会清理 VM。
            super.onCleared()
        }
    }
}
