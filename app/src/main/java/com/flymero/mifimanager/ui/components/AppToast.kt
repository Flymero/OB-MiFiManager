package com.flymero.mifimanager.ui.components

import android.content.Context
import android.widget.Toast
import androidx.annotation.MainThread
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext

/** One presenter shared by the navigation root so result messages replace each other. */
class AppToast(context: Context) {
    private val applicationContext = context.applicationContext
    private var currentToast: Toast? = null

    @MainThread
    fun show(message: String) {
        val text = message.trim()
        if (text.isEmpty()) return
        currentToast?.cancel()
        currentToast = Toast.makeText(applicationContext, text, Toast.LENGTH_SHORT).also { it.show() }
    }

    @MainThread
    fun cancel() {
        currentToast?.cancel()
        currentToast = null
    }
}

val LocalAppToast = staticCompositionLocalOf<AppToast> { error("No AppToast provided") }

@Composable
fun rememberAppToast(): AppToast {
    val applicationContext = LocalContext.current.applicationContext
    val presenter = remember(applicationContext) { AppToast(applicationContext) }
    DisposableEffect(presenter) {
        onDispose { presenter.cancel() }
    }
    return presenter
}
