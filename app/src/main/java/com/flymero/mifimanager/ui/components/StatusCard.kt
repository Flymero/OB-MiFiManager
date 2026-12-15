package com.flymero.mifimanager.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.DevicesOther
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.FilledTonalIconButton
import com.flymero.mifimanager.ui.theme.LocalThemeControl
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.flymero.mifimanager.ui.theme.Success
import com.flymero.mifimanager.ui.theme.mifiFastSpatialSpec

@Composable
fun ThemeModeButton() {
    val theme = LocalThemeControl.current
    FilledTonalIconButton(onClick = theme.toggleDarkMode, shapes = IconButtonDefaults.shapes()) {
        Icon(
            if (theme.isDark) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
            if (theme.isDark) "切换至浅色" else "切换至深色"
        )
    }
}

@Composable
fun SectionCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    pressFeedbackEnabled: Boolean = false,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainer,
    content: @Composable ColumnScope.() -> Unit
) {
    Card(
        modifier = if (pressFeedbackEnabled) {
            modifier.cardPressFeedback(shape = MaterialTheme.shapes.extraLarge, onClick = onClick)
        } else {
            modifier.pressable(onClick)
        },
        colors = CardDefaults.cardColors(containerColor = containerColor),
        shape = MaterialTheme.shapes.extraLarge,
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content
        )
    }
}

@Composable
fun CardTitle(title: String, trailing: @Composable (() -> Unit)? = null) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold
        )
        trailing?.invoke()
    }
}

@Composable
fun KeyValueRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    showChevron: Boolean = false,
    chevronRotation: Float = 0f,
    valueColor: Color = MaterialTheme.colorScheme.onSurface,
    onClick: (() -> Unit)? = null,
    onCopy: (() -> Unit)? = null,
    valueMaxLines: Int = 1
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(0.36f)
        )
        Column(
            modifier = Modifier.weight(0.64f),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = valueColor,
                maxLines = valueMaxLines,
                overflow = TextOverflow.Ellipsis
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                onCopy?.let {
                    IconButton(
                        shapes = IconButtonDefaults.shapes(),
                        onClick = it,
                        modifier = Modifier.size(28.dp),
                        colors = IconButtonDefaults.iconButtonColors(
                            containerColor = Color.Transparent,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Default.ContentCopy,
                            contentDescription = "复制",
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
                if (showChevron) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .width(20.dp)
                            .graphicsLayer { rotationZ = chevronRotation }
                    )
                }
            }
        }
    }
}

@Composable
fun SettingsActionRow(
    label: String,
    modifier: Modifier = Modifier,
    value: String? = null,
    valueColor: Color = MaterialTheme.colorScheme.onSurface,
    showChevron: Boolean = true,
    onClick: () -> Unit
) {
    KeyValueRow(
        label = label,
        value = value.orEmpty(),
        modifier = modifier,
        showChevron = showChevron,
        valueColor = valueColor,
        onClick = onClick
    )
}

