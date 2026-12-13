package com.example.webdavplayer.data.local

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.example.webdavplayer.domain.model.AppearancePreferences
import com.example.webdavplayer.domain.model.BufferProfile
import com.example.webdavplayer.domain.model.ColorPalette
import com.example.webdavplayer.domain.model.PlaybackPreferences
import com.example.webdavplayer.domain.model.ThemeMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Real disk-backed Preferences DataStore, isolated from Android contexts and user settings. */
class AppearancePersistenceTest {
    @get:Rule val temporaryFolder = TemporaryFolder()

    private fun open(file: File): Pair<DataStore<Preferences>, Job> {
        val job = SupervisorJob()
        return PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + job), produceFile = { file }) to job
    }

    @Test fun legacyStoreAndEveryPaletteSurviveNewInstancesWithoutLosingPlayback() = runBlocking {
        val file = File(temporaryFolder.root, "settings.preferences_pb")
        val playback = PlaybackPreferences(bufferProfile = BufferProfile.RESILIENT, decoderFallbackEnabled = false, defaultSpeed = 1.5f)
        ColorPalette.entries.forEach { palette ->
            val (store, job) = open(file)
            try {
                val preference = EnginePreference(store)
                // The first open exercises legacy settings with no appearance fields.
                if (!file.exists()) {
                    preference.setPlaybackPreferences(playback)
                    preference.setCurrentServerId("isolated-server-id")
                    preference.setDownloadDir("/isolated/downloads")
                    assertEquals(AppearancePreferences(), preference.getAppearancePreferences())
                }
                preference.setThemeMode(ThemeMode.DARK)
                preference.setColorPalette(palette)
            } finally {
                job.cancelAndJoin()
            }
            val (reopened, reopenJob) = open(file)
            try {
                val preference = EnginePreference(reopened)
                assertEquals(AppearancePreferences(ThemeMode.DARK, palette), preference.getAppearancePreferences())
                assertEquals(playback, preference.getPlaybackPreferences())
                assertEquals("isolated-server-id", preference.getCurrentServerId())
                assertEquals("/isolated/downloads", preference.getDownloadDir())
                // Playback changes also preserve appearance.
                preference.setPlaybackPreferences(playback.copy(defaultSpeed = 2f))
                assertEquals(AppearancePreferences(ThemeMode.DARK, palette), preference.getAppearancePreferences())
                preference.setPlaybackPreferences(playback)
            } finally {
                reopenJob.cancelAndJoin()
            }
        }
    }

    @Test fun simultaneousSingleFieldUpdatesPreserveBothSelections() = runBlocking {
        val (store, job) = open(File(temporaryFolder.root, "concurrent.preferences_pb"))
        try {
            val preference = EnginePreference(store)
            val themeWrite = async(Dispatchers.Default) { preference.setThemeMode(ThemeMode.LIGHT) }
            val paletteWrite = async(Dispatchers.Default) { preference.setColorPalette(ColorPalette.OCEAN) }
            themeWrite.await()
            paletteWrite.await()
            assertEquals(AppearancePreferences(ThemeMode.LIGHT, ColorPalette.OCEAN), preference.getAppearancePreferences())
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test fun invalidStoredFieldRejectsReadingAndEitherUpdateWithoutChangingFile() = runBlocking {
        listOf("appearance_theme_mode", "appearance_color_palette").forEachIndexed { index, invalidKey ->
            val file = File(temporaryFolder.root, "invalid-$index.preferences_pb")
            val (store, job) = open(file)
            try {
                store.edit {
                    it[stringPreferencesKey(invalidKey)] = "explicitly-invalid"
                    it[stringPreferencesKey("unrelated_setting")] = "preserve-me"
                }
                val bytesBefore = file.readBytes()
                val preferencesBefore = store.data.first()
                val preference = EnginePreference(store)
                expectInvalid { preference.getAppearancePreferences() }
                expectInvalid { preference.setThemeMode(ThemeMode.DARK) }
                expectInvalid { preference.setColorPalette(ColorPalette.AMBER) }
                assertEquals(preferencesBefore, store.data.first())
                assertArrayEquals(bytesBefore, file.readBytes())
            } finally {
                job.cancelAndJoin()
            }
        }
    }

    private suspend fun expectInvalid(block: suspend () -> Unit) {
        try {
            block()
            fail("Explicitly invalid appearance must fail instead of overwriting existing preferences")
        } catch (_: IllegalArgumentException) {
            // Expected strict parser failure. AssertionError is deliberately not swallowed.
        }
    }
}
