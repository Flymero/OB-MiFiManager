package com.flymero.mifimanager.ui.device

import com.flymero.mifimanager.ui.theme.SheetSystemBarsEffect
import com.flymero.mifimanager.ui.theme.DialogSystemBarsEffect
import com.flymero.mifimanager.ui.components.PageActivityEffect
import com.flymero.mifimanager.ui.components.ExpressiveRefreshBox
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.SignalCellularAlt
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.SettingsBackupRestore
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.SimCard
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.flymero.mifimanager.data.model.RouterValidation
import com.flymero.mifimanager.data.model.HomepageInfo
import com.flymero.mifimanager.data.model.SimInfo
import com.flymero.mifimanager.data.model.WanInfo
import com.flymero.mifimanager.ui.components.LocalAppToast
import com.flymero.mifimanager.ui.components.InfoRow
import com.flymero.mifimanager.ui.components.KeyValueRow
import com.flymero.mifimanager.ui.components.SettingsSummaryRow
import com.flymero.mifimanager.ui.theme.Success
import com.flymero.mifimanager.ui.components.MiFiLoadingIndicator
import com.flymero.mifimanager.ui.components.MiFiActionContent
import com.flymero.mifimanager.ui.components.MiFiConfirmationDialog
import com.flymero.mifimanager.ui.theme.LocalOpenThemePicker
import com.flymero.mifimanager.ui.theme.mifiFastEffectsSpec

