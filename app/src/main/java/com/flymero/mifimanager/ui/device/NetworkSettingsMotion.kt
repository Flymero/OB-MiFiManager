package com.flymero.mifimanager.ui.device

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.flymero.mifimanager.ui.theme.mifiDefaultSpatialSpec
import com.flymero.mifimanager.ui.theme.mifiFastEffectsSpec

/** One transition owns the title, body and measured sheet height; never stack size animators. */
@Composable
internal fun NetworkSettingsEditorSheet(
    adding: Boolean,
    listTitle: String,
    editorTitle: String,
    label: String,
    onDismissRequest: () -> Unit,
    content: @Composable ColumnScope.(editorVisible: Boolean, pageActive: Boolean) -> Unit
) {
    val spatialSpec = mifiDefaultSpatialSpec<IntOffset>()
    val sizeSpec = mifiDefaultSpatialSpec<IntSize>()
    val effectsSpec = mifiFastEffectsSpec<Float>()
    val travel = with(LocalDensity.current) { 24.dp.roundToPx() }
    val focusManager = LocalFocusManager.current
    LaunchedEffect(adding) {
        // Do not carry an editor's keyboard/focus into its outgoing list transition.
        focusManager.clearFocus()
    }
    NetworkSettingsSheetContainer(onDismissRequest) {
        AnimatedContent(
            targetState = adding,
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.TopStart,
            label = label,
            transitionSpec = {
                val direction = if (targetState) 1 else -1
                (slideInHorizontally(spatialSpec) { direction * travel } + fadeIn(effectsSpec))
                    .togetherWith(slideOutHorizontally(spatialSpec) { -direction * travel } + fadeOut(effectsSpec))
                    .using(SizeTransform(clip = true) { _, _ -> sizeSpec })
            }
        ) { editorVisible ->
            // Render from AnimatedContent's key, not the latest outer adding state.
            // The outgoing page stays visually intact but cannot be clicked/read by accessibility.
            NetworkSettingsSheetPage(
                title = if (editorVisible) editorTitle else listTitle,
                active = editorVisible == adding
            ) {
                content(editorVisible, editorVisible == adding)
            }
        }
    }
}
