package com.flymero.mifimanager

import android.os.Bundle
import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.flymero.mifimanager.data.model.ThemeMode
import com.flymero.mifimanager.data.model.ThemeSettings
import androidx.activity.SystemBarStyle
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.flymero.mifimanager.data.local.DataStoreHelper
import com.flymero.mifimanager.navigation.MiFiNavHost
import com.flymero.mifimanager.ui.theme.LocalThemeControl
import com.flymero.mifimanager.ui.theme.MiFiManagerTheme
import com.flymero.mifimanager.ui.theme.ThemeControl
import com.flymero.mifimanager.ui.theme.ThemePickerSheet
import com.flymero.mifimanager.ui.theme.LocalSystemBarBackgrounds
import com.flymero.mifimanager.ui.theme.SystemBarAppearance
import com.flymero.mifimanager.ui.theme.SystemBarBackgrounds
import com.flymero.mifimanager.ui.theme.applySystemBarAppearance
import com.flymero.mifimanager.ui.theme.resolveDarkTheme
import com.flymero.mifimanager.ui.theme.SplashThemeEntryPoint
import com.flymero.mifimanager.ui.theme.rememberSplashTheme
import com.flymero.mifimanager.ui.theme.splashTheme
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.EntryPointAccessors
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var dataStore: DataStoreHelper

    override fun onCreate(savedInstanceState: Bundle?) {
        val initialSettings = EntryPointAccessors.fromApplication(
            applicationContext, SplashThemeEntryPoint::class.java
        ).dataStore().getThemeSettings()
        setTheme(splashTheme(initialSettings.mode))
        installSplashScreen()
        super.onCreate(savedInstanceState)
        rememberSplashTheme(initialSettings.mode)
        val initialDark = resolveDarkTheme(
            initialSettings.mode,
            resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        )
        // Transparent on older Android too; don't let the OS theme pick a white navigation scrim.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(0, 0) { initialDark },
            navigationBarStyle = SystemBarStyle.auto(0, 0) { initialDark }
        )
        window.applySystemBarAppearance(SystemBarAppearance(!initialDark, !initialDark))
        setContent {
            var themeSettings by remember { mutableStateOf(initialSettings) }
            var showThemePicker by rememberSaveable { mutableStateOf(false) }
            val systemDark = isSystemInDarkTheme()
            val darkMode = resolveDarkTheme(themeSettings.mode, systemDark)
            fun applyTheme(settings: ThemeSettings) {
                dataStore.saveThemeSettings(settings)
                rememberSplashTheme(settings.mode)
                themeSettings = settings
            }
            val themeControl = ThemeControl(
                settings = themeSettings,
                isDark = darkMode,
                openThemePicker = { showThemePicker = true },
                toggleDarkMode = {
                    applyTheme(themeSettings.copy(mode = if (darkMode) ThemeMode.LIGHT else ThemeMode.DARK))
                }
            )
            CompositionLocalProvider(
                LocalThemeControl provides themeControl,
                com.flymero.mifimanager.ui.components.LocalPagePollingEnabled provides !showThemePicker
            ) {
                MiFiManagerTheme(settings = themeSettings, darkTheme = darkMode) {
                    CompositionLocalProvider(LocalSystemBarBackgrounds provides SystemBarBackgrounds(
                        MaterialTheme.colorScheme.background, MaterialTheme.colorScheme.surface
                    )) {
                        Surface(
                            modifier = Modifier.fillMaxSize(),
                            color = MaterialTheme.colorScheme.background
                        ) {
                            MiFiNavHost()
                            if (showThemePicker) {
                                ThemePickerSheet(
                                    settings = themeSettings,
                                    onDismiss = { showThemePicker = false },
                                    onApply = {
                                        applyTheme(it)
                                        showThemePicker = false
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
