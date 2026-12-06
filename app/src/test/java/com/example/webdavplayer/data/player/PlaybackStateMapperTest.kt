package com.example.webdavplayer.data.player

import androidx.media3.common.Player
import com.example.webdavplayer.domain.model.PlaybackState
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackStateMapperTest {
    @Test fun bufferingIsNeverReportedAsPaused() {
        assertEquals(PlaybackState.PREPARING, playbackStateOf(Player.STATE_BUFFERING, true, false))
        assertEquals(PlaybackState.PREPARING, playbackStateOf(Player.STATE_BUFFERING, false, false))
    }

    @Test fun errorAndEndAreNotOverwrittenByNotPlayingCallback() {
        assertEquals(PlaybackState.ERROR, playbackStateOf(Player.STATE_IDLE, false, true))
        assertEquals(PlaybackState.ENDED, playbackStateOf(Player.STATE_ENDED, false, false))
        assertEquals(PlaybackState.PAUSED, playbackStateOf(Player.STATE_READY, false, false))
        assertEquals(PlaybackState.PLAYING, playbackStateOf(Player.STATE_READY, true, false))
    }
}
