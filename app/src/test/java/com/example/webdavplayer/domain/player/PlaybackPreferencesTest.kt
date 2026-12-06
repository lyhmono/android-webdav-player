package com.example.webdavplayer.domain.player

import com.example.webdavplayer.domain.model.*
import org.junit.Assert.*
import org.junit.Test

class PlaybackPreferencesTest {
    @Test fun legacyVlcAndCorruptValuesReadSafely() {
        val preferences = PlaybackPreferences.fromStored("VLC", "invalid", false, Float.NaN)
        assertEquals(EngineType.MEDIA3, preferences.engineType)
        assertEquals(BufferProfile.BALANCED, preferences.bufferProfile)
        assertFalse(preferences.decoderFallbackEnabled)
        assertEquals(1f, preferences.defaultSpeed)
    }

    @Test fun validStoredPreferencesRoundTrip() {
        val preferences = PlaybackPreferences.fromStored("MEDIA3", "RESILIENT", true, 1.5f)
        assertEquals(PlaybackPreferences(bufferProfile = BufferProfile.RESILIENT, defaultSpeed = 1.5f), preferences)
    }

    @Test fun bufferProfilesHaveValidIncreasingTimeThresholds() {
        BufferProfile.entries.forEach {
            assertTrue(it.playbackBufferMs <= it.minBufferMs)
            assertTrue(it.rebufferMs <= it.minBufferMs)
            assertTrue(it.minBufferMs <= it.maxBufferMs)
        }
        assertTrue(BufferProfile.QUICK_START.playbackBufferMs < BufferProfile.BALANCED.playbackBufferMs)
        assertTrue(BufferProfile.BALANCED.maxBufferMs < BufferProfile.RESILIENT.maxBufferMs)
    }

    @Test(expected = IllegalArgumentException::class)
    fun invalidSpeedCannotBeWritten() { PlaybackPreferences(defaultSpeed = Float.POSITIVE_INFINITY) }
}
