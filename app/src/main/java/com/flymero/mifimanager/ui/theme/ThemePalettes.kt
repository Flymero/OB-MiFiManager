package com.flymero.mifimanager.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import com.flymero.mifimanager.data.model.ThemePaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import com.materialkolor.hct.Hct
import com.materialkolor.scheme.DynamicScheme
import com.materialkolor.scheme.SchemeContent
import com.materialkolor.scheme.SchemeExpressive
import com.materialkolor.scheme.SchemeFidelity
import com.materialkolor.scheme.SchemeFruitSalad
import com.materialkolor.scheme.SchemeMonochrome
import com.materialkolor.scheme.SchemeNeutral
import com.materialkolor.scheme.SchemeRainbow
import com.materialkolor.scheme.SchemeTonalSpot
import com.materialkolor.scheme.SchemeVibrant

data class ThemePreset(val id: String, val name: String, val colorArgb: Int)

val ThemePresets: List<ThemePreset> = listOf(
    ThemePreset("mifi_blue", "原蓝", 0xFF2F5DA8.toInt()),
    // Seed colors referenced from 5151561/Trackr ThemeColors.kt (MIT), commit
    // 178eb648a654e132c430b6b31e1956378c04397f; this app retains its own theme UI.
    ThemePreset("blue", "晴蓝", 0xFF1F5FD6.toInt()),
    ThemePreset("teal", "青绿", 0xFF00796B.toInt()),
    ThemePreset("violet", "雾紫", 0xFF7954A1.toInt()),
    ThemePreset("pink", "樱粉", 0xFFB34F78.toInt()),
    ThemePreset("orange", "暖橙", 0xFFAA5C12.toInt()),
    ThemePreset("slate", "岩灰", 0xFF66717E.toInt())
)

fun themePreset(id: String): ThemePreset =
    ThemePresets.firstOrNull { it.id == id } ?: ThemePresets.first()

/** Pure generation shared by the application and its local theme preview. */
fun generateThemeColorScheme(
    seedArgb: Int,
    darkTheme: Boolean,
    style: ThemePaletteStyle
): ColorScheme = materialScheme(seedArgb, darkTheme, style).toComposeColorScheme()

internal data class StyleSwatch(val primary: Color, val secondaryContainer: Color, val tertiary: Color)

// The picker only needs three roles per style, not nine full Compose color schemes.
internal fun styleSwatch(seedArgb: Int, darkTheme: Boolean, style: ThemePaletteStyle): StyleSwatch =
    with(materialScheme(seedArgb, darkTheme, style)) {
        StyleSwatch(Color(primary), Color(secondaryContainer), Color(tertiary))
    }

private fun materialScheme(seedArgb: Int, darkTheme: Boolean, style: ThemePaletteStyle): DynamicScheme {
    val source = Hct.fromInt(seedArgb or 0xFF000000.toInt())
    val spec = ColorSpec.SpecVersion.SPEC_2021
    return when (style) {
        ThemePaletteStyle.TONAL_SPOT -> SchemeTonalSpot(source, darkTheme, 0.0, spec)
        ThemePaletteStyle.NEUTRAL -> SchemeNeutral(source, darkTheme, 0.0, spec)
        ThemePaletteStyle.VIBRANT -> SchemeVibrant(source, darkTheme, 0.0, spec)
        ThemePaletteStyle.EXPRESSIVE -> SchemeExpressive(source, darkTheme, 0.0, spec)
        ThemePaletteStyle.RAINBOW -> SchemeRainbow(source, darkTheme, 0.0, spec)
        ThemePaletteStyle.FRUIT_SALAD -> SchemeFruitSalad(source, darkTheme, 0.0, spec)
        ThemePaletteStyle.MONOCHROME -> SchemeMonochrome(source, darkTheme, 0.0, spec)
        ThemePaletteStyle.FIDELITY -> SchemeFidelity(source, darkTheme, 0.0, spec)
        ThemePaletteStyle.CONTENT -> SchemeContent(source, darkTheme, 0.0, spec)
    }
}

private fun DynamicScheme.toComposeColorScheme() = ColorScheme(
    primary = Color(primary),
    onPrimary = Color(onPrimary),
    primaryContainer = Color(primaryContainer),
    onPrimaryContainer = Color(onPrimaryContainer),
    inversePrimary = Color(inversePrimary),
    secondary = Color(secondary),
    onSecondary = Color(onSecondary),
    secondaryContainer = Color(secondaryContainer),
    onSecondaryContainer = Color(onSecondaryContainer),
    tertiary = Color(tertiary),
    onTertiary = Color(onTertiary),
    tertiaryContainer = Color(tertiaryContainer),
    onTertiaryContainer = Color(onTertiaryContainer),
    background = Color(background),
    onBackground = Color(onBackground),
    surface = Color(surface),
    onSurface = Color(onSurface),
    surfaceVariant = Color(surfaceVariant),
    onSurfaceVariant = Color(onSurfaceVariant),
    surfaceTint = Color(surfaceTint),
    inverseSurface = Color(inverseSurface),
    inverseOnSurface = Color(inverseOnSurface),
    error = Color(error),
    onError = Color(onError),
    errorContainer = Color(errorContainer),
    onErrorContainer = Color(onErrorContainer),
    outline = Color(outline),
    outlineVariant = Color(outlineVariant),
    scrim = Color(scrim),
    surfaceBright = Color(surfaceBright),
    surfaceDim = Color(surfaceDim),
    surfaceContainer = Color(surfaceContainer),
    surfaceContainerHigh = Color(surfaceContainerHigh),
    surfaceContainerHighest = Color(surfaceContainerHighest),
    surfaceContainerLow = Color(surfaceContainerLow),
    surfaceContainerLowest = Color(surfaceContainerLowest),
    primaryFixed = Color(primaryFixed),
    primaryFixedDim = Color(primaryFixedDim),
    onPrimaryFixed = Color(onPrimaryFixed),
    onPrimaryFixedVariant = Color(onPrimaryFixedVariant),
    secondaryFixed = Color(secondaryFixed),
    secondaryFixedDim = Color(secondaryFixedDim),
    onSecondaryFixed = Color(onSecondaryFixed),
    onSecondaryFixedVariant = Color(onSecondaryFixedVariant),
    tertiaryFixed = Color(tertiaryFixed),
    tertiaryFixedDim = Color(tertiaryFixedDim),
    onTertiaryFixed = Color(onTertiaryFixed),
    onTertiaryFixedVariant = Color(onTertiaryFixedVariant)
)
