package com.example.webdavplayer.data.player

import com.example.webdavplayer.domain.model.EngineListener
import com.example.webdavplayer.domain.model.PlayableMedia
import com.example.webdavplayer.domain.model.PlaybackPreferences
import com.example.webdavplayer.domain.model.PlaybackState
import com.example.webdavplayer.domain.player.PlayerEngine

/**
 * 主线程封闭的会话所有者。与 Android 构造隔离，JVM 测试直接覆盖真实重建与释放逻辑。
 * 失败只通知一次，不切换虚构后备内核、不自动重试；下次显式 prepare 可恢复。
 */
internal class PlaybackSession(
    private val createEngine: (PlaybackPreferences) -> PlayerEngine,
    private val onEngineChanged: (PlayerEngine?) -> Unit = {},
) {
    var engine: PlayerEngine? = null
        private set
    private var media: PlayableMedia? = null
    private var appliedPreferences: PlaybackPreferences? = null
    private var listener: EngineListener? = null
    var speed: Float = 1f
        private set
    var playWhenReady: Boolean = false
        private set
    private var failed = false
    private var lastFailure: Throwable? = null
    private var speedInitialized = false
    private var lastDefaultSpeed = 1f

    fun setListener(value: EngineListener?) {
        listener = value
    }

    fun clearListener(value: EngineListener) {
        if (listener === value) listener = null
    }

    fun prepare(value: PlayableMedia, preferences: PlaybackPreferences) {
        // 当前倍速跨曲目保留；设置页改变默认值后，从下一条媒体开始使用新默认值。
        if (!speedInitialized || preferences.defaultSpeed != lastDefaultSpeed) speed = preferences.defaultSpeed
        speedInitialized = true
        lastDefaultSpeed = preferences.defaultSpeed
        media = value
        playWhenReady = false
        replace(preferences, positionMs = 0L, resume = false)
    }

    fun reconfigure(preferences: PlaybackPreferences) {
        if (preferences == appliedPreferences) return
        if (media == null || engine == null || failed) {
            appliedPreferences = preferences
            return
        }
        // playWhenReady 是用户意图，缓冲中的 isPlaying=false 不能改变它。
        val position = engine?.getCurrentPosition()?.coerceAtLeast(0L) ?: 0L
        replace(preferences, position, playWhenReady)
    }

    private fun replace(preferences: PlaybackPreferences, positionMs: Long, resume: Boolean) {
        val source = media ?: return
        appliedPreferences = preferences
        try {
            detachEngine()
            val candidate = createEngine(preferences)
            engine = candidate
            failed = false
            lastFailure = null
            val target = candidate
            target.setListener(object : EngineListener {
                override fun onStateChange(state: PlaybackState) {
                    if (engine === target) listener?.onStateChange(state)
                }
                override fun onProgress(positionMs: Long, durationMs: Long) {
                    if (engine === target) listener?.onProgress(positionMs, durationMs)
                }
                override fun onEnded() {
                    if (engine === target) {
                        playWhenReady = false
                        listener?.onEnded()
                    }
                }
                override fun onError(throwable: Throwable) {
                    if (engine === target) {
                        failed = true
                        listener?.onError(throwable)
                    }
                }
                override fun onVideoSizeChanged(width: Int, height: Int) {
                    if (engine === target) listener?.onVideoSizeChanged(width, height)
                }
            })
            target.prepare(source)
            target.seekTo(positionMs)
            target.setSpeed(speed)
            playWhenReady = resume
            if (resume) target.play() else target.pause()
            onEngineChanged(target)
            listener?.onProgress(positionMs, target.getDurationMs())
        } catch (error: Exception) {
            fail(error)
            throw error
        }
    }

    /** 连接或内核准备失败统一保留 ERROR；清理失败不能覆盖原异常。 */
    fun fail(error: Throwable) {
        if (failed && engine == null && lastFailure === error) return
        failed = true
        lastFailure = error
        playWhenReady = false
        try {
            detachEngine()
        } catch (cleanup: Exception) {
            if (cleanup !== error) error.addSuppressed(cleanup)
        }
        listener?.onStateChange(PlaybackState.ERROR)
        listener?.onError(error)
    }

    fun play() {
        playWhenReady = true
        engine?.play()
    }

    fun pause() {
        playWhenReady = false
        engine?.pause()
    }

    fun seekTo(positionMs: Long) {
        val target = engine ?: return
        target.seekTo(positionMs.coerceAtLeast(0L))
        listener?.onProgress(target.getCurrentPosition(), target.getDurationMs())
    }

    fun setSpeed(value: Float) {
        require(value.isFinite() && value in PlaybackPreferences.MIN_SPEED..PlaybackPreferences.MAX_SPEED)
        speed = value
        speedInitialized = true
        engine?.setSpeed(value)
    }

    private fun detachEngine() {
        val previous = engine ?: return
        engine = null
        var firstFailure: Exception? = null
        fun cleanup(action: () -> Unit) {
            try {
                action()
            } catch (failure: Exception) {
                if (firstFailure == null) firstFailure = failure
                else if (firstFailure !== failure) firstFailure?.addSuppressed(failure)
            }
        }
        cleanup { onEngineChanged(null) }
        cleanup { previous.setListener(null) }
        cleanup { previous.release() }
        firstFailure?.let { throw it }
    }

    fun release() {
        media = null
        playWhenReady = false
        failed = false
        lastFailure = null
        detachEngine()
    }

    fun getState(): PlaybackState = if (failed) PlaybackState.ERROR else engine?.getState() ?: PlaybackState.IDLE
}
