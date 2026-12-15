package com.flymero.mifimanager

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import com.flymero.mifimanager.data.model.ThemePaletteStyle
import com.flymero.mifimanager.data.model.ThemeSettings
import com.flymero.mifimanager.ui.theme.ThemePresets
import com.flymero.mifimanager.ui.theme.generateThemeColorScheme
import com.flymero.mifimanager.ui.theme.styleSwatch
import com.flymero.mifimanager.ui.theme.themePreset
import org.junit.Assert.*
import org.junit.Test

class ThemePalettesTest {
    @Test fun presetsHaveStableUniqueIdsAndUnknownIdsFallBackToOriginalBlue() {
        assertEquals(7, ThemePresets.size)
        assertEquals(ThemePresets.size, ThemePresets.map { it.id }.distinct().size)
        assertEquals(ThemeSettings().customColorArgb, themePreset("mifi_blue").colorArgb)
        assertEquals(themePreset("mifi_blue"), themePreset("removed-preset"))
        assertEquals(themePreset("mifi_blue"), themePreset(""))
    }

    @Test fun styleSwatchesMatchAppliedColorsInBothModes() {
        for (sample in samples) {
            val swatch = styleSwatch(sample.seed, sample.dark, sample.style)
            assertEquals(sample.label, sample.scheme.primary, swatch.primary)
            assertEquals(sample.label, sample.scheme.secondaryContainer, swatch.secondaryContainer)
            assertEquals(sample.label, sample.scheme.tertiary, swatch.tertiary)
        }
    }

    @Test fun everyStyleKeepsTextReadableWithPresetsAndExtremeSeedsInBothModes() {
        for (sample in samples) {
            val scheme = sample.scheme
            allRoles(scheme).forEach { (name, color) ->
                assertEquals("${sample.label}: $name must be opaque", 1f, color.alpha, 0f)
            }
            val textPairs = listOf(
                Triple("primary", scheme.primary, scheme.onPrimary),
                Triple("primaryContainer", scheme.primaryContainer, scheme.onPrimaryContainer),
                Triple("secondary", scheme.secondary, scheme.onSecondary),
                Triple("secondaryContainer", scheme.secondaryContainer, scheme.onSecondaryContainer),
                Triple("tertiary", scheme.tertiary, scheme.onTertiary),
                Triple("tertiaryContainer", scheme.tertiaryContainer, scheme.onTertiaryContainer),
                Triple("error", scheme.error, scheme.onError),
                Triple("errorContainer", scheme.errorContainer, scheme.onErrorContainer),
                Triple("background", scheme.background, scheme.onBackground),
                Triple("surface", scheme.surface, scheme.onSurface),
                Triple("surfaceVariant", scheme.surfaceVariant, scheme.onSurfaceVariant),
                Triple("surfaceContainerLowest", scheme.surfaceContainerLowest, scheme.onSurface),
                Triple("surfaceContainerLow", scheme.surfaceContainerLow, scheme.onSurface),
                Triple("surfaceContainer", scheme.surfaceContainer, scheme.onSurface),
                Triple("surfaceContainerHigh", scheme.surfaceContainerHigh, scheme.onSurface),
                Triple("surfaceContainerHighest", scheme.surfaceContainerHighest, scheme.onSurface),
                Triple("inverseSurface", scheme.inverseSurface, scheme.inverseOnSurface),
                Triple("primaryFixed", scheme.primaryFixed, scheme.onPrimaryFixed),
                Triple("primaryFixedDim", scheme.primaryFixedDim, scheme.onPrimaryFixed),
                Triple("primaryFixedVariant", scheme.primaryFixed, scheme.onPrimaryFixedVariant),
                Triple("secondaryFixed", scheme.secondaryFixed, scheme.onSecondaryFixed),
                Triple("secondaryFixedDim", scheme.secondaryFixedDim, scheme.onSecondaryFixed),
                Triple("secondaryFixedVariant", scheme.secondaryFixed, scheme.onSecondaryFixedVariant),
                Triple("tertiaryFixed", scheme.tertiaryFixed, scheme.onTertiaryFixed),
                Triple("tertiaryFixedDim", scheme.tertiaryFixedDim, scheme.onTertiaryFixed),
                Triple("tertiaryFixedVariant", scheme.tertiaryFixed, scheme.onTertiaryFixedVariant)
            )
            textPairs.forEach { (name, background, foreground) ->
                val contrast = contrastRatio(background, foreground)
                // WCAG normal-text target is 4.5; allow 8-bit HCT rounding at the boundary.
                assertTrue("${sample.label}: $name contrast is $contrast", contrast >= 4.45)
            }
        }
    }

    @Test fun surfaceHierarchyAndForegroundDirectionFollowActualThemeMode() {
        for (sample in samples) {
            val scheme = sample.scheme
            val surfaces = listOf(
                scheme.surfaceContainerLowest, scheme.surfaceContainerLow,
                scheme.surfaceContainer, scheme.surfaceContainerHigh, scheme.surfaceContainerHighest
            ).map { it.luminance() }
            assertEquals(sample.label, sample.dark, scheme.onSurface.luminance() > scheme.surface.luminance())
            assertEquals(sample.label, sample.dark, scheme.onError.luminance() < scheme.error.luminance())
            surfaces.zipWithNext().forEach { (lower, higher) ->
                assertTrue("${sample.label}: surface hierarchy", if (sample.dark) lower <= higher else lower >= higher)
            }
        }
    }

