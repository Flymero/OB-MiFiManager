package com.flymero.mifimanager.ui.theme

import android.os.Build
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.flymero.mifimanager.data.model.ThemeColorSource
import com.flymero.mifimanager.data.model.ThemeSettings
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** A local preview: closing or cancelling the sheet never persists an unfinished theme. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThemePickerSheet(
    settings: ThemeSettings,
    onDismiss: () -> Unit,
    onApply: (ThemeSettings) -> Unit
) {
    val dynamicAvailable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    var mode by rememberSaveable { mutableStateOf(settings.mode) }
    var source by rememberSaveable {
        mutableStateOf(if (settings.colorSource == ThemeColorSource.DYNAMIC && !dynamicAvailable)
            ThemeColorSource.PRESET else settings.colorSource)
    }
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
    val previewDark = resolveDarkTheme(mode, systemDark)
    val validCustomColor = source != ThemeColorSource.CUSTOM || parseThemeHex(hexInput) != null
    val sheetState = rememberBottomSheetState(initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded))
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
        val scope = rememberCoroutineScope()
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = sheetState,
            sheetMaxWidth = 640.dp,
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            SheetSystemBarsEffect(containerColor = MaterialTheme.colorScheme.surface)
            val focus = LocalFocusManager.current
            val scroll = rememberScrollState()
            fun close(apply: Boolean) {
                focus.clearFocus()
                scope.launch {
                    sheetState.hide()
                    if (!sheetState.isVisible) {
                        if (apply) onApply(draft) else onDismiss()
                    }
                }
            }
            val header: @Composable () -> Unit = {
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("主题与外观", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold)
                    TextButton(onClick = {
                        focus.clearFocus()
                        resetDraft()
                        scope.launch { scroll.animateScrollTo(0) }
                    }, shapes = ButtonDefaults.shapes()) {
                        Icon(Icons.Rounded.RestartAlt, null, Modifier.size(18.dp))
                        Text(" 重置")
                    }
                }
            }
            val actions: @Composable () -> Unit = {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { close(false) }, modifier = Modifier.weight(1f), shapes = ButtonDefaults.shapes()) {
                        Text("取消")
                    }
                    Button(onClick = { close(true) }, enabled = validCustomColor, shapes = ButtonDefaults.shapes(),
                        modifier = Modifier.weight(2f).heightIn(min = 48.dp)) { Text("应用主题") }
                }
            }
            BoxWithConstraints(Modifier.fillMaxWidth().imePadding().heightIn(max = 812.dp)) {
                val scrollControls = maxHeight < 360.dp
                Column(Modifier.fillMaxWidth()) {
                    if (!scrollControls) header()
                    Column(Modifier.weight(1f, fill = false).verticalScroll(scroll)) {
                        if (scrollControls) header()
                        Column(
                            Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            ThemeModePreviews(draft, previewDark) { mode = it }
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text("主题色", style = MaterialTheme.typography.titleMedium)
                                ColorSourceSelector(source, dynamicAvailable) {
                                    focus.clearFocus()
                                    source = it
                                }
                                val fade = mifiFastEffectsSpec<Float>()
                                val resize = mifiDefaultSpatialSpec<IntSize>()
                                AnimatedContent(
                                    targetState = source,
                                    transitionSpec = {
                                        (fadeIn(fade) togetherWith fadeOut(fade)).using(SizeTransform { _, _ -> resize })
                                    },
                                    label = "theme-source"
                                ) { choice ->
                                    val active = choice == source
                                    Column(
                                        Modifier.fillMaxWidth().then(if (active) Modifier else Modifier.clearAndSetSemantics { }),
                                        verticalArrangement = Arrangement.spacedBy(if (choice == ThemeColorSource.CUSTOM) 12.dp else 20.dp)
                                    ) {
                                        when (choice) {
                                            ThemeColorSource.PRESET -> PresetColorGrid(presetId) { if (active) presetId = it }
                                            ThemeColorSource.DYNAMIC -> WallpaperSwatches()
                                            ThemeColorSource.CUSTOM -> CustomColorEditor(
                                                hexInput, customArgb, hue, saturation, brightness, active,
                                                onHexInput = { value ->
                                                    hexInput = value.take(9)
                                                    parseThemeHex(hexInput)?.let { parsed ->
                                                        customArgb = parsed
                                                        val hsv = FloatArray(3).also { android.graphics.Color.colorToHSV(parsed, it) }
                                                        hue = hsv[0]
                                                        saturation = hsv[1]
                                                        brightness = hsv[2]
                                                    }
                                                }, onChange = updateColor
                                            )
                                        }
                                        if (choice != ThemeColorSource.DYNAMIC) {
                                            val seed = if (choice == ThemeColorSource.CUSTOM) customArgb else themePreset(presetId).colorArgb
                                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                                Text("色彩风格", style = MaterialTheme.typography.titleMedium)
                                                PaletteStyleGrid(seed, previewDark, style) { if (active) style = it }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        if (scrollControls) actions()
                    }
                    if (!scrollControls) actions()
                }
            }
        }
    }
}

@Composable
private fun WallpaperSwatches() {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("系统壁纸配色", style = MaterialTheme.typography.titleMedium)
        Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large)) {
            listOf(colors.primary, colors.primaryContainer, colors.secondary, colors.secondaryContainer,
                colors.tertiary, colors.tertiaryContainer).forEach { color ->
                Spacer(Modifier.weight(1f).height(64.dp).background(color))
            }
        }
    }
}

