package com.flymero.mifimanager.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Wallpaper
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.flymero.mifimanager.data.model.ThemeColorSource
import com.flymero.mifimanager.data.model.ThemePaletteStyle

@Composable
internal fun ColorSourceSelector(source: ThemeColorSource, dynamicAvailable: Boolean, onSelect: (ThemeColorSource) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val choices = ThemeColorSource.entries.filter { dynamicAvailable || it != ThemeColorSource.DYNAMIC }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val showIcons = maxWidth / choices.size >= 48.dp + 56.dp * LocalDensity.current.fontScale
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            choices.forEachIndexed { index, choice ->
                val selected = choice == source
                val shape = RoundedCornerShape(
                    topStart = if (index == 0) 24.dp else 5.dp,
                    bottomStart = if (index == 0) 24.dp else 5.dp,
                    topEnd = if (index == choices.lastIndex) 24.dp else 5.dp,
                    bottomEnd = if (index == choices.lastIndex) 24.dp else 5.dp
                )
                val background by animateColorAsState(
                    if (selected) colors.primary else colors.surfaceContainerHigh,
                    animationSpec = mifiFastEffectsSpec(), label = "source-container"
                )
                val foreground = if (selected) colors.onPrimary else colors.onSurfaceVariant
                val (icon, label) = when (choice) {
                    ThemeColorSource.PRESET -> Icons.Rounded.Palette to "预设"
                    ThemeColorSource.DYNAMIC -> Icons.Rounded.Wallpaper to "壁纸取色"
                    ThemeColorSource.CUSTOM -> Icons.Rounded.Tune to "自定义"
                }
                Row(
                    Modifier.weight(1f).fillMaxHeight().clip(shape).background(background)
                        .selectable(selected, role = Role.RadioButton, onClick = { onSelect(choice) })
                        .heightIn(min = 48.dp).padding(horizontal = 6.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (showIcons) Icon(icon, null, Modifier.size(18.dp), tint = foreground)
                    Text(label, color = foreground, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
                }
            }
        }
    }
}

@Composable
internal fun PresetColorGrid(selectedId: String, onSelect: (String) -> Unit) {
    val active = themePreset(selectedId)
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val minWidth = maxOf(48.dp, 32.dp * LocalDensity.current.fontScale)
        val columns = if (maxWidth >= minWidth * ThemePresets.size) ThemePresets.size else 4
        val cellWidth = maxWidth / columns
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ThemePresets.chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                    row.forEach { preset ->
                        val selected = active == preset
                        val swatch = Color(preset.colorArgb)
                        val scale by animateFloatAsState(if (selected) 1f else 0.90f,
                            animationSpec = mifiDefaultSpatialSpec(), label = "preset-size")
                        Column(
                            Modifier.width(cellWidth).clip(MaterialTheme.shapes.large)
                                .selectable(selected, role = Role.RadioButton, onClick = { onSelect(preset.id) })
                                .padding(vertical = 3.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Box(Modifier.size(46.dp).scale(scale)
                                .border(2.dp, if (selected) colors.primary else Color.Transparent, CircleShape)
                                .padding(5.dp).background(swatch, CircleShape), contentAlignment = Alignment.Center) {
                                if (selected) Icon(Icons.Rounded.Check, null, Modifier.size(22.dp),
                                    tint = if (prefersDarkSystemBarIcons(swatch)) Color.Black else Color.White)
                            }
                            Text(preset.name, style = MaterialTheme.typography.labelMedium,
                                color = if (selected) colors.primary else colors.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun PaletteStyleGrid(seed: Int, dark: Boolean, style: ThemePaletteStyle, onSelect: (ThemePaletteStyle) -> Unit) {
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val labelWidth = 30.dp * LocalDensity.current.fontScale
        val cellMinWidth = 64.dp + labelWidth
        val columns = when {
            maxWidth >= cellMinWidth * 3 + 16.dp -> 3
            maxWidth >= cellMinWidth * 2 + 8.dp -> 2
            else -> 1
        }
        val compact = (maxWidth - 8.dp * (columns - 1)) / columns < 78.dp + labelWidth
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemePaletteStyle.entries.chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { choice ->
                        val selected = style == choice
                        val swatch = remember(seed, dark, choice) { styleSwatch(seed, dark, choice) }
                        val shape = MaterialTheme.shapes.large
                        val background by animateColorAsState(
                            if (selected) colors.primaryContainer else colors.surfaceContainer,
                            animationSpec = mifiFastEffectsSpec(), label = "style-container"
                        )
                        Row(
                            Modifier.weight(1f).clip(shape).background(background)
                                .selectable(selected, role = Role.RadioButton, onClick = { onSelect(choice) })
                                .heightIn(min = 48.dp).padding(horizontal = if (compact) 8.dp else 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 7.dp)
                        ) {
                            Canvas(Modifier.size(if (compact) 24.dp else 28.dp).clip(CircleShape)) {
                                drawRect(swatch.primary)
                                drawArc(swatch.secondaryContainer, 90f, 90f, useCenter = true)
                                drawArc(swatch.tertiary, 0f, 90f, useCenter = true)
                            }
                            Text(choice.label, modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (selected) colors.onPrimaryContainer else colors.onSurface)
                            Box(Modifier.size(16.dp)) {
                                if (selected) Icon(Icons.Rounded.Check, null, tint = colors.onPrimaryContainer)
                            }
                        }
                    }
                    repeat(columns - row.size) { Box(Modifier.weight(1f)) }
                }
            }
        }
    }
}

private val ThemePaletteStyle.label: String get() = when (this) {
    ThemePaletteStyle.TONAL_SPOT -> "柔和"
    ThemePaletteStyle.NEUTRAL -> "中性"
    ThemePaletteStyle.VIBRANT -> "鲜明"
    ThemePaletteStyle.EXPRESSIVE -> "灵动"
    ThemePaletteStyle.RAINBOW -> "彩虹"
    ThemePaletteStyle.FRUIT_SALAD -> "果彩"
    ThemePaletteStyle.MONOCHROME -> "单色"
    ThemePaletteStyle.FIDELITY -> "忠实"
    ThemePaletteStyle.CONTENT -> "原色"
}
