package com.example.webdavplayer.data.player

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import com.example.webdavplayer.domain.model.EngineListener
import com.example.webdavplayer.domain.model.PlayableMedia
import com.example.webdavplayer.domain.model.PlaybackPreferences
import com.example.webdavplayer.domain.model.PlaybackState
import com.example.webdavplayer.domain.player.PlayerEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

/** 单条媒体的 Media3 会话。所有操作由仓库限制在主线程。release 后不可复用。 */
@UnstableApi
class ExoPlayerEngine(
    private val context: Context,
    private val streamingSource: WebDavStreamingSource,
    private val preferences: PlaybackPreferences = PlaybackPreferences(),
) : PlayerEngine {
    private var player: ExoPlayer? = null
    private var listener: EngineListener? = null
    private var okHttpClient: OkHttpClient? = null
    private var state: PlaybackState = PlaybackState.IDLE
    private val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    private var progressJob: Job? = null
    private var released = false

    private val playerListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            syncState()
            publishProgress()
            if (playbackState == Player.STATE_ENDED) listener?.onEnded()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            syncState()
            if (isPlaying) startProgress() else stopProgress()
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) = syncState()

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) { publishProgress() }

        override fun onPlayerError(error: PlaybackException) {
            stopProgress()
            updateState(PlaybackState.ERROR)
            listener?.onError(error)
        }

        override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
            listener?.onVideoSizeChanged(videoSize.width, videoSize.height)
        }
    }

    private fun ensurePlayer(): ExoPlayer {
        check(!released) { "播放器已释放" }
        return player ?: run {
            val buffer = preferences.bufferProfile
            val loadControl = DefaultLoadControl.Builder()
                .setBufferDurationsMs(buffer.minBufferMs, buffer.maxBufferMs, buffer.playbackBufferMs, buffer.rebufferMs)
                .setPrioritizeTimeOverSizeThresholds(true)
                .build()
            // 仅回退到设备已注册的其他解码器，绝不承诺存在软件解码器。
            val renderers = DefaultRenderersFactory(context)
                .setEnableDecoderFallback(preferences.decoderFallbackEnabled)
            ExoPlayer.Builder(context, renderers)
                .setLoadControl(loadControl)
                .build().also {
                    player = it
                    it.addListener(playerListener)
                    it.videoScalingMode = C.VIDEO_SCALING_MODE_SCALE_TO_FIT
                }
        }
    }

    fun setOkHttpClient(client: OkHttpClient) {
        okHttpClient = client
    }

    override fun prepare(media: PlayableMedia) {
        val target = ensurePlayer()
        target.playWhenReady = false
        if (media.uri.startsWith("http://", ignoreCase = true) || media.uri.startsWith("https://", ignoreCase = true)) {
            val client = checkNotNull(okHttpClient) { "OkHttpClient 未注入，无法流式播放" }
            target.setMediaSource(streamingSource.createExoMediaSource(client, media))
        } else {
            target.setMediaItem(MediaItem.fromUri(media.uri))
        }
        updateState(PlaybackState.PREPARING)
        target.prepare()
    }

    override fun play() { player?.playWhenReady = true }
    override fun pause() { player?.pause() }
    override fun seekTo(positionMs: Long) {
        player?.seekTo(positionMs.coerceAtLeast(0))
        publishProgress()
    }
    override fun setSpeed(speed: Float) {
        require(speed.isFinite() && speed in PlaybackPreferences.MIN_SPEED..PlaybackPreferences.MAX_SPEED)
        player?.setPlaybackSpeed(speed)
    }
    override fun setListener(listener: EngineListener?) { this.listener = listener }
    override fun getState(): PlaybackState = state
    override fun getPlayWhenReady(): Boolean = player?.playWhenReady ?: false
    override fun getCurrentPosition(): Long = player?.currentPosition?.coerceAtLeast(0) ?: 0L
    override fun getDurationMs(): Long = player?.duration?.takeIf { it > 0 } ?: 0L
    override fun getPlayer(): Player? = player

    override fun release() {
        if (released) return
        released = true
        listener = null
        stopProgress()
        scope.cancel()
        player?.removeListener(playerListener)
        player?.release()
        player = null
        okHttpClient = null
        state = PlaybackState.IDLE
    }

    private fun syncState() {
        val target = player ?: return
        updateState(playbackStateOf(target.playbackState, target.playWhenReady, target.playerError != null))
    }

    private fun updateState(newState: PlaybackState) {
        if (state == newState) return
        state = newState
        listener?.onStateChange(newState)
    }

    private fun publishProgress() {
        listener?.onProgress(getCurrentPosition(), getDurationMs())
    }

    private fun startProgress() {
        if (progressJob?.isActive == true) return
        progressJob = scope.launch {
            while (isActive) {
                publishProgress()
                delay(200L)
            }
        }
    }

    private fun stopProgress() {
        progressJob?.cancel()
        progressJob = null
    }
}
