package com.flymero.mifimanager.ui.components

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.LifecycleResumeEffect

/** Navigation RESUMED, rather than the lifetime of a retained ViewModel, owns ordinary polling. */
val LocalPagePollingEnabled = staticCompositionLocalOf { true }

@Composable
fun PageActivityEffect(enabled: Boolean = true, key: Any? = Unit, onActive: (Boolean) -> Unit) {
    val callback = rememberUpdatedState(onActive)
    val active = enabled && LocalPagePollingEnabled.current
    LifecycleResumeEffect(active, key) {
        callback.value(active)
        onPauseOrDispose { callback.value(false) }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ExpressiveRefreshBox(
    refreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable BoxScope.() -> Unit
) {
    val pullState = rememberPullToRefreshState()
    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = onRefresh,
        state = pullState,
        enabled = enabled && !refreshing,
        modifier = modifier.fillMaxSize().semantics {
            if (enabled && !refreshing) customActions = listOf(
                CustomAccessibilityAction("刷新") { onRefresh(); true }
            )
        },
        indicator = {
            PullToRefreshDefaults.LoadingIndicator(
                state = pullState,
                isRefreshing = refreshing,
                modifier = Modifier.align(Alignment.TopCenter)
            )
        },
        content = content
    )
}
