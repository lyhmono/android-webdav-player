package com.example.webdavplayer.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.example.webdavplayer.domain.model.ColorPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class AppearanceColorSchemeTest {
    @Test fun dynamicFallbackIsTheCompleteForestSchemeInBothModes() {
        listOf(false, true).forEach { dark ->
            assertSame(presetColorScheme(ColorPalette.FOREST, dark), presetColorScheme(ColorPalette.DYNAMIC, dark))
        }
    }

    @Test fun allPresetTextRolesHaveReadableContrastInBothModes() {
        ColorPalette.entries.filter { it != ColorPalette.DYNAMIC }.forEach { palette ->
            listOf(false, true).forEach { dark ->
                val scheme = presetColorScheme(palette, dark)
                textPairs(scheme).forEach { (name, colors) ->
                    val (foreground, background) = colors
                    val ratio = contrast(foreground, background)
                    assertTrue("$palette dark=$dark $name contrast=$ratio", ratio >= 4.5)
                    assertEquals(1f, foreground.alpha)
                    assertEquals(1f, background.alpha)
                }
                assertEquals(scheme.primary, scheme.surfaceTint)
                assertEquals(presetColorScheme(palette, !dark).primary, scheme.inversePrimary)
                assertNotEquals(scheme.surface, scheme.surfaceVariant)
                if (dark) assertNotEquals(scheme.background, scheme.surface)
            }
        }
    }

    @Test fun presetsChangePrimarySecondaryTertiaryAndNeutralRoles() {
        listOf(false, true).forEach { dark ->
            val schemes = ColorPalette.entries.filter { it != ColorPalette.DYNAMIC }.map { presetColorScheme(it, dark) }
            assertEquals(5, schemes.map { it.primary }.toSet().size)
            assertEquals(5, schemes.map { it.secondary }.toSet().size)
            assertEquals(5, schemes.map { it.tertiary }.toSet().size)
            assertEquals(5, schemes.map { it.background }.toSet().size)
            assertEquals(5, schemes.map { it.surfaceVariant }.toSet().size)
            assertEquals(5, schemes.map { it.outline }.toSet().size)
        }
    }

    private fun textPairs(scheme: ColorScheme) = listOf(
        "primary" to (scheme.onPrimary to scheme.primary),
        "primaryContainer" to (scheme.onPrimaryContainer to scheme.primaryContainer),
        "secondary" to (scheme.onSecondary to scheme.secondary),
        "secondaryContainer" to (scheme.onSecondaryContainer to scheme.secondaryContainer),
        "tertiary" to (scheme.onTertiary to scheme.tertiary),
        "tertiaryContainer" to (scheme.onTertiaryContainer to scheme.tertiaryContainer),
        "background" to (scheme.onBackground to scheme.background),
        "surface" to (scheme.onSurface to scheme.surface),
        "surfaceBright" to (scheme.onSurface to scheme.surfaceBright),
        "surfaceDim" to (scheme.onSurface to scheme.surfaceDim),
        "surfaceContainer" to (scheme.onSurface to scheme.surfaceContainer),
        "surfaceContainerLow" to (scheme.onSurface to scheme.surfaceContainerLow),
        "surfaceContainerLowest" to (scheme.onSurface to scheme.surfaceContainerLowest),
        "surfaceContainerHigh" to (scheme.onSurface to scheme.surfaceContainerHigh),
        "surfaceContainerHighest" to (scheme.onSurface to scheme.surfaceContainerHighest),
        "surfaceVariant" to (scheme.onSurfaceVariant to scheme.surfaceVariant),
        "inverseSurface" to (scheme.inverseOnSurface to scheme.inverseSurface),
        "error" to (scheme.onError to scheme.error),
        "errorContainer" to (scheme.onErrorContainer to scheme.errorContainer),
    )

    private fun contrast(first: Color, second: Color): Float {
        val firstLuminance = first.luminance()
        val secondLuminance = second.luminance()
        return (maxOf(firstLuminance, secondLuminance) + 0.05f) / (minOf(firstLuminance, secondLuminance) + 0.05f)
    }
}