private data class NetworkModeOption(val value: String, val label: String)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceScreen(
    onLogout: () -> Unit = {},
    viewModel: DeviceViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsState()
    val actionLoading = state.operationInProgress || state.isLoggingOut
    val appToast = LocalAppToast.current
    var pendingDeviceConfirmation by remember { mutableStateOf<DeviceConfirmationAction?>(null) }
    var showPasswordDialog by remember { mutableStateOf(false) }
    var showNetworkModeSheet by remember { mutableStateOf(false) }
    var showSimManagementSheet by remember { mutableStateOf(false) }
    var pendingSimId by remember { mutableStateOf<String?>(null) }
    var networkSettingsSheet by remember { mutableStateOf<NetworkSettingsSheet?>(null) }
    var pendingNetworkAction by remember { mutableStateOf<NetworkSettingsPending?>(null) }
    var showDeviceDetails by remember { mutableStateOf(false) }
    val visibleSurface = when {
        showDeviceDetails -> "INFO"
        showSimManagementSheet -> "SIM"
        showNetworkModeSheet -> "NETWORK"
        showPasswordDialog -> "PASSWORD"
        else -> networkSettingsSheet?.name ?: "page"
    }
    PageActivityEffect(key = visibleSurface) { viewModel.setActive(it, visibleSurface) }


    fun requestDeviceConfirmation(action: DeviceConfirmationAction) {
        if (pendingDeviceConfirmation == null && viewModel.state.value.canConfirmDeviceAction) {
            pendingDeviceConfirmation = action
        }
    }

    LaunchedEffect(state.operationInProgress) {
        if (!state.operationInProgress) {
            pendingSimId = null
            pendingNetworkAction = null
        }
    }

    fun startNetworkAction(action: NetworkSettingsAction, target: String = "", operation: () -> Unit): Boolean {
        if (viewModel.state.value.operationInProgress || viewModel.state.value.isRefreshing) return false
        operation()
        val started = viewModel.state.value.operationInProgress
        if (started) pendingNetworkAction = NetworkSettingsPending(action, target)
        return started
    }

    LaunchedEffect(state.actionResult) {
        state.actionResult?.let {
            appToast.show(it)
            viewModel.clearResult()
        }
    }

    LaunchedEffect(state.isLoggedOut) {
        if (state.isLoggedOut) onLogout()
    }

    if (state.isLoading || (state.operationInProgress && state.operationBlocksPage)) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) { MiFiLoadingIndicator() }
        return
    }

    val homepage = state.homepageInfo
    val wan = state.wanInfo
    val dhcp = state.dhcpInfo
    val apn = state.apnInfo
    val simInfo = state.simInfo
    val firmware = state.firmwareInfo
    val networkOptions = networkModeOptions(wan.nwModeDefault)

    ExpressiveRefreshBox(refreshing = state.isRefreshing, onRefresh = viewModel::refresh, enabled = !actionLoading) {
    Column(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(text = "设置", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                IconButton(shapes = IconButtonDefaults.shapes(), onClick = LocalOpenThemePicker.current) {
                    Icon(Icons.Default.Palette, contentDescription = "主题与外观")
                }
            }

            ManagementCard(title = "设备信息") {
                InfoRow("设备型号", homepage.deviceName.ifBlank { homepage.deviceModel }.ifBlank { "--" })
                InfoRow("固件版本", shortFirmwareVersion(firmware.versionNum.ifBlank { homepage.swVersion }))
                HorizontalDivider(Modifier.padding(vertical = 6.dp))
                SettingsSummaryRow("查看设备详情", "", !actionLoading, Icons.Rounded.Info) { showDeviceDetails = true }
            }

            SimManagementCard(
                enabled = state.simReady && !actionLoading && !state.isRefreshing,
                simInfo = simInfo,
                homepageNetworkName = homepage.networkName,
                onOpenSimSheet = { showSimManagementSheet = true }
            )

            NetworkCard(
                enabled = state.wanReady && !actionLoading && !state.isRefreshing,
                wan = wan,
                apn = apn.apn,
                onOpenModeSheet = { showNetworkModeSheet = true }
            )

            LocalNetworkCard(
                dhcp = dhcp,
                isReady = state.dhcpReady,
                enabled = !actionLoading && !state.isRefreshing,
                onOpen = { networkSettingsSheet = it }
            )

            MacBlacklistCard(
                loading = state.operationInProgress && pendingNetworkAction?.action == NetworkSettingsAction.TOGGLE_BLACKLIST,
                macFilters = state.macFiltersInfo,
                isSyncing = state.isMacFilterSyncing || state.isRefreshing,
                isReady = state.macFiltersReady,
                enabled = !actionLoading && !state.isRefreshing,
                onToggleEnabled = { enabled ->
                    startNetworkAction(NetworkSettingsAction.TOGGLE_BLACKLIST) { viewModel.setMacBlacklistEnabled(enabled) }
                },
                onOpenManagement = { networkSettingsSheet = NetworkSettingsSheet.BLACKLIST }
            )

            ActionsCard(
                loading = actionLoading,
                enabled = state.canConfirmDeviceAction,
                onRestoreFactory = { requestDeviceConfirmation(DeviceConfirmationAction.FactoryReset) },
                onChangePassword = { showPasswordDialog = true },
                onRestart = { requestDeviceConfirmation(DeviceConfirmationAction.Restart) },
                onLogout = viewModel::logout
            )

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
    }

    val pendingNetwork = pendingNetworkAction.takeIf { state.operationInProgress }
    if (showDeviceDetails) {
        DeviceDetailsSheet(
            homepage, firmware.versionNum.ifBlank { homepage.swVersion },
            firmware.hwVersion.ifBlank { homepage.hwVersion }, firmware.versionDate,
            onDismiss = { showDeviceDetails = false }
        )
    }

    when (networkSettingsSheet) {
        NetworkSettingsSheet.DHCP -> DhcpDetailsSheet(dhcp, state.dhcpReady) { networkSettingsSheet = null }
        NetworkSettingsSheet.DNS -> DnsSettingsSheet(
            dhcp = dhcp,
            isReady = state.dhcpReady,
            enabled = state.canEditDhcp && !actionLoading && !state.isRefreshing,
            loading = pendingNetwork?.action == NetworkSettingsAction.SAVE_DNS,
            onDismissRequest = { networkSettingsSheet = null },
            onSave = { custom, first, second ->
                startNetworkAction(NetworkSettingsAction.SAVE_DNS) { viewModel.saveDns(custom, first, second) }
            }
        )
        NetworkSettingsSheet.STATIC_IP -> StaticIpBindingsSheet(
            dhcp = dhcp,
            isReady = state.dhcpReady,
            enabled = state.canEditDhcp && !actionLoading && !state.isRefreshing,
            pending = pendingNetwork,
            onDismissRequest = { networkSettingsSheet = null },
            onAdd = { mac, ip ->
                startNetworkAction(NetworkSettingsAction.ADD_STATIC_IP) { viewModel.addStaticIp(mac, ip) }
            },
            onRemove = { mac ->
                startNetworkAction(NetworkSettingsAction.REMOVE_STATIC_IP, RouterValidation.normalizeMac(mac)) { viewModel.deleteStaticIp(mac) }
            }
        )
        NetworkSettingsSheet.BLACKLIST -> MacBlacklistSheet(
            macFilters = state.macFiltersInfo,
            isReady = state.macFiltersReady,
            isSyncing = state.isMacFilterSyncing || state.isRefreshing,
            enabled = state.canEditMacFilters && !actionLoading && !state.isRefreshing,
            pending = pendingNetwork,
            onDismissRequest = { networkSettingsSheet = null },
            onAdd = { mac ->
                if (blacklistMacError(viewModel.state.value.macFiltersInfo, mac) != null) false
                else startNetworkAction(NetworkSettingsAction.ADD_BLACKLIST) { viewModel.addMacToBlacklist(mac) }
            },
            onRemove = { mac ->
                // Resolve the current index by MAC identity instead of keeping a stale list index.
                val index = blacklistEntryIndex(viewModel.state.value.macFiltersInfo, mac)
                if (index >= 0) startNetworkAction(NetworkSettingsAction.REMOVE_BLACKLIST, RouterValidation.normalizeMac(mac)) {
                    viewModel.removeMacFromBlacklist(index)
                }
            }
        )
        null -> Unit
    }

    if (showSimManagementSheet) {
        SimManagementSheet(
            simInfo = simInfo,
            homepageNetworkName = homepage.networkName,
            enabled = state.simReady && !actionLoading && !state.isRefreshing,
            pendingSimId = pendingSimId.takeIf { state.operationInProgress },
            onDismissRequest = { showSimManagementSheet = false },
            onSwitchSim = { simId ->
                viewModel.switchSim(simId)
                pendingSimId = simId.takeIf { viewModel.state.value.operationInProgress }
            }
        )
    }

    if (showNetworkModeSheet) {
        ModalBottomSheet(onDismissRequest = { showNetworkModeSheet = false }) {
            SheetSystemBarsEffect()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "切换网络模式",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "当前：${wan.networkModeName()}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(4.dp))
                networkOptions.forEachIndexed { index, option ->
                    val selected = option.value == wan.nwMode
                    val optionContainer by animateColorAsState(
                        targetValue = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f) else Color.Transparent,
                        animationSpec = mifiFastEffectsSpec(),
                        label = "network-mode-option"
                    )
                    TextButton(
                        shapes = ButtonDefaults.shapes(),
                        enabled = state.wanReady && !actionLoading && !state.isRefreshing,
                        contentPadding = ButtonDefaults.TextButtonContentPadding,
                        onClick = {
                            showNetworkModeSheet = false
                            if (option.value != wan.nwMode) viewModel.setNetworkMode(option.value)
                        },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.textButtonColors(containerColor = optionContainer)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(option.label)
                            if (selected) {
                                Text(
                                    text = "当前",
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                    if (index != networkOptions.lastIndex) HorizontalDivider()
                }
                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }

    pendingDeviceConfirmation?.let { action ->
        MiFiConfirmationDialog(
            title = action.title,
            explanation = action.explanation,
            confirmLabel = action.confirmLabel,
            icon = if (action == DeviceConfirmationAction.FactoryReset) {
                Icons.Default.SettingsBackupRestore
            } else Icons.Default.RestartAlt,
            canConfirm = state.canConfirmDeviceAction,
            destructive = action.destructive,
            onResult = { confirmed ->
                pendingDeviceConfirmation = null
                // The router may become unavailable while the dialog is closing.
                when (resolveDeviceActionConfirmation(action, confirmed, viewModel.state.value)) {
                    DeviceConfirmationAction.Restart -> viewModel.restartDevice()
                    DeviceConfirmationAction.FactoryReset -> viewModel.restoreFactory()
                    null -> Unit
                }
            }
        )
    }

    if (showPasswordDialog) {
        var newPwd by remember { mutableStateOf("") }
        var confirmPwd by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showPasswordDialog = false },
            title = { Text("修改管理密码") },
            text = {
                DialogSystemBarsEffect()
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = newPwd,
                        onValueChange = { newPwd = it },
                        label = { Text("新密码") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            autoCorrectEnabled = false
                        ),
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = confirmPwd,
                        onValueChange = { confirmPwd = it },
                        label = { Text("确认新密码") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            autoCorrectEnabled = false
                        ),
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    if (confirmPwd.isNotEmpty() && newPwd != confirmPwd) {
                        Text(
                            "两次密码不一致",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    shapes = ButtonDefaults.shapes(),
                    contentPadding = ButtonDefaults.TextButtonContentPadding,
                    onClick = {
                        showPasswordDialog = false
                        viewModel.changePassword(newPwd)
                    },
                    enabled = state.routerReachable && !actionLoading && newPwd.isNotEmpty() && newPwd == confirmPwd
                ) { Text("保存") }
            },
            dismissButton = { TextButton(shapes = ButtonDefaults.shapes(), contentPadding = ButtonDefaults.TextButtonContentPadding, onClick = { showPasswordDialog = false }) { Text("取消") } }
        )
    }

}


internal fun shortFirmwareVersion(version: String): String {
    val full = version.trim().ifBlank { return "--" }
    val suffix = full.substringAfterLast('_')
    return if (suffix.matches(Regex("[vV][0-9]+(?:[.-][0-9]+)*"))) suffix else full
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DeviceDetailsSheet(
    homepage: HomepageInfo,
    firmwareVersion: String,
    hardwareVersion: String,
    firmwareDate: String,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val sheet = rememberBottomSheetState(initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded))
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet) {
        SheetSystemBarsEffect()
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("设备详情", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                IconButton(onClick = { scope.launch { sheet.hide(); if (!sheet.isVisible) onDismiss() } }) {
                    Icon(Icons.Rounded.Close, "关闭")
                }
            }
            KeyValueRow("设备型号", homepage.deviceName.ifBlank { homepage.deviceModel }.ifBlank { "--" }, valueMaxLines = Int.MAX_VALUE)
            KeyValueRow("固件版本", firmwareVersion.ifBlank { "--" }, valueMaxLines = Int.MAX_VALUE)
            KeyValueRow("硬件版本", hardwareVersion.ifBlank { "--" }, valueMaxLines = Int.MAX_VALUE)
            KeyValueRow("发布日期", firmwareDate.ifBlank { "--" }, valueMaxLines = Int.MAX_VALUE)
            HorizontalDivider()
            DeviceIdentifierRow("IMEI", homepage.imei, copyable = true)
            DeviceIdentifierRow("MAC 地址", homepage.mac, copyable = true)
            DeviceIdentifierRow("序列号", homepage.serialNumber, copyable = true)
            DeviceIdentifierRow("IMSI", homepage.imsi, copyable = false)
            DeviceIdentifierRow("ICCID", homepage.iccid, copyable = true)
        }
    }
}