@Composable
private fun CustomColorEditor(
    hex: String, argb: Int, hue: Float, saturation: Float, brightness: Float, enabled: Boolean,
    onHexInput: (String) -> Unit, onChange: (Float, Float, Float) -> Unit
) {
    val focus = LocalFocusManager.current
    val invalid = parseThemeHex(hex) == null
    Column(Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = hex, onValueChange = onHexInput, enabled = enabled,
            modifier = Modifier.fillMaxWidth(), singleLine = true, shape = MaterialTheme.shapes.large,
            label = { Text("颜色值 (HEX)") }, placeholder = { Text("#2F5DA8") },
            leadingIcon = { Box(Modifier.size(30.dp).background(Color(argb), CircleShape)) },
            isError = invalid,
            supportingText = if (invalid) ({ Text("请输入 6 位十六进制色值，例如 #2F5DA8") }) else null,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii,
                autoCorrectEnabled = false, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { focus.clearFocus() })
        )
        Spacer(Modifier.height(6.dp))
        ColorAdjustment("色相", "${hue.roundToInt()}°", hue, 0f..360f,
            listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red)) {
            if (enabled) onChange(it, saturation, brightness)
        }
        ColorAdjustment("饱和度", "${(saturation * 100).roundToInt()}%", saturation, 0f..1f,
            listOf(Color.hsv(hue, 0f, brightness), Color.hsv(hue, 1f, brightness))) {
            if (enabled) onChange(hue, it, brightness)
        }
        ColorAdjustment("明度", "${(brightness * 100).roundToInt()}%", brightness, 0f..1f,
            listOf(Color.Black, Color.hsv(hue, saturation, 1f))) {
            if (enabled) onChange(hue, saturation, it)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ColorAdjustment(
    title: String,
    valueLabel: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    gradient: List<Color>,
    onChange: (Float) -> Unit
) {
    val fontScale = LocalDensity.current.fontScale
    val colors = MaterialTheme.colorScheme
    val slider = remember(range) { SliderState(value, 0, range) }
    slider.value = value
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.width(46.dp * fontScale), style = MaterialTheme.typography.bodyMedium)
        Slider(
            state = slider, onValueChange = onChange,
            modifier = Modifier.weight(1f).semantics {
                contentDescription = title
                stateDescription = valueLabel
            },
            thumb = {
                Box(Modifier.size(10.dp, 36.dp).background(colors.surface, CircleShape)
                    .padding(2.dp).background(colors.primary, CircleShape))
            },
            track = {
                Box(Modifier.fillMaxWidth().height(16.dp).clip(CircleShape)
                    .background(Brush.horizontalGradient(gradient)))
            }
        )
        Text(valueLabel, Modifier.width(40.dp * fontScale), textAlign = TextAlign.End,
            style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
    }
}
