package com.example.webdavplayer.domain.model

/** Stable storage keys are independent of enum names and UI labels. */
enum class ThemeMode(val storageKey: String) {
    SYSTEM("system"), LIGHT("light"), DARK("dark");

    fun isDark(systemIsDark: Boolean): Boolean = when (this) {
        SYSTEM -> systemIsDark
        LIGHT -> false
        DARK -> true
    }

    companion object {
        fun fromStored(value: String?): ThemeMode = if (value == null) SYSTEM else
            entries.firstOrNull { it.storageKey == value }
                ?: throw IllegalArgumentException("Invalid stored appearance theme mode")
    }
}

enum class ColorPalette(val storageKey: String) {
    DYNAMIC("dynamic"), FOREST("forest"), OCEAN("ocean"), VIOLET("violet"), ROSE("rose"), AMBER("amber");

    companion object {
        fun fromStored(value: String?): ColorPalette = if (value == null) DYNAMIC else
            entries.firstOrNull { it.storageKey == value }
                ?: throw IllegalArgumentException("Invalid stored appearance color palette")
    }
}

data class AppearancePreferences(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val colorPalette: ColorPalette = ColorPalette.DYNAMIC,
) {
    companion object {
        /** Only absent fields receive defaults. Explicit invalid data must remain untouched. */
        fun fromStored(themeMode: String?, colorPalette: String?): AppearancePreferences =
            AppearancePreferences(ThemeMode.fromStored(themeMode), ColorPalette.fromStored(colorPalette))
    }
}