@Composable
internal fun SimManagementCard(
    enabled: Boolean,
    simInfo: SimInfo,
    homepageNetworkName: String,
    onOpenSimSheet: () -> Unit
) {
    val summary = simManagementSummary(simInfo, homepageNetworkName)
    ManagementCard(title = "SIM 卡管理") {
        InfoRow("当前 SIM", summary.currentSimLabel)
        SettingsSummaryRow("切换 SIM 卡", summary.modeLabel, enabled, Icons.Default.SimCard, onOpenSimSheet)
    }
}

@Composable
private fun NetworkCard(
    enabled: Boolean,
    wan: WanInfo,
    apn: String,
    onOpenModeSheet: () -> Unit
) {
    ManagementCard(title = "移动网络") {
        SettingsSummaryRow("网络模式", wan.networkModeName(), enabled, Icons.Rounded.SignalCellularAlt, onOpenModeSheet)
        InfoRow("MTU", wan.mtu.ifBlank { "--" })
        InfoRow("APN", apn.ifBlank { "--" })

    }
}

@Composable
private fun ActionsCard(
    loading: Boolean,
    enabled: Boolean,
    onRestoreFactory: () -> Unit,
    onChangePassword: () -> Unit,
    onRestart: () -> Unit,
    onLogout: () -> Unit
) {
    ManagementCard(title = "操作") {
        OutlinedButton(
            enabled = enabled,
            contentPadding = ButtonDefaults.ContentPadding,
            shapes = ButtonDefaults.shapes(),
            onClick = onRestoreFactory,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
            border = BorderStroke(
                1.dp,
                if (enabled) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
            )
        ) {
            MiFiActionContent(loading) {
                Icon(Icons.Default.SettingsBackupRestore, contentDescription = null)
                Text("  恢复出厂设置")
            }
        }

        OutlinedButton(enabled = enabled, contentPadding = ButtonDefaults.ContentPadding, shapes = ButtonDefaults.shapes(), onClick = onChangePassword, modifier = Modifier.fillMaxWidth()) {
            MiFiActionContent(loading) { Text("修改管理密码") }
        }

        OutlinedButton(enabled = enabled, contentPadding = ButtonDefaults.ContentPadding, shapes = ButtonDefaults.shapes(), onClick = onRestart, modifier = Modifier.fillMaxWidth()) {
            MiFiActionContent(loading) {
                Icon(Icons.Default.RestartAlt, contentDescription = null)
                Text("  重启设备")
            }
        }

        OutlinedButton(enabled = !loading, contentPadding = ButtonDefaults.ContentPadding, shapes = ButtonDefaults.shapes(), onClick = onLogout, modifier = Modifier.fillMaxWidth()) {
            MiFiActionContent(loading) {
                Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null)
                Text("  退出登录")
            }
        }
    }
}