@Composable
internal fun SettingsSummaryRow(
    label: String, value: String, enabled: Boolean, icon: ImageVector? = null, onClick: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (icon != null) Icon(icon, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
        Text(label, style = MaterialTheme.typography.bodyLarge)
        Text(value, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.End)
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun InfoRow(label: String, value: String, modifier: Modifier = Modifier) {
    KeyValueRow(label = label, value = value, modifier = modifier)
}

@Composable
fun MetricItem(
    title: String,
    value: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    valueColor: Color = MaterialTheme.colorScheme.onSurface
) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceVariant
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                icon?.let {
                    Icon(
                        imageVector = it,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = valueColor,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            subtitle?.takeIf { it.isNotBlank() }?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
fun StatusChip(text: String, color: Color, containerColor: Color) {
    Surface(shape = CircleShape, color = containerColor) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .background(color = color, shape = CircleShape)
            )
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium,
                color = color,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

@Composable
fun StatusCard(
    title: String,
    value: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    subtitle: String = ""
) {
    MetricItem(
        title = title,
        value = value,
        subtitle = subtitle.ifBlank { null },
        icon = icon,
        modifier = modifier
    )
}

data class DeviceMenuItem(
    val label: String,
    val onClick: () -> Unit,
    val enabled: Boolean = true,
    val loading: Boolean = false,
    val dismissOnClick: Boolean = true
)

@Composable
fun DeviceListItem(
    name: String,
    mac: String,
    ip: String,
    online: Boolean,
    isCurrentDevice: Boolean,
    isBlocked: Boolean,
    first: Boolean,
    last: Boolean,
    menuItems: List<DeviceMenuItem> = emptyList(),
    onClick: (() -> Unit)? = null
) {
    val colors = MaterialTheme.colorScheme
    val radius = 24.dp
    val shape = RoundedCornerShape(
        topStart = if (first) radius else 0.dp, topEnd = if (first) radius else 0.dp,
        bottomStart = if (last) radius else 0.dp, bottomEnd = if (last) radius else 0.dp
    )
    val title = deviceDisplayName(name, mac)
    val icon = when {
        isBlocked -> Icons.Rounded.Block
        isCurrentDevice -> Icons.Rounded.Smartphone
        title.startsWith("LAPTOP", true) || title.startsWith("DESKTOP", true) -> Icons.Rounded.Computer
        else -> Icons.Rounded.DevicesOther
    }
    Surface(shape = shape, color = colors.surfaceContainer) {
        Column {
            if (!first) HorizontalDivider(Modifier.padding(start = 70.dp, end = 14.dp), color = colors.outlineVariant)
            Row(
                Modifier.fillMaxWidth().then(if (onClick == null) Modifier else Modifier.clickable(onClick = onClick))
                    .padding(start = 14.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(shape = CircleShape, color = when {
                    isBlocked -> colors.errorContainer
                    online -> colors.secondaryContainer
                    else -> colors.surfaceContainerHighest
                }) { Icon(icon, if (isBlocked) "已屏蔽" else null, Modifier.padding(11.dp).size(22.dp)) }
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val address = ip.takeIf { online && it.isNotBlank() && it != "NA" && it != "0.0.0.0" } ?: mac
                    Text(address.ifBlank { "--" }, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                }
                if (isCurrentDevice) Text("本机", color = Success, style = MaterialTheme.typography.labelLarge)
                if (online) Icon(Icons.Rounded.Wifi, "在线", Modifier.size(18.dp), tint = Success)
                if (menuItems.isNotEmpty()) DeviceActions(menuItems)
            }
        }
    }
}

internal fun deviceDisplayName(name: String, mac: String): String = name.trim().takeUnless {
    it.isBlank() || it.replace('-', ':').equals(mac.trim().replace('-', ':'), ignoreCase = true)
} ?: "未命名设备"

@Composable
private fun DeviceActions(menuItems: List<DeviceMenuItem>) {
    var expanded by remember { mutableStateOf(false) }
    val busy = menuItems.any { it.loading }
    LaunchedEffect(busy) { if (!busy) expanded = false }
    Box {
        IconButton(shapes = IconButtonDefaults.shapes(), onClick = { expanded = true }, enabled = !busy) {
            MiFiActionContent(loading = busy) { Icon(Icons.Default.MoreVert, contentDescription = "更多") }
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            menuItems.forEach { item ->
                DropdownMenuItem(
                    text = { MiFiActionContent(loading = item.loading) { Text(item.label) } },
                    enabled = item.enabled && !item.loading,
                    onClick = {
                        if (item.dismissOnClick) expanded = false
                        item.onClick()
                    }
                )
            }
        }
    }
}

@Composable
fun SectionDivider() {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
}

@Composable
private fun Modifier.pressable(onClick: (() -> Unit)?): Modifier {
    if (onClick == null) return this
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.985f else 1f,
        animationSpec = mifiFastSpatialSpec(),
        label = "pressable-scale"
    )
    return this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .clickable(
            interactionSource = interactionSource,
            indication = null,
            onClick = onClick
        )
}
