package com.example.webdavplayer.data.player

import androidx.media3.common.Player
import com.example.webdavplayer.domain.model.*
import com.example.webdavplayer.domain.player.PlayerEngine
import org.junit.Assert.*
import org.junit.Test

class PlaybackSessionTest {
    private val media = PlayableMedia("https://example.com/a.mp4", emptyMap(), "a", MediaType.VIDEO, "server")

    @Test fun bufferingRebuildPreservesPositionIntentAndSpeed() {
        val engines = mutableListOf<FakeEngine>()
        val session = PlaybackSession({ FakeEngine().also(engines::add) })
        session.prepare(media, PlaybackPreferences())
        session.play()
        session.setSpeed(1.5f)
        engines.last().position = 42_000
        engines.last().recordedState = PlaybackState.PREPARING
        session.reconfigure(PlaybackPreferences(bufferProfile = BufferProfile.RESILIENT))
        assertEquals(42_000L, engines.last().position)
        assertTrue(engines.last().playing)
        assertEquals(1.5f, engines.last().recordedSpeed)
        assertEquals(1, engines.first().releases)
        assertNull(engines.first().callback)
    }

    @Test fun pausedRebuildDoesNotAutoplayAndEqualPreferencesDoNotRebuild() {
        val engines = mutableListOf<FakeEngine>()
        val session = PlaybackSession({ FakeEngine().also(engines::add) })
        session.prepare(media, PlaybackPreferences(defaultSpeed = 1.25f))
        session.pause()
        session.reconfigure(PlaybackPreferences(defaultSpeed = 1.25f, decoderFallbackEnabled = false))
        assertFalse(engines.last().playing)
        assertEquals(1.25f, engines.last().recordedSpeed)
        session.reconfigure(PlaybackPreferences(defaultSpeed = 1.25f, decoderFallbackEnabled = false))
        assertEquals(2, engines.size)
    }

    @Test fun failureReleasesCandidateAndDoesNotRetryOnSettingsEmission() {
        var creates = 0
        val broken = FakeEngine().apply { failPrepare = true }
        val session = PlaybackSession({ creates++; broken })
        try {
            session.prepare(media, PlaybackPreferences())
            fail("prepare must fail")
        } catch (_: IllegalStateException) { }
        assertEquals(1, broken.releases)
        assertNull(session.engine)
        assertEquals(PlaybackState.ERROR, session.getState())
        session.reconfigure(PlaybackPreferences(bufferProfile = BufferProfile.QUICK_START))
        assertEquals(1, creates)
    }

    @Test fun releaseIsIdempotentAndStaleCallbacksCannotReachNewSession() {
        val engines = mutableListOf<FakeEngine>()
        val session = PlaybackSession({ FakeEngine().also(engines::add) })
        var ended = 0
        session.setListener(object : EngineListener {
            override fun onStateChange(state: PlaybackState) = Unit
            override fun onProgress(positionMs: Long, durationMs: Long) = Unit
            override fun onEnded() { ended++ }
            override fun onError(throwable: Throwable) = Unit
        })
        session.prepare(media, PlaybackPreferences())
        val stale = engines.first().callback!!
        session.prepare(media, PlaybackPreferences())
        stale.onEnded()
        assertEquals(0, ended)
        session.release()
        session.release()
        assertTrue(engines.all { it.releases == 1 })
    }

