package com.flymero.mifimanager.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.compositeOver
import com.flymero.mifimanager.data.model.ThemeMode

internal fun resolveDarkTheme(mode: ThemeMode, systemDark: Boolean): Boolean = when (mode) {
    ThemeMode.SYSTEM -> systemDark
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

internal data class SystemBarBackgrounds(val status: Color, val navigation: Color)
internal data class SystemBarAppearance(val darkStatusIcons: Boolean, val darkNavigationIcons: Boolean)

/** Pick the better black/white contrast against the pixels we paint, not the OS theme. */
internal fun prefersDarkSystemBarIcons(background: Color): Boolean {
    val luminance = background.luminance()
    val blackContrast = (luminance + 0.05f) / 0.05f
    val whiteContrast = 1.05f / (luminance + 0.05f)
    return blackContrast >= whiteContrast
}

internal fun resolveSystemBarAppearance(backgrounds: SystemBarBackgrounds) = SystemBarAppearance(
    darkStatusIcons = prefersDarkSystemBarIcons(backgrounds.status),
    darkNavigationIcons = prefersDarkSystemBarIcons(backgrounds.navigation)
)

internal fun dialogSystemBarBackgrounds(host: SystemBarBackgrounds, scrim: Color) = SystemBarBackgrounds(
    scrim.compositeOver(host.status), scrim.compositeOver(host.navigation)
)

internal fun sheetSystemBarBackgrounds(host: SystemBarBackgrounds, container: Color, scrim: Color) =
    SystemBarBackgrounds(scrim.compositeOver(host.status), container)

internal data class SystemBarWindowPolicy(
    val statusBarColor: Int = 0,
    val navigationBarColor: Int = 0,
    val disableContrastProtection: Boolean,
    val updateNavigationAppearance: Boolean
)

internal fun systemBarWindowPolicy(sdk: Int, imeVisible: Boolean = false) = SystemBarWindowPolicy(
    disableContrastProtection = sdk >= 29,
    updateNavigationAppearance = !imeVisible
)

internal data class SystemBarProtectionInsets(
    val statusTop: Int, val navigationLeft: Int, val navigationRight: Int, val navigationBottom: Int
)

/** Insets are already physical pixels; the IME owns its own navigation background. */
internal fun systemBarProtectionInsets(
    statusTop: Int, cutoutTop: Int, navigationLeft: Int, navigationRight: Int,
    navigationBottom: Int, imeVisible: Boolean
) = SystemBarProtectionInsets(
    statusTop = maxOf(0, statusTop, cutoutTop),
    navigationLeft = if (imeVisible) 0 else maxOf(0, navigationLeft),
    navigationRight = if (imeVisible) 0 else maxOf(0, navigationRight),
    navigationBottom = if (imeVisible) 0 else maxOf(0, navigationBottom)
)
