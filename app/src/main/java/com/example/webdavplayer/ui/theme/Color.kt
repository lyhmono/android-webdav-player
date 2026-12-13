package com.example.webdavplayer.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import com.example.webdavplayer.domain.model.ColorPalette

/** Each group defines main/on-main/container/on-container, in that order. */
private data class Accent(val main: Long, val onMain: Long, val container: Long, val onContainer: Long)
private data class Neutrals(
    val background: Long, val onBackground: Long, val surface: Long, val onSurface: Long,
    val variant: Long, val onVariant: Long, val outline: Long, val outlineVariant: Long,
    val inverseSurface: Long, val inverseOnSurface: Long,
    val levels: SurfaceLevels,
)
private data class SurfaceLevels(
    val bright: Long, val dim: Long, val container: Long, val high: Long,
    val highest: Long, val low: Long, val lowest: Long,
)
private data class Preset(val light: ColorScheme, val dark: ColorScheme)

/** Supply every Material 3 1.2 color role explicitly; no unrelated default purple roles remain. */
private fun scheme(dark: Boolean, primary: Accent, secondary: Accent, tertiary: Accent, neutral: Neutrals, inversePrimary: Long): ColorScheme {
    val base = if (dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = Color(primary.main), onPrimary = Color(primary.onMain),
        primaryContainer = Color(primary.container), onPrimaryContainer = Color(primary.onContainer),
        secondary = Color(secondary.main), onSecondary = Color(secondary.onMain),
        secondaryContainer = Color(secondary.container), onSecondaryContainer = Color(secondary.onContainer),
        tertiary = Color(tertiary.main), onTertiary = Color(tertiary.onMain),
        tertiaryContainer = Color(tertiary.container), onTertiaryContainer = Color(tertiary.onContainer),
        background = Color(neutral.background), onBackground = Color(neutral.onBackground),
        surface = Color(neutral.surface), onSurface = Color(neutral.onSurface),
        surfaceVariant = Color(neutral.variant), onSurfaceVariant = Color(neutral.onVariant),
        outline = Color(neutral.outline), outlineVariant = Color(neutral.outlineVariant),
        surfaceBright = Color(neutral.levels.bright), surfaceDim = Color(neutral.levels.dim),
        surfaceContainer = Color(neutral.levels.container), surfaceContainerHigh = Color(neutral.levels.high),
        surfaceContainerHighest = Color(neutral.levels.highest), surfaceContainerLow = Color(neutral.levels.low),
        surfaceContainerLowest = Color(neutral.levels.lowest),
        inverseSurface = Color(neutral.inverseSurface), inverseOnSurface = Color(neutral.inverseOnSurface),
        inversePrimary = Color(inversePrimary), surfaceTint = Color(primary.main),
        error = Color(if (dark) 0xFFFFB4AB else 0xFFBA1A1A),
        onError = Color(if (dark) 0xFF690005 else 0xFFFFFFFF),
        errorContainer = Color(if (dark) 0xFF93000A else 0xFFFFDAD6),
        onErrorContainer = Color(if (dark) 0xFFFFDAD6 else 0xFF410002),
        scrim = Color(0xFF000000),
    )
}

