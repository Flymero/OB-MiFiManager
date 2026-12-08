package com.flymero.mifimanager.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.view.ViewTreeObserver
import android.view.Window
import android.view.WindowManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

internal val LocalSystemBarBackgrounds = staticCompositionLocalOf {
    SystemBarBackgrounds(Color.White, Color.White)
}

/** The activity and each modal window own their appearance; no global dark-mode guess. */
@Composable
internal fun SystemBarsEffect(backgrounds: SystemBarBackgrounds = LocalSystemBarBackgrounds.current) {
    val view = LocalView.current
    if (view.isInEditMode) return
    val window = (view.parent as? DialogWindowProvider)?.window ?: view.context.findActivity()?.window ?: return
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val imeVisible = WindowInsets.isImeVisible
    val appearance = remember(backgrounds) { resolveSystemBarAppearance(backgrounds) }
    val latestAppearance = rememberUpdatedState(appearance)
    val latestImeVisible = rememberUpdatedState(imeVisible)
    SideEffect { window.applySystemBarAppearance(appearance, imeVisible) }
    DisposableEffect(view, window, lifecycle, imeVisible, appearance) {
        fun apply() { window.applySystemBarAppearance(latestAppearance.value, latestImeVisible.value) }
        // Some OEMs restore their own flags after a dialog/IME or foreground transition.
        val reapply = Runnable { if (view.isAttachedToWindow && view.hasWindowFocus()) apply() }
        val observer = view.viewTreeObserver
        val focusListener = ViewTreeObserver.OnWindowFocusChangeListener { focused ->
            if (focused) { apply(); view.removeCallbacks(reapply); view.post(reapply) }
        }
        val lifecycleListener = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                apply(); view.removeCallbacks(reapply); view.post(reapply)
            }
        }
        observer.addOnWindowFocusChangeListener(focusListener)
        lifecycle.addObserver(lifecycleListener)
        view.post(reapply)
        onDispose {
            view.removeCallbacks(reapply)
            if (observer.isAlive) observer.removeOnWindowFocusChangeListener(focusListener)
            else view.viewTreeObserver.removeOnWindowFocusChangeListener(focusListener)
            lifecycle.removeObserver(lifecycleListener)
        }
    }
}

@Suppress("DEPRECATION")
internal fun Window.applySystemBarAppearance(appearance: SystemBarAppearance, imeVisible: Boolean = false) {
    val policy = systemBarWindowPolicy(Build.VERSION.SDK_INT, imeVisible)
    clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS or WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION)
    addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
    statusBarColor = policy.statusBarColor
    navigationBarColor = policy.navigationBarColor
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && policy.disableContrastProtection) {
        isStatusBarContrastEnforced = false
        isNavigationBarContrastEnforced = false
    }
    WindowCompat.getInsetsController(this, decorView).apply {
        isAppearanceLightStatusBars = appearance.darkStatusIcons
        // Let the keyboard style its own handle; reapply the app style when it closes.
        if (policy.updateNavigationAppearance) isAppearanceLightNavigationBars = appearance.darkNavigationIcons
    }
    // Do not hide system bars or change their visibility/gesture behavior.
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SheetSystemBarsEffect(containerColor: Color = BottomSheetDefaults.ContainerColor) {
    val host = LocalSystemBarBackgrounds.current
    SystemBarsEffect(sheetSystemBarBackgrounds(host, containerColor, BottomSheetDefaults.ScrimColor))
}

@Composable
internal fun DialogSystemBarsEffect(scrimOpacity: Float? = null) {
    val host = LocalSystemBarBackgrounds.current
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window
    val opacity = scrimOpacity ?: window?.attributes?.dimAmount ?: 0.32f
    val dim = Color.Black.copy(alpha = opacity.coerceIn(0f, 1f))
    SystemBarsEffect(dialogSystemBarBackgrounds(host, dim))
}

/** Paint only the system-safe areas, using the same surfaces as the adjacent app UI. */
@Composable
internal fun SystemBarProtection(backgrounds: SystemBarBackgrounds) {
    val status = WindowInsets.statusBars
    val cutout = WindowInsets.displayCutout
    val navigation = WindowInsets.navigationBars
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val imeVisible = WindowInsets.isImeVisible
    Canvas(Modifier.fillMaxSize()) {
        val insets = systemBarProtectionInsets(
            status.getTop(density), cutout.getTop(density),
            navigation.getLeft(density, direction), navigation.getRight(density, direction),
            navigation.getBottom(density), imeVisible
        )
        val bottom = insets.navigationBottom.toFloat().coerceAtMost(size.height)
        val left = insets.navigationLeft.toFloat().coerceAtMost(size.width)
        val right = insets.navigationRight.toFloat().coerceAtMost(size.width)
        if (bottom > 0) drawRect(backgrounds.navigation, Offset(0f, size.height - bottom), Size(size.width, bottom))
        if (left > 0) drawRect(backgrounds.navigation, size = Size(left, size.height))
        if (right > 0) drawRect(backgrounds.navigation, Offset(size.width - right, 0f), Size(right, size.height))
        val top = insets.statusTop.toFloat().coerceAtMost(size.height)
        if (top > 0) drawRect(backgrounds.status, size = Size(size.width, top))
    }
}

private fun Context.findActivity(): Activity? {
    var current = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        val base = current.baseContext
        if (base === current) return null
        current = base
    }
    return current as? Activity
}
