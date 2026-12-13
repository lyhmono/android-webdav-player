package com.example.webdavplayer.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class AppearancePreferencesTest {
    @Test fun legacyMissingFieldsDefaultIndependently() {
        assertEquals(AppearancePreferences(), AppearancePreferences.fromStored(null, null))
        assertEquals(AppearancePreferences(ThemeMode.DARK), AppearancePreferences.fromStored("dark", null))
        assertEquals(AppearancePreferences(colorPalette = ColorPalette.ROSE), AppearancePreferences.fromStored(null, "rose"))
    }

    @Test fun everyAppearanceCombinationRoundTripsStableKeys() {
        ThemeMode.entries.forEach { mode ->
            ColorPalette.entries.forEach { palette ->
                assertEquals(AppearancePreferences(mode, palette), AppearancePreferences.fromStored(mode.storageKey, palette.storageKey))
            }
        }
    }

    @Test fun explicitlyInvalidValuesNeverReceiveDefaults() {
        listOf("", "unknown", "DARK", " dark", "dark ").forEach { invalid ->
            assertThrows(IllegalArgumentException::class.java) { AppearancePreferences.fromStored(invalid, "dynamic") }
        }
        listOf("", "unknown", "FOREST", " forest", "forest ").forEach { invalid ->
            assertThrows(IllegalArgumentException::class.java) { AppearancePreferences.fromStored("system", invalid) }
        }
    }

    @Test fun explicitBrightnessOverridesSystemWithoutChangingPalette() {
        assertFalse(ThemeMode.LIGHT.isDark(true))
        assertFalse(ThemeMode.LIGHT.isDark(false))
        assertTrue(ThemeMode.DARK.isDark(false))
        assertTrue(ThemeMode.DARK.isDark(true))
        assertTrue(ThemeMode.SYSTEM.isDark(true))
        assertFalse(ThemeMode.SYSTEM.isDark(false))
    }
}
