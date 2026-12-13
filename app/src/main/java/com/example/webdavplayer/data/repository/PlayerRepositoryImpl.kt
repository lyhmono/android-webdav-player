package com.example.webdavplayer.data.repository

import android.content.Context
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.example.webdavplayer.data.player.ExoPlayerEngine
import com.example.webdavplayer.data.player.PlaybackSession
import com.example.webdavplayer.data.player.PlayerEngineFactory
import com.example.webdavplayer.data.remote.WebDavClient
import com.example.webdavplayer.domain.model.EngineListener
import com.example.webdavplayer.domain.model.EngineType
import com.example.webdavplayer.domain.model.MediaType
import com.example.webdavplayer.domain.model.PlayableMedia
import com.example.webdavplayer.domain.model.PlaybackPreferences
import com.example.webdavplayer.domain.model.PlaybackState
import com.example.webdavplayer.domain.repository.PlayerRepository
import com.example.webdavplayer.domain.repository.SettingsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/** 单例播放所有者：播放器操作在主线程，挂起的连接/偏好操作用锁和代次隔离。 */
@UnstableApi
@Singleton
class PlayerRepositoryImpl @Inject constructor(
    private val webDavClient: WebDavClient,
    private val settingsRepository: SettingsRepository,
    private val playerEngineFactory: PlayerEngineFactory,
    @ApplicationContext private val context: Context,
) : PlayerRepository {
    private val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    private val mutex = Mutex()
    private val requestGeneration = AtomicLong()
    private val player = MutableStateFlow<Player?>(null)
    private val speed = MutableStateFlow(1f)
    private var listener: EngineListener? = null
    // 绑定到当前媒体；本地播放不读取连接状态，重配置也不借用浏览页后续切换的客户端。
    private var playbackHttpClient: OkHttpClient? = null
    private val session = PlaybackSession(
        createEngine = { preferences ->
            playerEngineFactory.create(preferences.engineType, context, preferences).also { engine ->
                playbackHttpClient?.let { client -> (engine as? ExoPlayerEngine)?.setOkHttpClient(client) }
            }
        },
        onEngineChanged = { engine -> player.value = engine?.getPlayer() },
    )

    init {
        scope.launch {
            try {
                settingsRepository.observePlaybackPreferences().collect { preferences ->
                    mutex.withLock {
                        try {
                            session.reconfigure(preferences)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            // 会话已发出 ERROR；等用户显式重试，绝不循环重建。
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                notifyError(error)
            }
        }
    }

    override fun observePlaybackPreferences() = settingsRepository.observePlaybackPreferences()
    override fun observePlayer() = player.asStateFlow()
    override fun observeSpeed() = speed.asStateFlow()
    override fun getPlayWhenReady(): Boolean = session.playWhenReady
    override fun getEngineType(): EngineType = EngineType.MEDIA3

    override suspend fun setPlaybackPreferences(preferences: PlaybackPreferences) = withContext(Dispatchers.Main.immediate) {
        mutex.withLock {
            settingsRepository.setPlaybackPreferences(preferences)
            currentCoroutineContext().ensureActive()
            session.reconfigure(preferences)
        }
    }

    override suspend fun setEngineType(type: EngineType) {
        setPlaybackPreferences(settingsRepository.getPlaybackPreferences().copy(engineType = type))
    }

    override suspend fun prepare(media: PlayableMedia) {
        val generation = requestGeneration.incrementAndGet()
        withContext(Dispatchers.Main.immediate) {
            mutex.withLock {
                currentCoroutineContext().ensureActive()
                if (generation != requestGeneration.get()) throw CancellationException("播放请求已被替换")
                var sessionPreparationStarted = false
                try {
                    val preferences = settingsRepository.getPlaybackPreferences()
                    currentCoroutineContext().ensureActive()
                    val httpClient = if (isRemote(media)) {
                        val config = media.serverConfig
                            ?: throw IllegalStateException("远端媒体缺少解析配置快照")
                        require(config.id == media.serverId) { "媒体与配置归属不一致" }
                        // 取该服务器会话的「流式」客户端：读超时更宽松，大文件 seek 不会被
                        // 误判超时中断；且会话绑定 serverId，不会借用其它服务器的凭据。
                        webDavClient.connect(config).streamingHttpClient()
                    } else null
                    currentCoroutineContext().ensureActive()
                    if (generation != requestGeneration.get()) throw CancellationException("播放请求已被替换")
                    playbackHttpClient = httpClient
                    // 远端图片仍需要对应服务器的认证客户端，只跳过音视频解码器。
                    if (media.mediaType == MediaType.IMAGE) {
                        session.release()
                        return@withLock
                    }
                    sessionPreparationStarted = true
                    session.prepare(media, preferences)
                    speed.value = session.speed
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    // 会话准备异常已由 session 报告；连接错误也保留在同一状态快照中。
                    if (!sessionPreparationStarted) session.fail(error)
                    throw error
                }
            }
        }
    }

    override fun play() = session.play()
    override fun pause() = session.pause()
    override fun seekTo(positionMs: Long) = session.seekTo(positionMs)

    override fun setSpeed(speed: Float) {
        session.setSpeed(speed)
        this.speed.value = speed
    }

    override fun setListener(listener: EngineListener?) {
        this.listener = listener
        session.setListener(listener)
    }

    override fun clearListener(listener: EngineListener) {
        if (this.listener === listener) this.listener = null
        session.clearListener(listener)
    }

    override fun releaseIfOwned(listener: EngineListener) {
        if (this.listener !== listener) return
        clearListener(listener)
        release()
    }

    override fun getState(): PlaybackState = session.getState()
    override fun getCurrentPosition(): Long = session.engine?.getCurrentPosition() ?: 0L
    override fun getDurationMs(): Long = session.engine?.getDurationMs() ?: 0L
    override fun getPlayer(): Player? = player.value

    override fun release() {
        requestGeneration.incrementAndGet()
        playbackHttpClient = null
        session.release()
    }

    private fun notifyError(error: Throwable) {
        listener?.onStateChange(PlaybackState.ERROR)
        listener?.onError(error)
    }

    private fun isRemote(media: PlayableMedia): Boolean =
        media.uri.startsWith("https://", true) || media.uri.startsWith("http://", true)
}
