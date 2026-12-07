package com.flymero.mifimanager.data.model

enum class ThemeMode { SYSTEM, LIGHT, DARK }

enum class ThemeColorSource { PRESET, DYNAMIC, CUSTOM }

enum class ThemePaletteStyle {
    TONAL_SPOT, NEUTRAL, VIBRANT, EXPRESSIVE, RAINBOW, FRUIT_SALAD, MONOCHROME, FIDELITY, CONTENT
}

data class ThemeSettings(
    val mode: ThemeMode = ThemeMode.SYSTEM,
    val colorSource: ThemeColorSource = ThemeColorSource.PRESET,
    val presetId: String = "mifi_blue",
    val customColorArgb: Int = 0xFF2F5DA8.toInt(),
    val paletteStyle: ThemePaletteStyle = ThemePaletteStyle.TONAL_SPOT
)
