package com.flymero.mifimanager.ui.theme

import android.content.res.Configuration
import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Wallpaper
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.flymero.mifimanager.data.model.ThemeColorSource
import com.flymero.mifimanager.data.model.ThemeMode
import com.flymero.mifimanager.data.model.ThemePaletteStyle
import com.flymero.mifimanager.data.model.ThemeSettings
import kotlin.math.roundToInt

/** A local preview: closing or cancelling the sheet never persists an unfinished theme. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ThemePickerSheet(
    settings: ThemeSettings,
    onDismiss: () -> Unit,
    onApply: (ThemeSettings) -> Unit
) {
    var mode by rememberSaveable { mutableStateOf(settings.mode) }
    var source by rememberSaveable { mutableStateOf(settings.colorSource) }
    var presetId by rememberSaveable { mutableStateOf(settings.presetId) }
    var customArgb by rememberSaveable { mutableIntStateOf(settings.customColorArgb) }
    var style by rememberSaveable { mutableStateOf(settings.paletteStyle) }
    var hexInput by rememberSaveable { mutableStateOf(themeColorHex(settings.customColorArgb)) }
    val initialHsv = remember {
        FloatArray(3).also { android.graphics.Color.colorToHSV(settings.customColorArgb, it) }
    }
    var hue by rememberSaveable { mutableFloatStateOf(initialHsv[0]) }
    var saturation by rememberSaveable { mutableFloatStateOf(initialHsv[1]) }
    var brightness by rememberSaveable { mutableFloatStateOf(initialHsv[2]) }
    val draft = ThemeSettings(mode, source, presetId, customArgb, style)
    val systemDark = isSystemInDarkTheme()
    val previewDark = when (mode) {
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val dynamicAvailable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val validCustomColor = source != ThemeColorSource.CUSTOM || parseThemeHex(hexInput) != null
    val configuration = LocalConfiguration.current
    val sheetMaxHeight = configuration.screenHeightDp.dp * 0.92f
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val updateColor: (Float, Float, Float) -> Unit = { h, s, v ->
        hue = h
        saturation = s
        brightness = v
        customArgb = Color.hsv(h, s, v).toArgb()
        hexInput = themeColorHex(customArgb)
    }
    val resetDraft = {
        val defaults = ThemeSettings()
        mode = defaults.mode
        source = defaults.colorSource
        presetId = defaults.presetId
        style = defaults.paletteStyle
        val hsv = FloatArray(3).also { android.graphics.Color.colorToHSV(defaults.customColorArgb, it) }
        updateColor(hsv[0], hsv[1], hsv[2])
    }

    MiFiManagerTheme(settings = draft, darkTheme = previewDark) {
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = sheetState,
            sheetMaxWidth = 640.dp,
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            BoxWithConstraints(Modifier.fillMaxWidth().heightIn(max = sheetMaxHeight).imePadding()) {
                // Use the height left by the sheet/IME so fixed controls cannot consume the viewport.
                val scrollControls = maxHeight < 360.dp ||
                    (WindowInsets.isImeVisible && configuration.orientation == Configuration.ORIENTATION_LANDSCAPE)
                Column(Modifier.fillMaxWidth()) {
                    if (!scrollControls) ThemePickerHeader(onReset = resetDraft, modifier = Modifier.padding(horizontal = 24.dp))
                    LazyColumn(
                        modifier = Modifier.weight(1f, fill = false),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(24.dp),
                        verticalArrangement = Arrangement.spacedBy(24.dp)
                    ) {
                        if (scrollControls) item(key = "header") { ThemePickerHeader(onReset = resetDraft) }
                        item(key = "appearance") {
                            ThemeSection("外观") {
                                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                                    ThemeMode.entries.forEachIndexed { index, choice ->
                                        SegmentedButton(
                                            selected = mode == choice,
                                            onClick = { mode = choice },
                                            shape = SegmentedButtonDefaults.itemShape(index, ThemeMode.entries.size)
                                        ) { Text(choice.label) }
                                    }
                                }
                            }
                        }
                        item(key = "preview") { ThemePreview(previewDark) }
                        item(key = "colors") {
                            ThemeSection("主题颜色") {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    ThemeColorSource.entries.forEach { choice ->
                                        FilterChip(
                                            selected = source == choice,
                                            enabled = choice != ThemeColorSource.DYNAMIC || dynamicAvailable,
                                            onClick = { source = choice },
                                            label = { Text(choice.label) },
                                            leadingIcon = {
                                                Icon(when (choice) {
                                                    ThemeColorSource.PRESET -> Icons.Default.Palette
                                                    ThemeColorSource.DYNAMIC -> Icons.Default.Wallpaper
                                                    ThemeColorSource.CUSTOM -> Icons.Default.Tune
                                                }, contentDescription = null, modifier = Modifier.size(18.dp))
                                            }
                                        )
                                    }
                                }
                                if (source == ThemeColorSource.DYNAMIC) {
                                    Text(
                                        if (dynamicAvailable) "使用系统壁纸配色，随壁纸变化自动更新。"
                                        else "壁纸取色需要 Android 12 或更高版本，当前使用预设配色。",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                } else if (!dynamicAvailable) {
                                    Text("此设备不支持壁纸取色，可使用预设或自定义颜色。",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                when (source) {
                                    ThemeColorSource.PRESET -> PresetColorGrid(presetId) { presetId = it }
                                    ThemeColorSource.CUSTOM -> {
                                        Row(verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                            Box(Modifier.size(56.dp).clip(CircleShape).background(Color(customArgb)))
                                            OutlinedTextField(
                                                value = hexInput,
                                                onValueChange = { value ->
                                                    hexInput = value.take(9)
                                                    parseThemeHex(hexInput)?.let { parsed ->
                                                        customArgb = parsed
                                                        val hsv = FloatArray(3).also { android.graphics.Color.colorToHSV(parsed, it) }
                                                        hue = hsv[0]
                                                        saturation = hsv[1]
                                                        brightness = hsv[2]
                                                    }
                                                },
                                                label = { Text("颜色值") },
                                                placeholder = { Text("#2F5DA8") },
                                                supportingText = { Text(if (validCustomColor) "输入 6 位 HEX 色值，或拖动下方滑块"
                                                    else "请输入有效的 6 位色值，例如 #2F5DA8") },
                                                isError = !validCustomColor,
                                                singleLine = true,
                                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii,
                                                    autoCorrectEnabled = false, imeAction = ImeAction.Done),
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                        ColorAdjustment("色相", "${hue.roundToInt()}°", hue, 0f..360f,
                                            listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red)) {
                                            updateColor(it, saturation, brightness)
                                        }
                                        ColorAdjustment("饱和度", "${(saturation * 100).roundToInt()}%", saturation, 0f..1f,
                                            listOf(Color.hsv(hue, 0f, brightness), Color.hsv(hue, 1f, brightness))) {
                                            updateColor(hue, it, brightness)
                                        }
                                        ColorAdjustment("明度", "${(brightness * 100).roundToInt()}%", brightness, 0f..1f,
                                            listOf(Color.Black, Color.hsv(hue, saturation, 1f))) {
                                            updateColor(hue, saturation, it)
                                        }
                                    }
                                    ThemeColorSource.DYNAMIC -> Unit
                                }
                            }
                        }
                        if (source != ThemeColorSource.DYNAMIC) {
                            item(key = "palette-style") {
                                ThemeSection("色彩风格") {
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        ThemePaletteStyle.entries.forEach { choice ->
                                            FilterChip(
                                                selected = style == choice,
                                                onClick = { style = choice },
                                                label = { Text(choice.label) },
                                                leadingIcon = if (style == choice) ({
                                                    Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                                                }) else null
                                            )
                                        }
                                    }
                                    Text(style.description, style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                        if (scrollControls) item(key = "actions") {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            ThemePickerActions(onDismiss = onDismiss, onApply = { onApply(draft) }, canApply = validCustomColor)
                        }
                    }
                    if (!scrollControls) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        ThemePickerActions(onDismiss = onDismiss, onApply = { onApply(draft) }, canApply = validCustomColor,
                            modifier = Modifier.padding(horizontal = 24.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun ThemePickerHeader(onReset: () -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("主题与外观", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text("预览后应用到所有页面", style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        TextButton(onClick = onReset) { Text("重置") }
    }
}

@Composable
private fun ThemePickerActions(onDismiss: () -> Unit, onApply: () -> Unit, canApply: Boolean,
                               modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text("取消") }
        Button(onClick = onApply, enabled = canApply, shapes = ButtonDefaults.shapes(), modifier = Modifier.weight(2f)) {
            Text("应用主题")
        }
    }
}

@Composable
private fun ThemeSection(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        content()
    }
}

@Composable
private fun ThemePreview(dark: Boolean) {
    val colors = MaterialTheme.colorScheme
    Card(
        colors = CardDefaults.cardColors(containerColor = colors.surfaceContainerLow),
        border = BorderStroke(1.dp, colors.outlineVariant),
        shape = RoundedCornerShape(28.dp)
    ) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(shape = RoundedCornerShape(16.dp), color = colors.primaryContainer) {
                    Icon(Icons.Default.Router, null, Modifier.padding(12.dp).size(24.dp), tint = colors.onPrimaryContainer)
                }
                Column(Modifier.weight(1f)) {
                    Text("我的 MiFi", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("随身网络 · 已连接", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
                Text(if (dark) "深色预览" else "浅色预览", style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant)
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween) {
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("28.6", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold, color = colors.primary)
                    Text("Mbps", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 5.dp))
                }
                Surface(color = colors.primary, shape = CircleShape) {
                    Text("管理网络", style = MaterialTheme.typography.labelLarge,
                        color = colors.onPrimary, modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(colors.primary, colors.secondary, colors.tertiary).forEach { color ->
                    Box(Modifier.weight(1f).height(8.dp).clip(CircleShape).background(color))
                }
            }
        }
    }
}

@Composable
private fun PresetColorGrid(selectedId: String, onSelect: (String) -> Unit) {
    BoxWithConstraints {
        val columns = if (maxWidth >= 480.dp) 6 else 4
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemePresets.chunked(columns).forEach { presets ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    presets.forEach { preset ->
                        val selected = themePreset(selectedId).id == preset.id
                        Column(
                            Modifier.weight(1f).clip(RoundedCornerShape(20.dp))
                                .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                                .selectable(selected, role = Role.RadioButton, onClick = { onSelect(preset.id) })
                                .padding(vertical = 12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            val swatch = Color(preset.colorArgb)
                            Box(Modifier.size(40.dp).clip(CircleShape).background(swatch), contentAlignment = Alignment.Center) {
                                if (selected) Icon(Icons.Default.Check, null,
                                    tint = if (swatch.luminance() > 0.179f) Color.Black else Color.White,
                                    modifier = Modifier.size(22.dp))
                            }
                            Text(preset.name, style = MaterialTheme.typography.labelMedium,
                                color = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    repeat(columns - presets.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun ColorAdjustment(
    title: String,
    valueLabel: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    gradient: List<Color>,
    onChange: (Float) -> Unit
) {
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(valueLabel, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Box(contentAlignment = Alignment.Center) {
            Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp).height(16.dp).clip(CircleShape)
                .background(Brush.horizontalGradient(gradient)))
            Slider(value = value, onValueChange = onChange, valueRange = range,
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = title },
                colors = SliderDefaults.colors(activeTrackColor = Color.Transparent, inactiveTrackColor = Color.Transparent))
        }
    }
}

private val ThemeMode.label: String get() = when (this) {
    ThemeMode.SYSTEM -> "跟随系统"
    ThemeMode.LIGHT -> "浅色"
    ThemeMode.DARK -> "深色"
}

private val ThemeColorSource.label: String get() = when (this) {
    ThemeColorSource.PRESET -> "预设"
    ThemeColorSource.DYNAMIC -> "壁纸取色"
    ThemeColorSource.CUSTOM -> "自定义"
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

private val ThemePaletteStyle.description: String get() = when (this) {
    ThemePaletteStyle.TONAL_SPOT -> "温和的主色与柔和背景，适合日常使用。"
    ThemePaletteStyle.NEUTRAL -> "减少色彩浓度，让信息更安静、清晰。"
    ThemePaletteStyle.VIBRANT -> "突出主色，让按钮和重点信息更鲜明。"
    ThemePaletteStyle.EXPRESSIVE -> "加入更多色相变化，呈现活泼的搭配。"
    ThemePaletteStyle.RAINBOW -> "彩色重点搭配中性背景。"
    ThemePaletteStyle.FRUIT_SALAD -> "相邻色相交织，带来清新的层次。"
    ThemePaletteStyle.MONOCHROME -> "使用黑白灰层次，弱化色彩。"
    ThemePaletteStyle.FIDELITY -> "尽量保留所选颜色的个性，搭配对比色。"
    ThemePaletteStyle.CONTENT -> "围绕所选颜色展开，搭配相近色。"
}