    @Test fun externalFailurePersistsUntilExplicitPrepareAndIgnoresOldCallbacks() {
        val engines = mutableListOf<FakeEngine>()
        val exposed = mutableListOf<PlayerEngine?>()
        val errors = mutableListOf<Throwable>()
        val states = mutableListOf<PlaybackState>()
        val session = PlaybackSession({ FakeEngine().also(engines::add) }, exposed::add)
        session.setListener(object : EngineListener {
            override fun onStateChange(state: PlaybackState) { states.add(state) }
            override fun onProgress(positionMs: Long, durationMs: Long) = Unit
            override fun onEnded() = Unit
            override fun onError(throwable: Throwable) { errors.add(throwable) }
        })
        session.prepare(media, PlaybackPreferences())
        session.play()
        val stale = engines.first().callback!!
        val connectionError = IllegalStateException("connection failure")
        session.fail(connectionError)
        session.fail(connectionError)
        stale.onStateChange(PlaybackState.PLAYING)
        stale.onError(IllegalStateException("stale failure"))
        assertEquals(PlaybackState.ERROR, session.getState())
        assertEquals(listOf(PlaybackState.ERROR), states)
        assertEquals(listOf(connectionError), errors)
        assertFalse(session.playWhenReady)
        assertNull(session.engine)
        assertNull(exposed.last())
        assertEquals(1, engines.first().releases)
        session.reconfigure(PlaybackPreferences(bufferProfile = BufferProfile.RESILIENT))
        assertEquals(1, engines.size)
        session.prepare(media, PlaybackPreferences())
        assertEquals(PlaybackState.IDLE, session.getState())
        assertEquals(2, engines.size)
    }

    @Test fun cleanupFailureCannotReplaceOriginalConnectionError() {
        val cleanupError = IllegalStateException("release failure")
        val engine = FakeEngine().apply { releaseError = cleanupError }
        val session = PlaybackSession({ engine })
        var reported: Throwable? = null
        session.setListener(object : EngineListener {
            override fun onStateChange(state: PlaybackState) = Unit
            override fun onProgress(positionMs: Long, durationMs: Long) = Unit
            override fun onEnded() = Unit
            override fun onError(throwable: Throwable) { reported = throwable }
        })
        session.prepare(media, PlaybackPreferences())
        val connectionError = IllegalStateException("connection failure")
        session.fail(connectionError)
        assertSame(connectionError, reported)
        assertEquals(listOf(cleanupError), connectionError.suppressed.toList())
        assertEquals(PlaybackState.ERROR, session.getState())
        assertNull(session.engine)
        assertNull(engine.callback)
        session.release()
        session.release()
        assertEquals(1, engine.releases)
    }

    @Test fun previousEngineReleaseFailureDuringReplaceStillPersistsError() {
        val cleanupError = IllegalStateException("release failure")
        val engine = FakeEngine()
        var creates = 0
        val session = PlaybackSession({ creates++; engine })
        session.prepare(media, PlaybackPreferences())
        engine.releaseError = cleanupError
        try {
            session.prepare(media, PlaybackPreferences())
            fail("replace must report the release failure")
        } catch (error: IllegalStateException) {
            assertSame(cleanupError, error)
        }
        assertEquals(PlaybackState.ERROR, session.getState())
        assertNull(session.engine)
        assertEquals(1, creates)
        assertEquals(1, engine.releases)
    }

    @Test fun pausedSeekPublishesActualPositionWithoutPlaybackTick() {
        val engine = FakeEngine()
        val session = PlaybackSession({ engine })
        var position = -1L
        session.setListener(object : EngineListener {
            override fun onStateChange(state: PlaybackState) = Unit
            override fun onProgress(positionMs: Long, durationMs: Long) { position = positionMs }
            override fun onEnded() = Unit
            override fun onError(throwable: Throwable) = Unit
        })
        session.prepare(media, PlaybackPreferences())
        session.pause()
        session.seekTo(35_000)
        assertEquals(35_000L, position)
        assertFalse(engine.playing)
        session.seekTo(0)
        assertEquals(0L, position)
    }

    private class FakeEngine : PlayerEngine {
        var position = 0L
        var recordedSpeed = 1f
        var recordedState = PlaybackState.IDLE
        var playing = false
        var releases = 0
        var failPrepare = false
        var releaseError: Exception? = null
        var callback: EngineListener? = null
        override fun prepare(media: PlayableMedia) { if (failPrepare) error("prepare failure") }
        override fun play() { playing = true }
        override fun pause() { playing = false }
        override fun seekTo(positionMs: Long) { position = positionMs }
        override fun setSpeed(speed: Float) { this.recordedSpeed = speed }
        override fun setListener(listener: EngineListener?) { callback = listener }
        override fun getState() = recordedState
        override fun getCurrentPosition() = position
        override fun getDurationMs() = 100_000L
        override fun getPlayer(): Player? = null
        override fun release() { releases++; releaseError?.let { throw it } }
    }
}
