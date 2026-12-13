package com.example.webdavplayer.domain.player

import com.example.webdavplayer.data.player.PlaybackSession
import com.example.webdavplayer.domain.model.BufferProfile
import com.example.webdavplayer.domain.model.EngineListener
import com.example.webdavplayer.domain.model.MediaType
import com.example.webdavplayer.domain.model.PlayableMedia
import com.example.webdavplayer.domain.model.PlaybackPreferences
import com.example.webdavplayer.domain.model.PlaybackState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Exercise the production session; only the Android engine boundary is recorded. */
class PlayerEngineSetSpeedTest {
    private val media = PlayableMedia("file:///a.mp4", emptyMap(), "a.mp4", MediaType.VIDEO, "s1")
    private class Harness {
        val engines = mutableListOf<RecordingPlayerEngine>()
        val session = PlaybackSession({ RecordingPlayerEngine().also { engines += it } })
        val engine get() = engines.last()
    }

    @Test fun session_setSpeedForwardsValueToThePreparedEngine() {
        val h = Harness()
        h.session.prepare(media, PlaybackPreferences())
        h.session.setSpeed(1.5f)
        assertEquals(listOf(1f, 1.5f), h.engine.speeds)
    }

    @Test fun session_defaultSpeedIsNormal() {
        val h = Harness()
        h.session.prepare(media, PlaybackPreferences())
        assertEquals(1f, h.session.speed)
        assertEquals(1f, h.engine.speeds.last())
    }

    @Test fun session_reappliesSelectedSpeedOnTheNextTrack() {
        val h = Harness()
        h.session.prepare(media, PlaybackPreferences())
        h.session.setSpeed(2f)
        h.session.prepare(media.copy(uri = "file:///b.mp4"), PlaybackPreferences())
        assertEquals(2, h.engines.size)
        assertTrue(h.engines.first().released)
        assertEquals(2f, h.engine.speeds.last())
    }

    @Test fun session_usesConfiguredDefaultOnInitialPrepare() {
        val h = Harness()
        h.session.prepare(media, PlaybackPreferences(defaultSpeed = 1.25f))
        assertEquals(1.25f, h.engine.speeds.last())
    }

    @Test fun session_reappliesSpeedWhenPreferencesRebuildTheEngine() {
        val h = Harness()
        h.session.prepare(media, PlaybackPreferences())
        h.session.setSpeed(1.5f)
        h.session.reconfigure(PlaybackPreferences(bufferProfile = BufferProfile.RESILIENT))
        assertEquals(2, h.engines.size)
        assertTrue(h.engines.first().released)
        assertEquals(1.5f, h.engine.speeds.last())
    }

    private class RecordingPlayerEngine : PlayerEngine {
        val speeds = mutableListOf<Float>()
        var released = false
        override fun prepare(media: PlayableMedia) = Unit
        override fun play() = Unit
        override fun pause() = Unit
        override fun seekTo(positionMs: Long) = Unit
        override fun setSpeed(speed: Float) { speeds += speed }
        override fun setListener(listener: EngineListener?) = Unit
        override fun getState() = PlaybackState.IDLE
        override fun getCurrentPosition() = 0L
        override fun getDurationMs() = 0L
        override fun getPlayer(): androidx.media3.common.Player? = null
        override fun release() { released = true }
    }
}