    @Test fun monochromeIgnoresSeedButRetainsSemanticErrorColor() {
        for (dark in listOf(false, true)) {
            val blue = generateThemeColorScheme(0xFF0000FF.toInt(), dark, ThemePaletteStyle.MONOCHROME)
            val red = generateThemeColorScheme(0xFFFF0000.toInt(), dark, ThemePaletteStyle.MONOCHROME)
            assertEquals(allRoles(blue), allRoles(red))
            assertEquals(blue.primary.red, blue.primary.green, 0.01f)
            assertEquals(blue.primary.green, blue.primary.blue, 0.01f)
            assertTrue(blue.error.red > blue.error.green)
        }
    }

    @Test fun chromaticStylesReactToSeedsAndProduceDifferentPalettes() {
        for (dark in listOf(false, true)) {
            val palettes = ThemePaletteStyle.entries.map { style ->
                val blue = generateThemeColorScheme(0xFF1F5FD6.toInt(), dark, style)
                if (style != ThemePaletteStyle.MONOCHROME) {
                    val red = generateThemeColorScheme(0xFFFF0000.toInt(), dark, style)
                    assertNotEquals("$style dark=$dark must react to the seed", blue.primary, red.primary)
                }
                allRoles(blue).values.map { it.toArgb() }
            }
            assertEquals("Each style should change the palette", ThemePaletteStyle.entries.size, palettes.distinct().size)
        }
    }

    @Test fun transparentCustomSeedsAreTreatedAsOpaqueRgb() {
        for (style in ThemePaletteStyle.entries) {
            for (dark in listOf(false, true)) {
                val opaque = generateThemeColorScheme(0xFF7744AA.toInt(), dark, style)
                val transparent = generateThemeColorScheme(0x007744AA, dark, style)
                assertEquals("$style dark=$dark", allRoles(opaque), allRoles(transparent))
            }
        }
    }

    private data class Sample(val seed: Int, val dark: Boolean, val style: ThemePaletteStyle) {
        val label = "${seed.toUInt().toString(16)} $style dark=$dark"
        val scheme = generateThemeColorScheme(seed, dark, style)
    }

    private fun contrastRatio(first: Color, second: Color): Double {
        val firstLuminance = first.luminance().toDouble()
        val secondLuminance = second.luminance().toDouble()
        return (maxOf(firstLuminance, secondLuminance) + 0.05) /
            (minOf(firstLuminance, secondLuminance) + 0.05)
    }

    private fun allRoles(scheme: ColorScheme): Map<String, Color> = with(scheme) {
        mapOf(
            "primary" to primary, "onPrimary" to onPrimary,
            "primaryContainer" to primaryContainer, "onPrimaryContainer" to onPrimaryContainer,
            "inversePrimary" to inversePrimary, "secondary" to secondary, "onSecondary" to onSecondary,
            "secondaryContainer" to secondaryContainer, "onSecondaryContainer" to onSecondaryContainer,
            "tertiary" to tertiary, "onTertiary" to onTertiary,
            "tertiaryContainer" to tertiaryContainer, "onTertiaryContainer" to onTertiaryContainer,
            "background" to background, "onBackground" to onBackground,
            "surface" to surface, "onSurface" to onSurface, "surfaceVariant" to surfaceVariant,
            "onSurfaceVariant" to onSurfaceVariant, "surfaceTint" to surfaceTint,
            "inverseSurface" to inverseSurface, "inverseOnSurface" to inverseOnSurface,
            "error" to error, "onError" to onError, "errorContainer" to errorContainer,
            "onErrorContainer" to onErrorContainer, "outline" to outline, "outlineVariant" to outlineVariant,
            "scrim" to scrim, "surfaceBright" to surfaceBright, "surfaceDim" to surfaceDim,
            "surfaceContainer" to surfaceContainer, "surfaceContainerHigh" to surfaceContainerHigh,
            "surfaceContainerHighest" to surfaceContainerHighest, "surfaceContainerLow" to surfaceContainerLow,
            "surfaceContainerLowest" to surfaceContainerLowest, "primaryFixed" to primaryFixed,
            "primaryFixedDim" to primaryFixedDim, "onPrimaryFixed" to onPrimaryFixed,
            "onPrimaryFixedVariant" to onPrimaryFixedVariant, "secondaryFixed" to secondaryFixed,
            "secondaryFixedDim" to secondaryFixedDim, "onSecondaryFixed" to onSecondaryFixed,
            "onSecondaryFixedVariant" to onSecondaryFixedVariant, "tertiaryFixed" to tertiaryFixed,
            "tertiaryFixedDim" to tertiaryFixedDim, "onTertiaryFixed" to onTertiaryFixed,
            "onTertiaryFixedVariant" to onTertiaryFixedVariant
        )
    }

    companion object {
        private val samples by lazy {
            val seeds = ThemePresets.map { it.colorArgb } + listOf(
                0xFF000000.toInt(), 0xFFFFFFFF.toInt(), 0xFF808080.toInt(),
                0xFFFF0000.toInt(), 0xFF00FF00.toInt(), 0xFF0000FF.toInt(),
                0xFFFFFF00.toInt(), 0xFFFF00FF.toInt(), 0xFF00FFFF.toInt()
            )
            seeds.flatMap { seed ->
                ThemePaletteStyle.entries.flatMap { style ->
                    listOf(false, true).map { dark -> Sample(seed, dark, style) }
                }
            }
        }
    }
}
