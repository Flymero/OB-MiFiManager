package com.flymero.mifimanager.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.flymero.mifimanager.data.model.ThemeMode
import com.flymero.mifimanager.data.model.ThemeSettings

@Composable
internal fun ThemeModePreviews(draft: ThemeSettings, dark: Boolean, onSelect: (ThemeMode) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val opposite = mifiColorScheme(draft, !dark)
    val lightScheme = if (dark) opposite else colors
    val darkScheme = if (dark) colors else opposite
    Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        ThemeMode.entries.forEach { mode ->
            val selected = mode == draft.mode
            val outline by animateColorAsState(
                if (selected) colors.primary else colors.outlineVariant.copy(alpha = 0.45f),
                animationSpec = mifiFastEffectsSpec(), label = "mode-outline"
            )
            Column(
                Modifier.weight(1f).clip(MaterialTheme.shapes.large)
                    .selectable(selected, role = Role.RadioButton, onClick = { onSelect(mode) }),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(Modifier.fillMaxWidth().border(if (selected) 2.dp else 1.dp, outline, RoundedCornerShape(20.dp))) {
                    Canvas(Modifier.padding(4.dp).fillMaxWidth().height(72.dp).clip(RoundedCornerShape(16.dp))) {
                        when (mode) {
                            ThemeMode.LIGHT -> drawDashboard(lightScheme)
                            ThemeMode.DARK -> drawDashboard(darkScheme)
                            ThemeMode.SYSTEM -> {
                                clipRect(right = center.x) { drawDashboard(lightScheme) }
                                clipRect(left = center.x) { drawDashboard(darkScheme) }
                            }
                        }
                    }
                    if (selected) {
                        Icon(Icons.Rounded.Check, null, tint = colors.onPrimary,
                            modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).size(20.dp)
                                .background(colors.primary, CircleShape).padding(3.dp))
                    }
                }
                val label = when (mode) {
                    ThemeMode.SYSTEM -> "跟随系统"
                    ThemeMode.LIGHT -> "浅色"
                    ThemeMode.DARK -> "深色"
                }
                Text(label, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (selected) colors.primary else colors.onSurfaceVariant)
            }
        }
    }
}

/** A miniature of the dashboard's header, traffic graph and two counters. */
private fun DrawScope.drawDashboard(scheme: ColorScheme) {
    val w = size.width
    val h = size.height
    drawRect(scheme.surfaceContainerHigh)
    drawRoundRect(scheme.onSurface, Offset(w * .10f, h * .16f), Size(w * .32f, h * .07f), CornerRadius(h * .04f))
    drawRoundRect(scheme.primaryContainer, Offset(w * .09f, h * .34f), Size(w * .82f, h * .36f), CornerRadius(h * .12f))
    val graph = Path().apply {
        moveTo(w * .17f, h * .58f)
        cubicTo(w * .32f, h * .57f, w * .33f, h * .39f, w * .48f, h * .51f)
        cubicTo(w * .63f, h * .63f, w * .66f, h * .49f, w * .83f, h * .44f)
    }
    drawPath(graph, scheme.onPrimaryContainer, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
    drawRoundRect(scheme.primary, Offset(w * .10f, h * .80f), Size(w * .45f, h * .07f), CornerRadius(h * .04f))
    drawRoundRect(scheme.tertiary, Offset(w * .60f, h * .80f), Size(w * .30f, h * .07f), CornerRadius(h * .04f))
}