@Composable
internal fun ManagementCard(
    title: String,
    icon: @Composable (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer
        ),
        shape = MaterialTheme.shapes.extraLarge
    ) {
        Column(modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                icon?.invoke()
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
            }
            content()
        }
    }
}

@Composable
private fun DeviceIdentifierRow(label: String, value: String, copyable: Boolean) {
    val identifier = value.trim().ifBlank { "--" }
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            Text(identifier, style = MaterialTheme.typography.bodyLarge)
        }
        if (copyable && identifier != "--") {
            val context = LocalContext.current
            var copied by remember(identifier) { mutableStateOf(false) }
            if (copied) LaunchedEffect(identifier) {
                delay(1200)
                copied = false
            }
            IconButton(shapes = IconButtonDefaults.shapes(), onClick = {
                copyToClipboard(context, label, identifier)
                copied = true
            }) {
                if (copied) Icon(Icons.Rounded.Check, "已复制", tint = Success)
                else Icon(Icons.Rounded.ContentCopy, "复制$label")
            }
        }
    }
}

private fun networkModeOptions(defaultMode: String): List<NetworkModeOption> = when (defaultMode) {
    "2" -> listOf(
        NetworkModeOption("2", "仅 4G")
    )
    "3" -> listOf(
        NetworkModeOption("2", "仅 4G"),
        NetworkModeOption("3", "4G/3G 自动"),
        NetworkModeOption("5", "仅 3G")
    )
    "8" -> listOf(
        NetworkModeOption("2", "仅 4G"),
        NetworkModeOption("8", "4G/2G 自动"),
        NetworkModeOption("6", "仅 2G")
    )
    "4" -> listOf(
        NetworkModeOption("5", "仅 3G"),
        NetworkModeOption("4", "3G/2G 自动"),
        NetworkModeOption("6", "仅 2G")
    )
    "5" -> listOf(
        NetworkModeOption("5", "仅 3G")
    )
    "6" -> listOf(
        NetworkModeOption("6", "仅 2G")
    )
    "7" -> listOf(
        NetworkModeOption("7", "关闭移动网络")
    )
    "1" -> listOf(
        NetworkModeOption("1", "自动"),
        NetworkModeOption("2", "仅 4G"),
        NetworkModeOption("3", "4G/3G 自动"),
        NetworkModeOption("8", "4G/2G 自动"),
        NetworkModeOption("4", "3G/2G 自动"),
        NetworkModeOption("5", "仅 3G"),
        NetworkModeOption("6", "仅 2G"),
        NetworkModeOption("7", "关闭移动网络")
    )
    else -> emptyList()
}

private fun copyToClipboard(context: Context, label: String, value: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText(label, value))
    Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show()
}
