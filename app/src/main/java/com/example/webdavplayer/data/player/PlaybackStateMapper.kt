package com.example.webdavplayer.data.player

import androidx.media3.common.Player
import com.example.webdavplayer.domain.model.PlaybackState

/** isPlaying=false 也可能表示缓冲、结束或错误，不能据此推断用户暂停。 */
internal fun playbackStateOf(state: Int, playWhenReady: Boolean, hasError: Boolean): PlaybackState = when {
    hasError -> PlaybackState.ERROR
    state == Player.STATE_BUFFERING -> PlaybackState.PREPARING
    state == Player.STATE_ENDED -> PlaybackState.ENDED
    state == Player.STATE_READY -> if (playWhenReady) PlaybackState.PLAYING else PlaybackState.PAUSED
    else -> PlaybackState.IDLE
}
