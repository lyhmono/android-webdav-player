package com.example.webdavplayer.domain.repository

import com.example.webdavplayer.domain.model.EngineListener
import com.example.webdavplayer.domain.model.EngineType
import com.example.webdavplayer.domain.model.PlayableMedia
import com.example.webdavplayer.domain.model.PlaybackState

/**
 * 播放控制仓库接口（§4.2 / §6 T09）。
 * 持有当前 [com.example.webdavplayer.domain.player.PlayerEngine] 实例，
 * 应用内切换内核 = release 旧 + Factory.create 新 + prepare 当前媒体。
 */
interface PlayerRepository {
    /** 持久化配置；变更会重建当前会话并保留进度、播放意图和当前倍速。 */
    fun observePlaybackPreferences(): kotlinx.coroutines.flow.Flow<com.example.webdavplayer.domain.model.PlaybackPreferences> =
        kotlinx.coroutines.flow.flowOf(com.example.webdavplayer.domain.model.PlaybackPreferences(engineType = getEngineType()))
    suspend fun setPlaybackPreferences(preferences: com.example.webdavplayer.domain.model.PlaybackPreferences) {
        setEngineType(preferences.engineType)
    }
    /** 重建或释放后同步通知渲染层，不能只在 prepare 后读取一次。 */
    fun observePlayer(): kotlinx.coroutines.flow.Flow<androidx.media3.common.Player?> = kotlinx.coroutines.flow.flowOf(getPlayer())
    fun observeSpeed(): kotlinx.coroutines.flow.Flow<Float> = kotlinx.coroutines.flow.flowOf(1f)
    fun getPlayWhenReady(): Boolean = getState() == PlaybackState.PLAYING
    /** 仅移除仍归属于此监听器的订阅，避免旧页面解绑新页面。 */
    fun clearListener(listener: EngineListener) { if (getState() != PlaybackState.IDLE) setListener(null) }

    /** 当前内核类型。 */
    fun getEngineType(): EngineType

    /**
     * 设置（切换）内核类型并即时重建引擎。
     * 若已有正在播放的媒体，会在新内核上恢复播放（§1.2）。
     */
    suspend fun setEngineType(type: EngineType)

    /** 准备媒体（连接服务器 → 取共享 OkHttp → 内核 prepare）。 */
    suspend fun prepare(media: PlayableMedia)

    fun play()
    fun pause()
    fun seekTo(positionMs: Long)

    /**
     * 设置播放倍速（1.0 = 正常）。倍速作为播放偏好由本仓库持有，
     * 在 [prepare] / [setEngineType] 重建内核后自动重放，保证跨曲目 / 跨内核持续生效。
     */
    fun setSpeed(speed: Float)

    fun setListener(listener: EngineListener?)

    fun getState(): PlaybackState

    /** 获取当前播放引擎实时进度（毫秒），不依赖 MediaController。 */
    fun getCurrentPosition(): Long

    /** 获取当前播放引擎总时长（毫秒），不依赖 MediaController。 */
    fun getDurationMs(): Long

    /** 获取底层 Media3 Player 实例（PlayerSurface 直接绑定渲染，方案 C）。 */
    fun getPlayer(): androidx.media3.common.Player?

    fun release()

    /** Activity ViewModel 结束时，仅当前监听所有者可以结束会话。 */
    fun releaseIfOwned(listener: EngineListener) {
        clearListener(listener)
        release()
    }
}
