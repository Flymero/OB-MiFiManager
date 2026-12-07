package com.flymero.mifimanager

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.view.WindowCompat
import com.flymero.mifimanager.data.local.DataStoreHelper
import com.flymero.mifimanager.data.model.ThemeMode
import com.flymero.mifimanager.navigation.MiFiNavHost
import com.flymero.mifimanager.ui.theme.LocalThemeControl
import com.flymero.mifimanager.ui.theme.MiFiManagerTheme
import com.flymero.mifimanager.ui.theme.ThemeControl
import com.flymero.mifimanager.ui.theme.ThemePickerSheet
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var dataStore: DataStoreHelper

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            var themeSettings by remember { mutableStateOf(dataStore.getThemeSettings()) }
            var showThemePicker by rememberSaveable { mutableStateOf(false) }
            val systemDark = isSystemInDarkTheme()
            val darkMode = when (themeSettings.mode) {
                ThemeMode.SYSTEM -> systemDark
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            val themeControl = ThemeControl(
                settings = themeSettings,
                isDark = darkMode,
                openThemePicker = { showThemePicker = true }
            )
            SideEffect {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !darkMode
                    isAppearanceLightNavigationBars = !darkMode
                }
            }
            CompositionLocalProvider(LocalThemeControl provides themeControl) {
                MiFiManagerTheme(settings = themeSettings, darkTheme = darkMode) {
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
                                    dataStore.saveThemeSettings(it)
                                    themeSettings = it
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
