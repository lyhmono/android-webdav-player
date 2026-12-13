package com.example.webdavplayer.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.example.webdavplayer.domain.model.AppearancePreferences
import com.example.webdavplayer.domain.model.ColorPalette
import com.example.webdavplayer.ui.common.findActivity

val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/** Keep system font scaling while using comfortable media UI line heights. */
val AppTypography: Typography = Typography(
    headlineLarge = Typography().headlineLarge.copy(fontWeight = FontWeight.Medium, lineHeight = 44.sp),
    headlineMedium = Typography().headlineMedium.copy(fontWeight = FontWeight.Medium, lineHeight = 40.sp),
    titleLarge = Typography().titleLarge.copy(fontWeight = FontWeight.Medium, lineHeight = 32.sp),
    titleMedium = Typography().titleMedium.copy(fontWeight = FontWeight.Medium, lineHeight = 28.sp),
    titleSmall = Typography().titleSmall.copy(fontWeight = FontWeight.Medium, lineHeight = 24.sp),
    bodyLarge = Typography().bodyLarge.copy(lineHeight = 26.sp),
    bodyMedium = Typography().bodyMedium.copy(lineHeight = 24.sp),
    bodySmall = Typography().bodySmall.copy(lineHeight = 20.sp),
    labelLarge = Typography().labelLarge.copy(fontWeight = FontWeight.Medium, lineHeight = 20.sp),
    labelMedium = Typography().labelMedium.copy(lineHeight = 18.sp),
    labelSmall = Typography().labelSmall.copy(lineHeight = 16.sp),
)

/** Use the complete system scheme, including primary, neutral surfaces, outlines and inverse roles. */
@Composable
fun appearanceColorScheme(palette: ColorPalette, darkTheme: Boolean): ColorScheme {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    return remember(palette, darkTheme, context, configuration) {
        if (palette == ColorPalette.DYNAMIC && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        } else {
            presetColorScheme(palette, darkTheme)
        }
    }
}

@Composable
fun WebDavPlayerTheme(
    appearance: AppearancePreferences = AppearancePreferences(),
    content: @Composable () -> Unit,
) {
    val darkTheme = appearance.themeMode.isDark(isSystemInDarkTheme())
    val colorScheme = appearanceColorScheme(appearance.colorPalette, darkTheme)
    MaterialTheme(
        colorScheme = colorScheme,
        typography = AppTypography,
        shapes = AppShapes,
        content = content,
    )
}

/** The active destination owns system-bar contrast, including the fixed-dark player. */
@Composable
fun AppSystemBars(darkIcons: Boolean) {
    val view = LocalView.current
    if (!view.isInEditMode) {
        val window = LocalContext.current.findActivity()?.window
        SideEffect {
            window?.let {
                WindowCompat.getInsetsController(it, view).apply {
                    isAppearanceLightStatusBars = darkIcons
                    isAppearanceLightNavigationBars = darkIcons
                }
            }
        }
    }
}
