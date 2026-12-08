package com.flymero.mifimanager.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import com.flymero.mifimanager.ui.theme.DialogSystemBarsEffect
import com.flymero.mifimanager.ui.theme.mifiDefaultEffectsSpec
import com.flymero.mifimanager.ui.theme.mifiDefaultSpatialSpec
import kotlinx.coroutines.flow.first

/** A theme-aware confirmation with Expressive motion and an opt-in destructive action style. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MiFiConfirmationDialog(
    title: String,
    explanation: String,
    confirmLabel: String,
    icon: ImageVector,
    canConfirm: Boolean,
    destructive: Boolean = false,
    onResult: (confirmed: Boolean) -> Unit
) {
    val visibility = remember { MutableTransitionState(false).apply { targetState = true } }
    var closingResult by remember { mutableStateOf<Boolean?>(null) }
    val latestOnResult by rememberUpdatedState(onResult)
    val effectsSpec = mifiDefaultEffectsSpec<Float>()
    val spatialSpec = mifiDefaultSpatialSpec<Float>()
    val transition = rememberTransition(visibility, label = "confirmation-dialog")
    val scrimOpacity by transition.animateFloat(
        transitionSpec = { effectsSpec }, label = "confirmation-scrim"
    ) { visible -> if (visible) 0.32f else 0f }

    fun close(confirmed: Boolean) {
        if (closingResult != null) return // Double taps/back/outside clicks resolve only once.
        closingResult = confirmed && canConfirm
        visibility.targetState = false
    }

    LaunchedEffect(canConfirm) {
        if (!canConfirm) {
            // Invalidate even an already-confirmed closing dialog if a read/write disables it.
            closingResult = false
            visibility.targetState = false
        }
    }
    LaunchedEffect(visibility) {
        snapshotFlow { visibility.isIdle && !visibility.currentState && !visibility.targetState }
            .first { it }
        latestOnResult(closingResult == true)
    }

    BasicAlertDialog(onDismissRequest = { close(false) }) {
        DialogSystemBarsEffect(scrimOpacity)
        // Animate the native modal scrim with the content, rather than dimming in one frame.
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect { window?.setDimAmount(scrimOpacity.coerceIn(0f, 0.32f)) }
        transition.AnimatedVisibility(
            visible = { it },
            enter = fadeIn(effectsSpec) + scaleIn(spatialSpec, initialScale = 0.94f),
            exit = fadeOut(effectsSpec) + scaleOut(spatialSpec, targetScale = 0.94f)
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth().semantics { paneTitle = title },
                shape = AlertDialogDefaults.shape,
                color = AlertDialogDefaults.containerColor,
                tonalElevation = AlertDialogDefaults.TonalElevation
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        icon,
                        contentDescription = null,
                        tint = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.height(16.dp))
                    Text(
                        title,
                        style = MaterialTheme.typography.headlineSmall,
                        color = AlertDialogDefaults.titleContentColor,
                        modifier = Modifier.semantics { heading() }
                    )
                    Spacer(Modifier.height(16.dp))
                    Text(
                        explanation,
                        style = MaterialTheme.typography.bodyMedium,
                        color = AlertDialogDefaults.textContentColor,
                        modifier = Modifier.fillMaxWidth().weight(1f, fill = false)
                            .verticalScroll(rememberScrollState())
                    )
                    Spacer(Modifier.height(24.dp))
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        TextButton(
                            onClick = { close(false) },
                            enabled = closingResult == null,
                            modifier = Modifier.heightIn(min = 48.dp),
                            shapes = ButtonDefaults.shapes(),
                            contentPadding = ButtonDefaults.TextButtonContentPadding
                        ) { Text("取消") }
                        Button(
                            onClick = { close(true) },
                            enabled = canConfirm && closingResult == null,
                            colors = if (destructive) ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError
                            ) else ButtonDefaults.buttonColors(),
                            modifier = Modifier.heightIn(min = 48.dp),
                            shapes = ButtonDefaults.shapes(),
                            contentPadding = ButtonDefaults.ContentPadding
                        ) { Text(confirmLabel) }
                    }
                }
            }
        }
    }
}
