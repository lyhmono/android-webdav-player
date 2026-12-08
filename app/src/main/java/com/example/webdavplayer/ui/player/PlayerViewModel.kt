package com.example.webdavplayer.ui.player

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.Player
import com.example.webdavplayer.common.Result
import com.example.webdavplayer.data.network.NetworkMonitor
import com.example.webdavplayer.data.remote.WebDavClient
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
import com.example.webdavplayer.domain.repository.ServerRepository
import com.example.webdavplayer.domain.usecase.ClearProgressUseCase
import com.example.webdavplayer.domain.usecase.PlayMediaUseCase
import com.example.webdavplayer.domain.usecase.ReplacePlaybackQueueUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.withContext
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
    private val serverRepository: ServerRepository,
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

    val playbackPreferences: StateFlow<PlaybackPreferences> = playerRepository.observePlaybackPreferences()
        .stateIn(viewModelScope, SharingStarted.Eagerly, PlaybackPreferences())
    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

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
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val mode: StateFlow<PlayMode> = playlistRepository.observeMode()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), PlayMode.SEQUENTIAL)

    /** 网络连接状态（UI 用来显示离线提示）。 */
    val isOnline: StateFlow<Boolean> = networkMonitor.isOnline

    /** 当前 playItem 协程（用于防重入取消）。 */
    private var playJob: Job? = null
    /** 图片下载协程（#25：快速切图时取消旧协程，避免旧图晚返回覆盖新图）。 */
    private var imageJob: Job? = null
    private var mediaGeneration = 0L
    private var cleared = false
    private var queueSelectionJob: Job? = null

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
        viewModelScope.launch {
            playerRepository.observePlayer().collect { _player.value = it }
        }
        viewModelScope.launch {
            playerRepository.observeSpeed().collect { _speed.value = it }
        }
        viewModelScope.launch {
            playlistRepository.observeItems().collect { items ->
                playlistController.sync(items)
                // 清空队列同时结束自有任务与会话，避免迷你栏消失后仍继续出声。
                if (items.isEmpty()) {
                    ++mediaGeneration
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
                    _errorMessage.value = null
                    _state.value = PlaybackState.IDLE
                }
            }
        }
        viewModelScope.launch {
            playlistRepository.observeMode().collect { playlistController.setMode(it) }
        }
    }

    /** 下载可跨服务器；等 UI 队列也已切换后统一启播，再导航，避免旧队列自动抢播。 */
    fun playFromDownloads(item: PlaylistItem, onReady: () -> Unit) {
        queueSelectionJob?.cancel()
        queueSelectionJob = viewModelScope.launch {
            try {
                replacePlaybackQueue(item)
                items.first { queue -> queue.any { it.id == item.id && it.serverId == item.serverId } }
                currentCoroutineContext().ensureActive()
                playItem(item)
                onReady()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                engineListener.onError(error)
            }
        }
    }

    /** 播放某一列表项（方案 C：直连引擎，无 MediaController 中转）。 */
    fun playItem(item: PlaylistItem) {
        val generation = ++mediaGeneration
        playJob?.cancel()
        imageJob?.cancel()
        imageJob = null
        playerRepository.pause()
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
                val result = playMedia(item)
                currentCoroutineContext().ensureActive()
                if (generation != mediaGeneration) return@launch
                when (result) {
                    is Result.Success -> {
                        if (result.data.mediaType == MediaType.IMAGE) {
                            _player.value = null
                            loadImage(result.data.uri, result.data.headers, result.data.serverId, generation)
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
            }
        }
    }

    /** 下载 WebDAV 图片并解码为 Bitmap（复用共享 OkHttp：自签信任 + Digest 鉴权）。 */
    private fun loadImage(
        uri: String,
        headers: Map<String, String>,
        serverId: String,
        generation: Long,
    ) {
        imageJob?.cancel()
        _imageBitmap.value = null
        _state.value = PlaybackState.PREPARING
        imageJob = viewModelScope.launch {
            try {
                val bitmap = if (uri.startsWith("http://", true) || uri.startsWith("https://", true)) {
                    downloadImage(uri, headers, serverId)
                } else {
                    withContext(Dispatchers.IO) {
                        val path = android.net.Uri.parse(uri).let { if (it.scheme == "file") it.path else uri }
                        BitmapFactory.decodeFile(path) ?: throw IOException("图片无法解码")
                    }
                }
                currentCoroutineContext().ensureActive()
                if (generation != mediaGeneration) return@launch
                _imageBitmap.value = bitmap
                _state.value = PlaybackState.PLAYING
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (generation == mediaGeneration) {
                    _state.value = PlaybackState.ERROR
                    _errorMessage.value = "图片加载失败，请检查连接或图片格式后重试"
                }
            }
        }
    }

    /** 请求随协程取消；OkHttp 的 IO 回调中解码，不阻塞主线程，不记录鉴权头。 */
    private suspend fun downloadImage(uri: String, headers: Map<String, String>, serverId: String): Bitmap {
        // 按图片所属服务器取会话客户端：旧实现用「最近一次 connect」的全局客户端，
        // 在跨服务器浏览时可能带着另一台服务器的凭据。
        // connect 是挂起函数，必须在 suspendCancellableCoroutine 之外解析。
        val config = serverRepository.getById(serverId)
            ?: throw IllegalStateException("找不到服务器配置：$serverId")
        val client = webDavClient.connect(config).streamingHttpClient()
        val request = Request.Builder().url(uri).apply {
            headers.forEach { (key, value) -> header(key, value) }
        }.build()
        return suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWithException(e)
                }
                override fun onResponse(call: Call, response: Response) {
                    try {
                        val bitmap = response.use {
                            if (!it.isSuccessful) throw IOException("图片请求失败：HTTP ${it.code}")
                            it.body?.byteStream()?.use(BitmapFactory::decodeStream)
                                ?: throw IOException("图片无法解码")
                        }
                        if (continuation.isActive) continuation.resumeWith(kotlin.Result.success(bitmap))
                        else bitmap.recycle()
                    } catch (error: Exception) {
                        continuation.resumeWithException(error)
                    }
                }
            })
        }
    }

    fun play() = playerRepository.play()

    fun pause() = playerRepository.pause()

    fun seekTo(ms: Long) = playerRepository.seekTo(ms)

    fun togglePlay() {
        if (playerRepository.getPlayWhenReady()) pause() else play()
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
        val item = playlistController.current() ?: return
        viewModelScope.launch {
            clearProgress(item.serverId, item.path)
            seekTo(0)
            play()
        }
    }

    override fun onCleared() {
        cleared = true
        ++mediaGeneration
        playJob?.cancel()
        imageJob?.cancel()
        playerRepository.clearListener(engineListener)
        _player.value = null
        _imageBitmap.value = null
        // 单例会话继续持有播放器；只解绑本页面监听，旧页面不能清掉新页面监听。
        super.onCleared()
    }
}
