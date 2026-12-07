package com.flymero.mifimanager.ui.device

import com.flymero.mifimanager.ui.components.ExpressiveRefreshBox
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.SimCard
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.material3.Surface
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
import com.flymero.mifimanager.ui.components.MiFiLoadingIndicator
import com.flymero.mifimanager.ui.components.MiFiActionContent
import com.flymero.mifimanager.ui.theme.LocalThemeControl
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
    val context = LocalContext.current
    var showRestartDialog by remember { mutableStateOf(false) }
    var showResetDialog by remember { mutableStateOf(false) }
    var showPasswordDialog by remember { mutableStateOf(false) }
    var showNetworkModeSheet by remember { mutableStateOf(false) }
    var showSimManagementSheet by remember { mutableStateOf(false) }
    var pendingSimId by remember { mutableStateOf<String?>(null) }
    var networkSettingsSheet by remember { mutableStateOf<NetworkSettingsSheet?>(null) }
    var pendingNetworkAction by remember { mutableStateOf<NetworkSettingsPending?>(null) }
    var deviceInfoExpanded by remember { mutableStateOf(false) }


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
                .padding(16.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            val themeControl = LocalThemeControl.current
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(text = "设置", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {

                    IconButton(shapes = IconButtonDefaults.shapes(), onClick = themeControl.openThemePicker) {
                        Icon(
                            imageVector = Icons.Default.Palette,
                            contentDescription = "主题与外观"
                        )
                    }
                }
            }

            DeviceInfoCard(
                homepage = homepage,
                firmwareVersion = firmware.versionNum.ifEmpty { homepage.swVersion },
                hardwareVersion = firmware.hwVersion.ifEmpty { homepage.hwVersion },
                firmwareDate = firmware.versionDate,
                expanded = deviceInfoExpanded,
                context = context,
                onToggleExpanded = { deviceInfoExpanded = !deviceInfoExpanded }
            )

            SimManagementCard(
                loading = actionLoading,
                enabled = state.simReady && !actionLoading && !state.isRefreshing,
                simInfo = simInfo,
                homepageNetworkName = homepage.networkName,
                onOpenSimSheet = { showSimManagementSheet = true }
            )

            NetworkCard(
                loading = actionLoading,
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
                enabled = state.routerReachable && !actionLoading && !state.isRefreshing,
                onChangePassword = { showPasswordDialog = true },
                onRestart = { showRestartDialog = true },
                onLogout = viewModel::logout
            )

            DangerZoneCard(loading = actionLoading,
                enabled = state.routerReachable && !actionLoading && !state.isRefreshing,
                onRestoreFactory = { showResetDialog = true })

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
    }

    val pendingNetwork = pendingNetworkAction.takeIf { state.operationInProgress }
    when (networkSettingsSheet) {
        NetworkSettingsSheet.DHCP -> DhcpDetailsSheet(dhcp, state.dhcpReady) { networkSettingsSheet = null }
        NetworkSettingsSheet.DNS -> DnsSettingsSheet(
            dhcp = dhcp,
            isReady = state.dhcpReady,
            enabled = !actionLoading && !state.isRefreshing,
            loading = pendingNetwork?.action == NetworkSettingsAction.SAVE_DNS,
            onDismissRequest = { networkSettingsSheet = null },
            onSave = { custom, first, second ->
                startNetworkAction(NetworkSettingsAction.SAVE_DNS) { viewModel.saveDns(custom, first, second) }
            }
        )
        NetworkSettingsSheet.STATIC_IP -> StaticIpBindingsSheet(
            dhcp = dhcp,
            isReady = state.dhcpReady,
            enabled = !actionLoading && !state.isRefreshing,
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
            enabled = !actionLoading && !state.isRefreshing,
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

    if (showRestartDialog) {
        AlertDialog(
            onDismissRequest = { showRestartDialog = false },
            title = { Text("重启设备") },
            text = { Text("确定要重启随身 WiFi 吗？重启期间网络将断开。") },
            confirmButton = {
                TextButton(shapes = ButtonDefaults.shapes(), contentPadding = ButtonDefaults.TextButtonContentPadding, onClick = {
                    showRestartDialog = false
                    viewModel.restartDevice()
                }) { Text("确定") }
            },
            dismissButton = { TextButton(shapes = ButtonDefaults.shapes(), contentPadding = ButtonDefaults.TextButtonContentPadding, onClick = { showRestartDialog = false }) { Text("取消") } }
        )
    }

    if (showResetDialog) {
        AlertDialog(
            onDismissRequest = { showResetDialog = false },
            title = { Text("恢复出厂设置") },
            text = { Text("将清除所有配置并重启设备，此操作不可撤销。") },
            confirmButton = {
                TextButton(shapes = ButtonDefaults.shapes(), contentPadding = ButtonDefaults.TextButtonContentPadding, onClick = {
                    showResetDialog = false
                    viewModel.restoreFactory()
                }) { Text("确定", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(shapes = ButtonDefaults.shapes(), contentPadding = ButtonDefaults.TextButtonContentPadding, onClick = { showResetDialog = false }) { Text("取消") } }
        )
    }

    if (showPasswordDialog) {
        var newPwd by remember { mutableStateOf("") }
        var confirmPwd by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showPasswordDialog = false },
            title = { Text("修改管理密码") },
            text = {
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


@Composable
private fun DeviceInfoCard(
    homepage: HomepageInfo,
    firmwareVersion: String,
    hardwareVersion: String,
    firmwareDate: String,
    expanded: Boolean,
    context: Context,
    onToggleExpanded: () -> Unit
) {
    ManagementCard(title = "设备信息") {
        KeyValueRow(
            label = "设备型号",
            value = homepage.deviceName.ifEmpty { homepage.deviceModel }.ifBlank { "--" },
            showChevron = true,
            onClick = onToggleExpanded
        )
        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
        CopyInfoRow("固件版本", firmwareVersion.ifBlank { "--" }, context)
        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
        CopyInfoRow("IMEI", homepage.imei.ifBlank { "--" }, context)
        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
        CopyInfoRow("MAC 地址", homepage.mac.ifBlank { "--" }, context)

        AnimatedVisibility(expanded) {
            Column {
                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                InfoRow("硬件版本", hardwareVersion.ifBlank { "--" })
                InfoRow("发布日期", firmwareDate.ifBlank { "--" })
                CopyInfoRow("序列号", homepage.serialNumber.ifBlank { "--" }, context)
                CopyInfoRow("IMSI", homepage.imsi.ifBlank { "--" }, context)
                CopyInfoRow("ICCID", homepage.iccid.ifBlank { "--" }, context)
            }
        }
    }
}

@Composable
internal fun SimManagementCard(
    loading: Boolean,
    enabled: Boolean,
    simInfo: SimInfo,
    homepageNetworkName: String,
    onOpenSimSheet: () -> Unit
) {
    val summary = simManagementSummary(simInfo, homepageNetworkName)
    ManagementCard(
        title = "SIM 卡管理",
        icon = { Icon(Icons.Default.SimCard, contentDescription = null, tint = MaterialTheme.colorScheme.primary) }
    ) {
        InfoRow("当前模式", summary.modeLabel)
        InfoRow("当前 SIM", summary.currentSimLabel)

        Spacer(modifier = Modifier.height(8.dp))
        OutlinedButton(
            contentPadding = ButtonDefaults.ContentPadding,
            shapes = ButtonDefaults.shapes(),
            enabled = enabled,
            onClick = onOpenSimSheet,
            modifier = Modifier.fillMaxWidth()
        ) {
            MiFiActionContent(loading) { Text("切换 SIM 卡") }
        }
    }
}

@Composable
private fun NetworkCard(
    loading: Boolean,
    enabled: Boolean,
    wan: WanInfo,
    apn: String,
    onOpenModeSheet: () -> Unit
) {
    ManagementCard(title = "移动网络") {
        InfoRow("当前模式", wan.networkModeName())
        InfoRow("MTU", wan.mtu.ifBlank { "--" })
        InfoRow("APN", apn.ifBlank { "--" })

        Spacer(modifier = Modifier.height(8.dp))
        OutlinedButton(contentPadding = ButtonDefaults.ContentPadding, shapes = ButtonDefaults.shapes(), enabled = enabled, onClick = onOpenModeSheet, modifier = Modifier.fillMaxWidth()) {
            MiFiActionContent(loading) { Text("切换网络模式") }
        }
    }
}

@Composable
private fun ActionsCard(
    loading: Boolean,
    enabled: Boolean,
    onChangePassword: () -> Unit,
    onRestart: () -> Unit,
    onLogout: () -> Unit
) {
    ManagementCard(title = "操作") {
        OutlinedButton(enabled = enabled, contentPadding = ButtonDefaults.ContentPadding, shapes = ButtonDefaults.shapes(), onClick = onChangePassword, modifier = Modifier.fillMaxWidth()) {
            MiFiActionContent(loading) { Text("修改管理密码") }
        }

        Button(enabled = enabled, contentPadding = ButtonDefaults.ContentPadding, shapes = ButtonDefaults.shapes(), onClick = onRestart, modifier = Modifier.fillMaxWidth()) {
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
private fun DangerZoneCard(loading: Boolean, enabled: Boolean, onRestoreFactory: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.92f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.24f))
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "危险操作",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.error
            )
            Text(
                text = "将清除所有配置并重启设备。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Button(
                contentPadding = ButtonDefaults.ContentPadding,
                shapes = ButtonDefaults.shapes(),
                onClick = onRestoreFactory,
                enabled = enabled,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError
                )
            ) {
                MiFiActionContent(loading) {
                    Icon(Icons.Default.PowerSettingsNew, contentDescription = null)
                    Text("  恢复出厂设置")
                }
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
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
        shape = MaterialTheme.shapes.large
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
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
            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
            content()
        }
    }
}

@Composable
private fun CopyInfoRow(label: String, value: String, context: Context) {
    KeyValueRow(
        label = label,
        value = value,
        valueMaxLines = 2,
        onCopy = { if (value.isNotBlank() && value != "--") copyToClipboard(context, label, value) }
    )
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
