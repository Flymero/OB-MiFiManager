package com.flymero.mifimanager.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import com.flymero.mifimanager.ui.theme.mifiFastSpatialSpec

@Composable
fun Modifier.cardPressFeedback(
    shape: Shape,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null
): Modifier {
    if (!enabled) return this

    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.985f else 1f,
        animationSpec = mifiFastSpatialSpec(),
        label = "card-press-scale"
    )
    val feedbackModifier = graphicsLayer {
        scaleX = scale
        scaleY = scale
    }.clip(shape)

    return if (onClick != null) {
        feedbackModifier.clickable(
            interactionSource = interactionSource,
            indication = ripple(),
            onClick = onClick
        )
    } else {
        // Display-only cards get touch feedback without a fake accessibility click action.
        // Child controls consume their own presses; scrolling cancels this gesture.
        feedbackModifier
            .indication(interactionSource, ripple())
            .pointerInput(interactionSource) {
                detectTapGestures(
                    onPress = { position ->
                        val press = PressInteraction.Press(position)
                        interactionSource.tryEmit(press)
                        var released = false
                        try {
                            released = tryAwaitRelease()
                        } finally {
                            interactionSource.tryEmit(
                                if (released) PressInteraction.Release(press)
                                else PressInteraction.Cancel(press)
                            )
                        }
                    }
                )
            }
    }
}