private val forest = Preset(
    light = scheme(false,
        Accent(0xFF386A20, 0xFFFFFFFF, 0xFFB8F397, 0xFF062100),
        Accent(0xFF55624C, 0xFFFFFFFF, 0xFFD9E7CB, 0xFF131F0D),
        Accent(0xFF386667, 0xFFFFFFFF, 0xFFBBEBEC, 0xFF002021),
        Neutrals(0xFFF8FAF0, 0xFF1A1C18, 0xFFF8FAF0, 0xFF1A1C18,
            0xFFE0E4D7, 0xFF43483E, 0xFF73796D, 0xFFC3C8BB, 0xFF2F312C, 0xFFF0F2E8,
            SurfaceLevels(0xFFF8FAF0, 0xFFD8DBD0, 0xFFECEEE4, 0xFFE6E9DF, 0xFFE1E4D9, 0xFFF2F5EA, 0xFFFFFFFF)),
        0xFF9DD67E),
    dark = scheme(true,
        Accent(0xFF9DD67E, 0xFF0C3900, 0xFF205107, 0xFFB8F397),
        Accent(0xFFBDCBAF, 0xFF283420, 0xFF3E4A35, 0xFFD9E7CB),
        Accent(0xFFA0CFD0, 0xFF003738, 0xFF1E4E4F, 0xFFBBEBEC),
        Neutrals(0xFF10150D, 0xFFE1E4D9, 0xFF171D14, 0xFFE1E4D9,
            0xFF43483E, 0xFFC3C8BB, 0xFF8D9386, 0xFF43483E, 0xFFE1E4D9, 0xFF2F312C,
            SurfaceLevels(0xFF363C32, 0xFF10150D, 0xFF1B2118, 0xFF252B22, 0xFF30362D, 0xFF171D14, 0xFF0B1008)),
        0xFF386A20),
)
private val ocean = Preset(
    light = scheme(false,
        Accent(0xFF006493, 0xFFFFFFFF, 0xFFCAE6FF, 0xFF001E30),
        Accent(0xFF50606F, 0xFFFFFFFF, 0xFFD4E4F6, 0xFF0C1D29),
        Accent(0xFF66587B, 0xFFFFFFFF, 0xFFEDDCFF, 0xFF211634),
        Neutrals(0xFFF7F9FF, 0xFF191C20, 0xFFF7F9FF, 0xFF191C20,
            0xFFDFE3EB, 0xFF42474E, 0xFF72777F, 0xFFC2C7CF, 0xFF2E3135, 0xFFF0F0F7,
            SurfaceLevels(0xFFF7F9FF, 0xFFD9DBE0, 0xFFEDEEF4, 0xFFE7E8EE, 0xFFE1E2E8, 0xFFF3F4FA, 0xFFFFFFFF)),
        0xFF8DCDFF),
    dark = scheme(true,
        Accent(0xFF8DCDFF, 0xFF00344F, 0xFF004B70, 0xFFCAE6FF),
        Accent(0xFFB8C8DA, 0xFF23323F, 0xFF394857, 0xFFD4E4F6),
        Accent(0xFFD0BFE7, 0xFF362B4B, 0xFF4E4162, 0xFFEDDCFF),
        Neutrals(0xFF101418, 0xFFE1E2E8, 0xFF181C20, 0xFFE1E2E8,
            0xFF42474E, 0xFFC2C7CF, 0xFF8C9199, 0xFF42474E, 0xFFE1E2E8, 0xFF2E3135,
            SurfaceLevels(0xFF36393E, 0xFF101418, 0xFF1C2024, 0xFF272A2F, 0xFF31353A, 0xFF181C20, 0xFF0B0F13)),
        0xFF006493),
)
private val violet = Preset(
    light = scheme(false,
        Accent(0xFF6750A4, 0xFFFFFFFF, 0xFFEADDFF, 0xFF21005D),
        Accent(0xFF625B71, 0xFFFFFFFF, 0xFFE8DEF8, 0xFF1D192B),
        Accent(0xFF7D5260, 0xFFFFFFFF, 0xFFFFD8E4, 0xFF31111D),
        Neutrals(0xFFFEF7FF, 0xFF1D1B20, 0xFFFEF7FF, 0xFF1D1B20,
            0xFFE7E0EC, 0xFF49454F, 0xFF79747E, 0xFFCAC4D0, 0xFF322F35, 0xFFF5EFF7,
            SurfaceLevels(0xFFFEF7FF, 0xFFDED8E1, 0xFFF3EDF7, 0xFFECE6F0, 0xFFE6E0E9, 0xFFF7F2FA, 0xFFFFFFFF)),
        0xFFD0BCFF),
    dark = scheme(true,
        Accent(0xFFD0BCFF, 0xFF381E72, 0xFF4F378B, 0xFFEADDFF),
        Accent(0xFFCCC2DC, 0xFF332D41, 0xFF4A4458, 0xFFE8DEF8),
        Accent(0xFFEFB8C8, 0xFF492532, 0xFF633B48, 0xFFFFD8E4),
        Neutrals(0xFF141218, 0xFFE6E0E9, 0xFF1D1B20, 0xFFE6E0E9,
            0xFF49454F, 0xFFCAC4D0, 0xFF938F99, 0xFF49454F, 0xFFE6E0E9, 0xFF322F35,
            SurfaceLevels(0xFF3B383E, 0xFF141218, 0xFF211F26, 0xFF2B2930, 0xFF36343B, 0xFF1D1B20, 0xFF0F0D13)),
        0xFF6750A4),
)
private val rose = Preset(
    light = scheme(false,
        Accent(0xFF984061, 0xFFFFFFFF, 0xFFFFD9E2, 0xFF3E001D),
        Accent(0xFF75565F, 0xFFFFFFFF, 0xFFFFD9E2, 0xFF2C151D),
        Accent(0xFF7C5635, 0xFFFFFFFF, 0xFFFFDCC0, 0xFF2D1600),
        Neutrals(0xFFFFF8F8, 0xFF211A1D, 0xFFFFF8F8, 0xFF211A1D,
            0xFFF2DDE2, 0xFF514348, 0xFF837378, 0xFFD5C2C7, 0xFF362F31, 0xFFFBEEF0,
            SurfaceLevels(0xFFFFF8F8, 0xFFE4D6DA, 0xFFFCEBF0, 0xFFF6E5E9, 0xFFF0DFE3, 0xFFFFF0F4, 0xFFFFFFFF)),
        0xFFFFB1C8),
    dark = scheme(true,
        Accent(0xFFFFB1C8, 0xFF5E1133, 0xFF7B2949, 0xFFFFD9E2),
        Accent(0xFFE4BDC7, 0xFF432931, 0xFF5B3F47, 0xFFFFD9E2),
        Accent(0xFFF0BC94, 0xFF48290D, 0xFF623F22, 0xFFFFDCC0),
        Neutrals(0xFF1A1115, 0xFFF0DFE3, 0xFF23191D, 0xFFF0DFE3,
            0xFF514348, 0xFFD5C2C7, 0xFF9E8C91, 0xFF514348, 0xFFF0DFE3, 0xFF362F31,
            SurfaceLevels(0xFF42373B, 0xFF1A1115, 0xFF271D21, 0xFF32272B, 0xFF3D3236, 0xFF23191D, 0xFF140C10)),
        0xFF984061),
)
private val amber = Preset(
    light = scheme(false,
        Accent(0xFF805600, 0xFFFFFFFF, 0xFFFFDDA6, 0xFF281900),
        Accent(0xFF6F5B40, 0xFFFFFFFF, 0xFFFADEBC, 0xFF271904),
        Accent(0xFF51643F, 0xFFFFFFFF, 0xFFD4E9BA, 0xFF102004),
        Neutrals(0xFFFFF8F2, 0xFF201B13, 0xFFFFF8F2, 0xFF201B13,
            0xFFEFE0CF, 0xFF4F4539, 0xFF807567, 0xFFD3C4B4, 0xFF353027, 0xFFFAEFE2,
            SurfaceLevels(0xFFFFF8F2, 0xFFE2D8CB, 0xFFF7EDDF, 0xFFF1E7D9, 0xFFEBE1D4, 0xFFFEF3E5, 0xFFFFFFFF)),
        0xFFF5BD5A),
    dark = scheme(true,
        Accent(0xFFF5BD5A, 0xFF442C00, 0xFF614000, 0xFFFFDDA6),
        Accent(0xFFDDC2A1, 0xFF3E2E16, 0xFF56442A, 0xFFFADEBC),
        Accent(0xFFB9CCA0, 0xFF253515, 0xFF3A4C29, 0xFFD4E9BA),
        Neutrals(0xFF18130B, 0xFFEBE1D4, 0xFF211B13, 0xFFEBE1D4,
            0xFF4F4539, 0xFFD3C4B4, 0xFF9B8F80, 0xFF4F4539, 0xFFEBE1D4, 0xFF353027,
            SurfaceLevels(0xFF40382E, 0xFF18130B, 0xFF251F17, 0xFF302920, 0xFF3B342B, 0xFF211B13, 0xFF120E07)),
        0xFF805600),
)

/** DYNAMIC resolves here only as the documented pre-Android 12 forest fallback. */
fun presetColorScheme(palette: ColorPalette, darkTheme: Boolean): ColorScheme {
    val preset = when (palette) {
        ColorPalette.DYNAMIC, ColorPalette.FOREST -> forest
        ColorPalette.OCEAN -> ocean
        ColorPalette.VIOLET -> violet
        ColorPalette.ROSE -> rose
        ColorPalette.AMBER -> amber
    }
    return if (darkTheme) preset.dark else preset.light
}
