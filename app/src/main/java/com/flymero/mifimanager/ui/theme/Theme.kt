package com.flymero.mifimanager.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.flymero.mifimanager.data.model.ThemeColorSource
import com.flymero.mifimanager.data.model.ThemeSettings

data class ThemeControl(
    val settings: ThemeSettings = ThemeSettings(),
    val isDark: Boolean = false,
    val openThemePicker: () -> Unit = {},
    val toggleDarkMode: () -> Unit = {}
)

val LocalThemeControl = compositionLocalOf { ThemeControl() }
internal val LocalIsDarkTheme = compositionLocalOf { false }

object AppColors {
    @Composable
    fun successContainer(): Color =
        if (LocalIsDarkTheme.current) SuccessContainerDark else SuccessContainer

    @Composable
    fun warningContainer(): Color =
        if (LocalIsDarkTheme.current) WarningContainerDark else WarningContainer
}

@Composable
fun mifiColorScheme(settings: ThemeSettings, darkTheme: Boolean): ColorScheme {
    if (settings.colorSource == ThemeColorSource.DYNAMIC && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val context = LocalContext.current
        val configuration = LocalConfiguration.current
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        var resumeRevision by remember(lifecycle) { mutableIntStateOf(0) }
        DisposableEffect(lifecycle) {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) resumeRevision++
            }
            lifecycle.addObserver(observer)
            onDispose { lifecycle.removeObserver(observer) }
        }
        // Wallpaper colors can change while this activity is in the background.
        return remember(context, configuration, darkTheme, resumeRevision) {
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
    }

    val seed = if (settings.colorSource == ThemeColorSource.CUSTOM) {
        settings.customColorArgb
    } else {
        // Android versions before 12 use the selected preset for dynamic colors.
        themePreset(settings.presetId).colorArgb
    }
    return remember(seed, darkTheme, settings.paletteStyle) {
        generateThemeColorScheme(seed, darkTheme, settings.paletteStyle)
    }
}

@Composable
fun MiFiManagerTheme(
    settings: ThemeSettings = ThemeSettings(),
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = mifiColorScheme(settings, darkTheme)
    CompositionLocalProvider(LocalIsDarkTheme provides darkTheme) {
        MaterialExpressiveTheme(
            colorScheme = colorScheme,
            motionScheme = MotionScheme.expressive(),
            typography = Typography,
            content = content
        )
    }
}
