package com.example.webdavplayer.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.example.webdavplayer.ui.common.findActivity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 统一圆角规范（Material 3 形状阶，基于 4dp 栅格）。
 * 卡片、对话框、按钮、FAB 等统一引用 [MaterialTheme.shapes]。
 */
val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/**
 * 影音界面的排版层级：清晰标题、舒展正文，同时保留系统字体缩放。
 */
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

private val DarkColorScheme = darkColorScheme(
    primary = DarkPrimary,
    onPrimary = DarkOnPrimary,
    primaryContainer = DarkPrimaryContainer,
    onPrimaryContainer = DarkOnPrimaryContainer,
    secondary = DarkSecondary,
    onSecondary = DarkOnSecondary,
    secondaryContainer = DarkSecondaryContainer,
    onSecondaryContainer = DarkOnSecondaryContainer,
    tertiary = DarkTertiary,
    onTertiary = DarkOnTertiary,
    tertiaryContainer = DarkTertiaryContainer,
    onTertiaryContainer = DarkOnTertiaryContainer,
    background = DarkBackground,
    onBackground = DarkOnBackground,
    surface = DarkSurface,
    onSurface = DarkOnSurface,
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = DarkOnSurfaceVariant,
    outline = DarkOutline,
    outlineVariant = DarkOutlineVariant,
    inverseSurface = DarkInverseSurface,
    inverseOnSurface = DarkInverseOnSurface,
    inversePrimary = DarkInversePrimary,
    error = DarkError,
    onError = DarkOnError,
    errorContainer = DarkErrorContainer,
    onErrorContainer = DarkOnErrorContainer,
    scrim = DarkScrim,
)

private val LightColorScheme = lightColorScheme(
    primary = LightPrimary,
    onPrimary = LightOnPrimary,
    primaryContainer = LightPrimaryContainer,
    onPrimaryContainer = LightOnPrimaryContainer,
    secondary = LightSecondary,
    onSecondary = LightOnSecondary,
    secondaryContainer = LightSecondaryContainer,
    onSecondaryContainer = LightOnSecondaryContainer,
    tertiary = LightTertiary,
    onTertiary = LightOnTertiary,
    tertiaryContainer = LightTertiaryContainer,
    onTertiaryContainer = LightOnTertiaryContainer,
    background = LightBackground,
    onBackground = LightOnBackground,
    surface = LightSurface,
    onSurface = LightOnSurface,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = LightOnSurfaceVariant,
    outline = LightOutline,
    outlineVariant = LightOutlineVariant,
    inverseSurface = LightInverseSurface,
    inverseOnSurface = LightInverseOnSurface,
    inversePrimary = LightInversePrimary,
    error = LightError,
    onError = LightOnError,
    errorContainer = LightErrorContainer,
    onErrorContainer = LightOnErrorContainer,
    scrim = LightScrim,
)

/**
 * 应用主题（Material 3）。
 *
 * - [darkTheme]：是否使用深色方案，默认跟随系统。
 * - [dynamicColor]：Android 12+(API 31+) 使用 Material You 动态中性色，保留 teal 品牌色；
 *   低版本或关闭时使用完整静态色板。
 */
@Composable
fun WebDavPlayerTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit,
) {
    val brand = if (darkTheme) DarkColorScheme else LightColorScheme
    // Dynamic neutrals respect the wallpaper; teal/cyan accents retain the app identity.
    val colorScheme = if (dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val context = LocalContext.current
        val dynamic = if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dynamic.copy(
            primary = brand.primary,
            onPrimary = brand.onPrimary,
            primaryContainer = brand.primaryContainer,
            onPrimaryContainer = brand.onPrimaryContainer,
            secondary = brand.secondary,
            onSecondary = brand.onSecondary,
            secondaryContainer = brand.secondaryContainer,
            onSecondaryContainer = brand.onSecondaryContainer,
            tertiary = brand.tertiary,
            onTertiary = brand.onTertiary,
            tertiaryContainer = brand.tertiaryContainer,
            onTertiaryContainer = brand.onTertiaryContainer,
            inversePrimary = brand.inversePrimary,
        )
    } else {
        brand
    }
    val view = LocalView.current
    if (!view.isInEditMode) {
        val window = LocalContext.current.findActivity()?.window
        SideEffect {
            window?.let {
                WindowCompat.getInsetsController(it, view).apply {
                    isAppearanceLightStatusBars = !darkTheme
                    isAppearanceLightNavigationBars = !darkTheme
                }
            }
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = AppTypography,
        shapes = AppShapes,
        content = content,
    )
}
