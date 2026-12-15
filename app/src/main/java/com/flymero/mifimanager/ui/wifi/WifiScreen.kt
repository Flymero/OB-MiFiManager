package com.flymero.mifimanager.ui.wifi

import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.FlowRow
import com.flymero.mifimanager.ui.components.SettingsSummaryRow
import com.flymero.mifimanager.ui.theme.SheetSystemBarsEffect
import com.flymero.mifimanager.ui.components.ExpressiveRefreshBox
import com.flymero.mifimanager.ui.components.PageActivityEffect
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.flymero.mifimanager.data.model.WpsInfo
import com.flymero.mifimanager.data.model.RouterValidation
import com.flymero.mifimanager.ui.components.LocalAppToast
import com.flymero.mifimanager.ui.components.CardTitle
import com.flymero.mifimanager.ui.components.KeyValueRow
import com.flymero.mifimanager.ui.components.MiFiActionContent
import com.flymero.mifimanager.ui.components.MiFiActionSwitch
import com.flymero.mifimanager.ui.components.MiFiLoadingIndicator
import com.flymero.mifimanager.ui.components.MiFiSwitch
import com.flymero.mifimanager.ui.components.MiFiConfirmationDialog
import com.flymero.mifimanager.ui.components.SectionCard
import com.flymero.mifimanager.ui.components.SectionDivider
import com.flymero.mifimanager.ui.theme.mifiFastEffectsSpec
import com.flymero.mifimanager.ui.theme.mifiFastSpatialSpec

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WifiScreen(
    leaveRequested: Boolean,
    onLeaveResult: (Boolean) -> Unit,
    onBack: () -> Unit,
    viewModel: WifiViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsState()
    PageActivityEffect(onActive = viewModel::setActive)
    val appToast = LocalAppToast.current

    LaunchedEffect(state.saveResult) {
        state.saveResult?.let {
            appToast.show(it)
            viewModel.clearResult()
        }
    }
    if (state.isLoading) {
        LaunchedEffect(leaveRequested) { if (leaveRequested) onLeaveResult(true) }
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) { MiFiLoadingIndicator() }
        return
    }

    // Synchronize before composing controls, never show defaults then animate a readback.
    var editor by remember {
        mutableStateOf(WifiEditorPresentation.from(state.securityInfo, state.wlanInfo, state.securityReady, state.wlanReady))
    }
    val synchronizedEditor = editor.sync(state.securityInfo, state.wlanInfo, state.securityReady, state.wlanReady)
    if (synchronizedEditor != editor) editor = synchronizedEditor
    var wifiSwitch by remember { mutableStateOf(WifiSwitchPresentation(state.wlanInfo.wlanEnable == "1", state.wlanReady)) }
    val synchronizedSwitch = wifiSwitch.sync(
        state.wlanInfo.wlanEnable == "1", state.wlanReady,
        saving = state.isSaving, resultAvailable = state.saveResult != null
    )
    if (synchronizedSwitch != wifiSwitch) wifiSwitch = synchronizedSwitch

    val ssid = editor.security.ssid
    val password = editor.security.password
    val selectedMode = editor.security.mode
    val ssidBroadcast = editor.security.broadcast
    val apIsolate = editor.wlan.apIsolate
    val autoOffEnabled = editor.wlan.autoOff
    val autoOffMinutes = editor.wlan.autoOffMinutes
    val autoChannel = editor.wlan.autoChannel
    val selectedChannel = editor.wlan.channel
    val selectedBandwidth = editor.wlan.bandwidth
    val maxClients = editor.wlan.maxClients
    var passwordVisible by remember(editor.securityReadRevision) { mutableStateOf(false) }

    var wpsPin by remember { mutableStateOf("") }
    var showSecurityModeSheet by remember { mutableStateOf(false) }
    var pendingConfirmation by remember { mutableStateOf<WifiToggleIntent?>(null) }
    val focusManager = LocalFocusManager.current
    var backRequested by remember { mutableStateOf(false) }
    val hasUnsavedChanges = editor.hasUnsavedChanges(state.savingAction)
    BackHandler(enabled = hasUnsavedChanges && !showSecurityModeSheet && pendingConfirmation == null) {
        backRequested = true
    }
    if (leaveRequested || backRequested) {
        // A readback while the dialog is visible must not resolve it for the user.
        val confirmDiscard = remember { hasUnsavedChanges }
        if (confirmDiscard) {
            MiFiConfirmationDialog(
                title = "放弃未保存的修改？",
                explanation = "离开后，尚未保存的 WiFi 设置将丢失。",
                confirmLabel = "放弃修改",
                icon = Icons.AutoMirrored.Rounded.Undo,
                canConfirm = true
            ) { discard ->
                val fromBack = backRequested
                backRequested = false
                if (fromBack) {
                    if (discard) onBack()
                } else onLeaveResult(discard)
            }
        } else LaunchedEffect(leaveRequested, backRequested) {
            if (backRequested) {
                backRequested = false
                onBack()
            } else onLeaveResult(true)
        }
    }

    fun applyToggle(intent: WifiToggleIntent) {
        when (intent.control) {
            WifiToggleControl.WifiPower -> {
                viewModel.setWifiEnabled(intent.checked)
                if (viewModel.state.value.isSaving) wifiSwitch = wifiSwitch.request(intent.checked)
            }
            // Hiding SSID follows the existing draft/save model; confirmation itself never writes.
            WifiToggleControl.HiddenSsid -> editor = editor.withHiddenSsid(intent.checked)
        }
    }

    fun requestToggle(intent: WifiToggleIntent) {
        if (pendingConfirmation != null) return
        val live = viewModel.state.value
        val current = when (intent.control) {
            WifiToggleControl.WifiPower -> live.wlanInfo.wlanEnable == "1"
            WifiToggleControl.HiddenSsid -> !editor.security.broadcast
        }
        val enabled = when (intent.control) {
            WifiToggleControl.WifiPower -> live.canEditWlan
            WifiToggleControl.HiddenSsid -> live.canEditSecurity
        }
        when (val decision = decideWifiToggle(intent, current, enabled)) {
            WifiToggleDecision.Ignore -> Unit
            is WifiToggleDecision.Apply -> applyToggle(decision.intent)
            is WifiToggleDecision.Confirm -> {
                focusManager.clearFocus()
                pendingConfirmation = decision.intent
            }
        }
    }

    val securityModes = securityModeOptions().filter { RouterValidation.supportsWifiMode(state.securityInfo, it.value) }
    val autoOffError = if (state.wlanReady) autoOffMinutesError(autoOffEnabled, autoOffMinutes) else null
    val clientsError = if (state.wlanReady) RouterValidation.maxClientsError(state.wlanInfo, maxClients) else null
    val securityError = if (state.securityReady) RouterValidation.wifiSecurityError(state.securityInfo, ssid, password, selectedMode) else null

    ExpressiveRefreshBox(refreshing = state.isRefreshing, onRefresh = viewModel::refresh, enabled = !state.isSaving) {
    Column(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                "WiFi 管理",
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).wrapContentHeight(),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold
            )

            SectionCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(if (state.wlanInfo.wlanEnable == "1") Icons.Default.Wifi else Icons.Default.WifiOff,
                        null, tint = MaterialTheme.colorScheme.primary)
                    Column(Modifier.weight(1f).padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "WiFi 开关",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = when {
                                !state.wlanReady -> "--"
                                state.wlanInfo.wlanEnable == "1" -> "已开启 · 切换后立即生效"
                                else -> "已关闭 · 切换后立即生效"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    key(wifiSwitch.readRevision) {
                        MiFiActionSwitch(
                            label = "WiFi 开关",
                            checked = state.wlanInfo.wlanEnable == "1",
                            onCheckedChange = { target ->
                                requestToggle(WifiToggleIntent(WifiToggleControl.WifiPower, target))
                            },
                            loading = state.savingAction == WifiAction.Enable || state.savingAction == WifiAction.Disable,
                            enabled = state.canEditWlan
                        )
                    }
                }
            }

            key(editor.securityReadRevision) {
                SectionCard {
                    CardTitle("网络设置")
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedTextField(
                            value = ssid,
                            onValueChange = { editor = editor.copy(security = editor.security.copy(ssid = it)) },
                            enabled = state.canEditSecurity,
                            label = { Text("网络名称（SSID）") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            shape = MaterialTheme.shapes.large
                        )
                        AnimatedVisibility(
                            visible = selectedMode != "None",
                            enter = fadeIn(mifiFastEffectsSpec()) + expandVertically(mifiFastSpatialSpec()),
                            exit = fadeOut(mifiFastEffectsSpec()) + shrinkVertically(mifiFastSpatialSpec())
                        ) {
                            OutlinedTextField(
                                value = password,
                                onValueChange = { editor = editor.copy(security = editor.security.copy(password = it)) },
                                enabled = state.canEditSecurity,
                                label = { Text("密码") },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                shape = MaterialTheme.shapes.large,
                                visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Password,
                                    autoCorrectEnabled = false
                                ),
                                trailingIcon = {
                                    IconButton(shapes = IconButtonDefaults.shapes(), onClick = { passwordVisible = !passwordVisible }) {
                                        Icon(
                                            if (passwordVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                            contentDescription = if (passwordVisible) "隐藏密码" else "显示密码"
                                        )
                                    }
                                }
                            )
                        }
                        SettingsSummaryRow("加密方式", securityModeLabel(selectedMode), state.canEditSecurity && securityModes.isNotEmpty()) {
                            focusManager.clearFocus()
                            showSecurityModeSheet = true
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "隐藏 SSID",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            MiFiSwitch(
                                label = "隐藏 SSID",
                                checked = state.securityReady && !ssidBroadcast,
                                onCheckedChange = { target ->
                                    requestToggle(WifiToggleIntent(WifiToggleControl.HiddenSsid, target))
                                },
                                enabled = state.canEditSecurity
                            )
                        }

                        if (securityError != null) {
                            Text(securityError, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        }
                        SaveRow("保存设置", editor.securityChanged, state.canEditSecurity, securityError == null,
                            saving = state.savingAction == WifiAction.Security,
                            onUndo = {
                                editor = editor.copy(security = editor.securityBaseline)
                                passwordVisible = false
                            },
                            onSave = {
                                editor = editor.copy(security = editor.security.copy(ssid = ssid.trim()))
                                passwordVisible = false
                                viewModel.saveSecurity(ssid, password, selectedMode, ssidBroadcast)
                            })
                    }
                }
            }

            key(editor.wlanReadRevision) {
                SectionCard {
                    CardTitle("高级设置")
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "自动信道",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = if (!state.wlanReady) "--" else if (autoChannel) "路由器自动选择最佳信道" else "手动指定信道和带宽",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        MiFiSwitch(label = "自动信道", checked = state.wlanReady && autoChannel, onCheckedChange = { editor = editor.copy(wlan = editor.wlan.copy(autoChannel = it)) }, enabled = state.canEditWlan)
                    }
                    AnimatedVisibility(
                        visible = state.wlanReady && !autoChannel,
                        enter = fadeIn(mifiFastEffectsSpec()) + expandVertically(mifiFastSpatialSpec()),
                        exit = fadeOut(mifiFastEffectsSpec()) + shrinkVertically(mifiFastSpatialSpec())
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            SectionDivider()
                            ChannelSelector(
                                selectedChannel = selectedChannel,
                                firstChannel = state.wlanInfo.firstChannel.toIntOrNull() ?: 1,
                                lastChannel = state.wlanInfo.lastChannel.toIntOrNull() ?: 13,
                                enabled = state.canEditWlan,
                                onChannelSelected = { editor = editor.copy(wlan = editor.wlan.copy(channel = it)) }
                            )
                            SectionDivider()
                            BandwidthSelector(
                                selectedBandwidth = selectedBandwidth,
                                only20m = state.wlanInfo.only20m == "1",
                                enabled = state.canEditWlan,
                                onBandwidthSelected = { editor = editor.copy(wlan = editor.wlan.copy(bandwidth = it)) }
                            )
                        }
                    }
                    SectionDivider()
                    OutlinedTextField(
                        value = maxClients,
                        onValueChange = { editor = editor.copy(wlan = editor.wlan.copy(maxClients = it.filter { c -> c in '0'..'9' }.take(3))) },
                        enabled = state.canEditWlan,
                        label = { Text("最大连接数") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        supportingText = { Text(clientsError ?: state.wlanInfo.maxClientsLimit()?.let { "支持 1–$it 台设备" } ?: "--") },
                        isError = clientsError != null,
                        shape = MaterialTheme.shapes.large
                    )
                    SectionDivider()
                    KeyValueRow("Beacon 周期", state.wlanInfo.beaconPeriod.takeIf { it.isNotBlank() }?.let { "$it ms" } ?: "--")
                    SectionDivider()
                    KeyValueRow("DTIM 间隔", state.wlanInfo.dtimInterval.ifBlank { "--" })
                    SectionDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "AP 隔离",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        MiFiSwitch(label = "AP 隔离", checked = state.wlanReady && apIsolate, onCheckedChange = { editor = editor.copy(wlan = editor.wlan.copy(apIsolate = it)) }, enabled = state.canEditWlan)
                    }
                    SaveRow("保存高级设置", editor.advancedChanged, state.canEditWlan, clientsError == null,
                        saving = state.savingAction == WifiAction.Advanced,
                        onUndo = { editor = editor.undoAdvanced() },
                        onSave = {
                            viewModel.saveWlanSettings(
                                apIsolate = apIsolate,
                                bandwidthAcs = autoChannel,
                                channel = selectedChannel,
                                bandwidth = selectedBandwidth,
                                maxClients = maxClients
                            )
                        })
                }
            }

            key(editor.wlanReadRevision) {
                SectionCard {
                    CardTitle("WiFi 自动关闭")
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = "启用定时关闭",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = if (!state.wlanReady) "--" else if (autoOffEnabled) "按设备的自动关闭设置执行" else "当前不启用定时关闭",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        MiFiSwitch(
                            label = "启用定时关闭",
                            checked = state.wlanReady && autoOffEnabled,
                            enabled = state.canEditWlan,
                            onCheckedChange = {
                                editor = editor.copy(wlan = editor.wlan.copy(
                                    autoOff = it,
                                    autoOffMinutes = if (it && autoOffMinutes.isBlank()) "10" else autoOffMinutes
                                ))
                            }
                        )
                    }
                    AnimatedVisibility(
                        visible = state.wlanReady && autoOffEnabled,
                        enter = fadeIn(mifiFastEffectsSpec()) + expandVertically(mifiFastSpatialSpec()),
                        exit = fadeOut(mifiFastEffectsSpec()) + shrinkVertically(mifiFastSpatialSpec())
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            SectionDivider()
                            OutlinedTextField(
                                value = autoOffMinutes,
                                onValueChange = { editor = editor.copy(wlan = editor.wlan.copy(autoOffMinutes = it.filter(Char::isDigit).take(2))) },
                                enabled = state.canEditWlan,
                                label = { Text("关闭前等待时间（分钟）") },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                supportingText = { Text(autoOffError ?: "支持 10-60 分钟") },
                                isError = autoOffError != null,
                                shape = MaterialTheme.shapes.large
                            )
                        }
                    }
                    SaveRow("保存定时设置", editor.timerChanged, state.canEditWlan, autoOffError == null,
                        saving = state.savingAction == WifiAction.AutoOff,
                        onUndo = { editor = editor.undoTimer() },
                        onSave = { viewModel.saveWifiAutoOff(autoOffEnabled, autoOffMinutes) })
                }
            }

            WpsCard(
                wpsInfo = state.wpsInfo,
                wpsPin = wpsPin,
                isSaving = state.savingAction == WifiAction.StartWps || state.savingAction == WifiAction.CancelWps,
                canStart = state.canUseWps && state.wlanInfo.wlanEnable == "1",
                canCancel = state.canCancelWps,
                onPinChange = { wpsPin = it },
                onStartPushButton = viewModel::startWpsPushButton,
                onStartPin = { viewModel.startWpsPin(wpsPin.replace("-", "")) },
                onCancel = viewModel::cancelWps
            )
        }
    }
    }

    pendingConfirmation?.let { intent ->
        val current = when (intent.control) {
            WifiToggleControl.WifiPower -> state.wlanInfo.wlanEnable == "1"
            WifiToggleControl.HiddenSsid -> !editor.security.broadcast
        }
        val enabled = when (intent.control) {
            WifiToggleControl.WifiPower -> state.canEditWlan
            WifiToggleControl.HiddenSsid -> state.canEditSecurity
        }
        MiFiConfirmationDialog(
            title = intent.title,
            explanation = intent.explanation,
            confirmLabel = intent.confirmLabel,
            icon = if (intent.control == WifiToggleControl.WifiPower) Icons.Default.WifiOff else Icons.Default.VisibilityOff,
            canConfirm = resolveWifiToggleConfirmation(intent, confirmed = true, current = current, enabled = enabled) != null,
            onResult = { confirmed ->
                pendingConfirmation = null
                // Readiness/current value can change during the exit spring; check again at dispatch.
                val live = viewModel.state.value
                val latestCurrent = when (intent.control) {
                    WifiToggleControl.WifiPower -> live.wlanInfo.wlanEnable == "1"
                    WifiToggleControl.HiddenSsid -> !editor.security.broadcast
                }
                val latestEnabled = when (intent.control) {
                    WifiToggleControl.WifiPower -> live.canEditWlan
                    WifiToggleControl.HiddenSsid -> live.canEditSecurity
                }
                resolveWifiToggleConfirmation(intent, confirmed, latestCurrent, latestEnabled)?.let(::applyToggle)
            }
        )
    }

    if (showSecurityModeSheet) {
        ModalBottomSheet(onDismissRequest = { showSecurityModeSheet = false }) {
            SheetSystemBarsEffect()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "选择加密方式",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "当前：${securityModeLabel(selectedMode)}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(4.dp))
                securityModes.forEachIndexed { index, option ->
                    val selected = option.value == selectedMode
                    val optionContainer by animateColorAsState(
                        targetValue = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f) else Color.Transparent,
                        animationSpec = mifiFastEffectsSpec(),
                        label = "security-option-container"
                    )
                    TextButton(
                        shapes = ButtonDefaults.shapes(),
                        contentPadding = ButtonDefaults.TextButtonContentPadding,
                        enabled = state.canEditSecurity,
                        onClick = {
                            showSecurityModeSheet = false
                            editor = editor.copy(security = editor.security.copy(mode = option.value))
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .animateContentSize(mifiFastSpatialSpec()),
                        colors = ButtonDefaults.textButtonColors(containerColor = optionContainer)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(option.label)
                                if (option.recommended) {
                                    Text(
                                        text = "推荐",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                                if (option.insecure) {
                                    Text(
                                        text = "不安全",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.error,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                            if (selected) {
                                Text(
                                    text = "当前",
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                    if (index != securityModes.lastIndex) HorizontalDivider()
                }
                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun SaveRow(
    label: String, changed: Boolean, editable: Boolean, valid: Boolean, saving: Boolean,
    onUndo: () -> Unit, onSave: () -> Unit
) {
    val focus = LocalFocusManager.current
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
        AnimatedVisibility(visible = changed, enter = fadeIn(mifiFastEffectsSpec()), exit = fadeOut(mifiFastEffectsSpec())) {
            TextButton(onClick = { focus.clearFocus(); onUndo() }, enabled = editable, shapes = ButtonDefaults.shapes()) {
                Icon(Icons.AutoMirrored.Rounded.Undo, null, Modifier.size(18.dp))
                Text(" 撤销")
            }
        }
        Button(onClick = { focus.clearFocus(); onSave() }, enabled = changed && editable && valid, shapes = ButtonDefaults.shapes()) {
            MiFiActionContent(loading = saving) { Text(label) }
        }
    }
}

private data class SecurityModeOption(
    val value: String,
    val label: String,
    val recommended: Boolean = false,
    val insecure: Boolean = false
)

private fun securityModeOptions(): List<SecurityModeOption> = listOf(
    SecurityModeOption("Mixed", "WPA/WPA2 混合", insecure = true),
    SecurityModeOption("WPA-PSK", "WPA-PSK", insecure = true),
    SecurityModeOption("WPA2-PSK", "WPA2-PSK", recommended = true),
    SecurityModeOption("WPA2-WPA3", "WPA2/WPA3 过渡", recommended = true),
    SecurityModeOption("WPA3-SAE", "WPA3-SAE", recommended = true)
)

private fun securityModeLabel(value: String): String =
    if (value == "None") "开放" else securityModeOptions().firstOrNull { it.value == value }?.label ?: value.ifBlank { "--" }

@Composable
private fun WpsCard(
    wpsInfo: WpsInfo,
    wpsPin: String,
    isSaving: Boolean,
    canStart: Boolean,
    canCancel: Boolean,
    onPinChange: (String) -> Unit,
    onStartPushButton: () -> Unit,
    onStartPin: () -> Unit,
    onCancel: () -> Unit
) {
    // Keep cancellation feedback visible until the existing readback confirmation finishes.
    val pairingAtSubmission = rememberSaveable(isSaving) { wpsInfo.isMatching() }
    val showPairingControls = wpsInfo.isMatching() || (isSaving && pairingAtSubmission)
    SectionCard {
        CardTitle("WPS")
        KeyValueRow("当前状态", wpsInfo.statusText())
        SectionDivider()
        Button(
            contentPadding = ButtonDefaults.ContentPadding,
            onClick = onStartPushButton,
            enabled = canStart,
            modifier = Modifier.fillMaxWidth(),
            shapes = ButtonDefaults.shapes(shape = CircleShape)
        ) {
            MiFiActionContent(loading = isSaving) {
                Crossfade(targetState = wpsInfo.isMatching(), animationSpec = mifiFastEffectsSpec(), label = "wps-pbc") { matching ->
                    Text(if (matching) "正在配对..." else "开始一键配对")
                }
            }
        }
        OutlinedTextField(
            value = wpsPin,
            onValueChange = { value ->
                onPinChange(value.filter { it.isDigit() || it == '-' }.take(9))
            },
            label = { Text("WPS PIN") },
            enabled = canStart,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            supportingText = { Text("支持 4 位、8 位，或 1234-5678") }
        )
        Button(
            contentPadding = ButtonDefaults.ContentPadding,
            onClick = onStartPin,
            enabled = canStart && isValidWpsPin(wpsPin),
            modifier = Modifier.fillMaxWidth(),
            shapes = ButtonDefaults.shapes(shape = CircleShape)
        ) {
            MiFiActionContent(loading = isSaving) { Text("使用 PIN 配对") }
        }
        AnimatedVisibility(
            visible = showPairingControls,
            enter = fadeIn(mifiFastEffectsSpec()) + expandVertically(mifiFastSpatialSpec()),
            exit = fadeOut(mifiFastEffectsSpec()) + shrinkVertically(mifiFastSpatialSpec())
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!isSaving && wpsInfo.isMatching()) {
                    MiFiLoadingIndicator(modifier = Modifier.align(Alignment.CenterHorizontally))
                }
                Text(
                    text = "请在设备完成 WPS 配对前保持本页打开。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Button(
                    contentPadding = ButtonDefaults.ContentPadding,
                    onClick = onCancel,
                    enabled = canCancel,
                    modifier = Modifier.fillMaxWidth(),
                    shapes = ButtonDefaults.shapes(shape = CircleShape)
                ) {
                    MiFiActionContent(loading = isSaving) { Text("取消配对") }
                }
            }
        }
    }
}

private fun isValidWpsPin(pin: String): Boolean {
    val normalized = pin.replace("-", "")
    return normalized.length in listOf(4, 8) && normalized.all { it.isDigit() }
}

private fun autoOffMinutesError(enabled: Boolean, minutes: String): String? {
    if (!enabled) return null
    val value = minutes.toIntOrNull() ?: return "请输入 10-60 分钟"
    return if (value in 10..60) null else "请输入 10-60 分钟"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChannelSelector(
    selectedChannel: String,
    firstChannel: Int,
    lastChannel: Int,
    enabled: Boolean,
    onChannelSelected: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val channels = (firstChannel..lastChannel).map { it.toString() }

    ExposedDropdownMenuBox(expanded = expanded && enabled, onExpandedChange = { expanded = it && enabled }) {
        OutlinedTextField(
            value = "信道 $selectedChannel",
            onValueChange = {},
            readOnly = true,
            enabled = enabled,
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled = enabled),
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            shape = MaterialTheme.shapes.large
        )
        ExposedDropdownMenu(expanded = expanded && enabled, onDismissRequest = { expanded = false }) {
            channels.forEach { ch ->
                DropdownMenuItem(
                    text = { Text("信道 $ch") },
                    onClick = {
                        onChannelSelected(ch)
                        expanded = false
                    }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BandwidthSelector(
    selectedBandwidth: String,
    only20m: Boolean,
    enabled: Boolean,
    onBandwidthSelected: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val options = if (only20m) listOf("1" to "20 MHz") else listOf("1" to "20 MHz", "2" to "20/40 MHz")
    val currentLabel = options.firstOrNull { it.first == selectedBandwidth }?.second ?: "20 MHz"

    ExposedDropdownMenuBox(expanded = expanded && enabled, onExpandedChange = { expanded = it && enabled }) {
        OutlinedTextField(
            value = currentLabel,
            onValueChange = {},
            readOnly = true,
            enabled = enabled,
            label = { Text("带宽") },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled = enabled),
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            shape = MaterialTheme.shapes.large
        )
        ExposedDropdownMenu(expanded = expanded && enabled, onDismissRequest = { expanded = false }) {
            options.forEach { (value, label) ->
                DropdownMenuItem(
                    text = { Text(label) },
                    onClick = {
                        onBandwidthSelected(value)
                        expanded = false
                    }
                )
            }
        }
    }
}
