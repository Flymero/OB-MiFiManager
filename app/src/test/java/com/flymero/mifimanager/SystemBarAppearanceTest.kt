package com.flymero.mifimanager

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.flymero.mifimanager.data.model.ThemeMode
import com.flymero.mifimanager.data.model.ThemePaletteStyle
import com.flymero.mifimanager.ui.theme.*
import org.junit.Assert.*
import org.junit.Test

class SystemBarAppearanceTest {
    @Test fun forcedAppAppearanceDoesNotFollowTheOppositeSystemTheme() {
        assertFalse(resolveDarkTheme(ThemeMode.LIGHT, systemDark = true))
        assertTrue(resolveDarkTheme(ThemeMode.DARK, systemDark = false))
        assertFalse(resolveDarkTheme(ThemeMode.LIGHT, systemDark = false))
        assertTrue(resolveDarkTheme(ThemeMode.DARK, systemDark = true))
    }

    @Test fun systemModeStillFollowsSystemChanges() {
        assertFalse(resolveDarkTheme(ThemeMode.SYSTEM, systemDark = false))
        assertTrue(resolveDarkTheme(ThemeMode.SYSTEM, systemDark = true))
    }

    @Test fun whiteSurfacesNeverGetWhiteSystemBarIcons() {
        assertEquals(SystemBarAppearance(true, true), resolveSystemBarAppearance(SystemBarBackgrounds(Color.White, Color.White)))
    }

    @Test fun blackSurfacesNeverGetBlackSystemBarIcons() {
        assertEquals(SystemBarAppearance(false, false), resolveSystemBarAppearance(SystemBarBackgrounds(Color.Black, Color.Black)))
    }

    @Test fun statusAndNavigationCanUseDifferentIconAppearance() {
        assertEquals(SystemBarAppearance(true, false), resolveSystemBarAppearance(SystemBarBackgrounds(Color.White, Color.Black)))
        assertEquals(SystemBarAppearance(false, true), resolveSystemBarAppearance(SystemBarBackgrounds(Color.Black, Color.White)))
    }

    @Test fun intermediateAndChromaticSurfacesAlwaysChooseTheBetterContrast() {
        listOf(Color.Gray, Color.Red, Color.Green, Color.Blue, Color(0xFF757575), Color(0xFF777777)).forEach { background ->
            val luminance = background.luminance()
            val black = (luminance + 0.05f) / 0.05f
            val white = 1.05f / (luminance + 0.05f)
            val useBlack = prefersDarkSystemBarIcons(background)
            val selected = if (useBlack) black else white
            assertTrue("$background: $selected", selected >= 4.5f)
            assertTrue(selected >= if (useBlack) white else black)
        }
    }

    @Test fun everyPresetAndPaletteStyleHasReadableBarsInBothAppModes() {
        ThemePresets.forEach { preset ->
            ThemePaletteStyle.entries.forEach { style ->
                listOf(false, true).forEach { dark ->
                    val scheme = generateThemeColorScheme(preset.colorArgb, dark, style)
                    val appearance = resolveSystemBarAppearance(SystemBarBackgrounds(scheme.background, scheme.surface))
                    assertEquals("${preset.id}/$style/$dark", !dark, appearance.darkStatusIcons)
                    assertEquals("${preset.id}/$style/$dark", !dark, appearance.darkNavigationIcons)
                }
            }
        }
    }

    @Test fun darkPreviewSheetDoesNotGiveWhiteIconsToTheLightActivityStatusArea() {
        val host = SystemBarBackgrounds(Color.White, Color.White)
        val preview = sheetSystemBarBackgrounds(host, Color.Black, Color.Black.copy(alpha = 0.32f))
        assertEquals(SystemBarAppearance(true, false), resolveSystemBarAppearance(preview))
        assertEquals(SystemBarBackgrounds(Color.White, Color.White), host)
    }

    @Test fun lightPreviewSheetDoesNotGiveBlackIconsToTheDarkActivityStatusArea() {
        val host = SystemBarBackgrounds(Color.Black, Color.Black)
        val preview = sheetSystemBarBackgrounds(host, Color.White, Color.Black.copy(alpha = 0.32f))
        assertEquals(SystemBarAppearance(false, true), resolveSystemBarAppearance(preview))
    }

    @Test fun dialogIconAppearanceUsesTheActualScrimmedHostAndRestoresItsUnchangedColors() {
        val host = SystemBarBackgrounds(Color.White, Color.White)
        val opening = dialogSystemBarBackgrounds(host, Color.Transparent)
        val dimmed = dialogSystemBarBackgrounds(host, Color.Black.copy(alpha = 0.7f))
        assertEquals(SystemBarAppearance(true, true), resolveSystemBarAppearance(opening))
        assertEquals(SystemBarAppearance(false, false), resolveSystemBarAppearance(dimmed))
        assertEquals(SystemBarAppearance(true, true), resolveSystemBarAppearance(host))
    }

    @Test fun navigationIsTransparentEvenBeforeAndroidTenAndNativeContrastIsDisabledWhenSupported() {
        listOf(26, 27, 28, 29, 30, 31, 34, 35, 36, 37).forEach { sdk ->
            val policy = systemBarWindowPolicy(sdk)
            assertEquals(0, policy.statusBarColor)
            assertEquals(0, policy.navigationBarColor)
            assertEquals(sdk >= 29, policy.disableContrastProtection)
        }
    }

    @Test fun keyboardNavigationAppearanceIsNotOverwrittenByTheActivity() {
        assertFalse(systemBarWindowPolicy(35, imeVisible = true).updateNavigationAppearance)
        assertTrue(systemBarWindowPolicy(35, imeVisible = false).updateNavigationAppearance)
    }

    @Test fun noSystemInsetsMeansNoArtificialSystemBarStrips() {
        assertEquals(SystemBarProtectionInsets(0, 0, 0, 0), systemBarProtectionInsets(0, 0, 0, 0, 0, false))
    }

    @Test fun topProtectionCoversTallCutoutsWithoutAddingStatusAndCutoutHeightsTwice() {
        assertEquals(48, systemBarProtectionInsets(24, 48, 0, 0, 24, false).statusTop)
        assertEquals(48, systemBarProtectionInsets(48, 24, 0, 0, 24, false).statusTop)
    }

    @Test fun landscapeSideNavigationAndBottomGestureInsetsAreKeptSeparate() {
        assertEquals(SystemBarProtectionInsets(24, 48, 0, 0), systemBarProtectionInsets(24, 0, 48, 0, 0, false))
        assertEquals(SystemBarProtectionInsets(24, 0, 48, 0), systemBarProtectionInsets(24, 0, 0, 48, 0, false))
        assertEquals(SystemBarProtectionInsets(24, 0, 0, 24), systemBarProtectionInsets(24, 0, 0, 0, 24, false))
    }

    @Test fun keyboardDoesNotCreateAnAppColoredGutterAboveTheIme() {
        assertEquals(SystemBarProtectionInsets(48, 0, 0, 0), systemBarProtectionInsets(24, 48, 48, 48, 24, true))
    }

    @Test fun invalidInsetsCannotProduceNegativeProtectionSizes() {
        assertEquals(SystemBarProtectionInsets(0, 0, 0, 0), systemBarProtectionInsets(-1, -1, -1, -1, -1, false))
    }
}
