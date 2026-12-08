package com.flymero.mifimanager.ui.theme

import android.app.Activity
import android.os.Build
import androidx.annotation.StyleRes
import com.flymero.mifimanager.R
import com.flymero.mifimanager.data.local.DataStoreHelper
import com.flymero.mifimanager.data.model.ThemeMode
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** Read the existing settings before Activity.onCreate installs the launch theme. */
@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface SplashThemeEntryPoint {
    fun dataStore(): DataStoreHelper
}

@StyleRes
internal fun splashTheme(mode: ThemeMode): Int = when (mode) {
    ThemeMode.SYSTEM -> R.style.Theme_MiFiManager_Starting
    ThemeMode.LIGHT -> R.style.Theme_MiFiManager_Starting_Light
    ThemeMode.DARK -> R.style.Theme_MiFiManager_Starting_Dark
}

internal fun Activity.rememberSplashTheme(mode: ThemeMode) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        // Android draws the starting window before app code runs. Persist its theme now,
        // including the resource-qualified SYSTEM theme so scheduled changes keep working.
        splashScreen.setSplashScreenTheme(splashTheme(mode))
    }
}
