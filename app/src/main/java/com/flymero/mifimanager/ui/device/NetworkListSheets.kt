package com.flymero.mifimanager.ui.device

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flymero.mifimanager.data.model.DhcpInfo
import com.flymero.mifimanager.data.model.RouterValidation
import com.flymero.mifimanager.data.model.WlanMacFiltersInfo
import com.flymero.mifimanager.ui.components.MiFiActionContent

@Composable
internal fun StaticIpBindingsSheet(
    dhcp: DhcpInfo,
    isReady: Boolean,
    enabled: Boolean,
    pending: NetworkSettingsPending?,
    onDismissRequest: () -> Unit,
    onAdd: (String, String) -> Boolean,
    onRemove: (String) -> Unit
) {
    var adding by remember { mutableStateOf(false) }
    var mac by remember { mutableStateOf("") }
    var ip by remember { mutableStateOf("") }
    var macTouched by remember { mutableStateOf(false) }
    var ipTouched by remember { mutableStateOf(false) }
    var submitted by remember { mutableStateOf<Pair<String, String>?>(null) }
    val addingPending = pending?.action == NetworkSettingsAction.ADD_STATIC_IP
    LaunchedEffect(dhcp.fixedIpList, isReady, addingPending) {
        if (!addingPending && submitted != null) {
            val saved = submitted!!
            if (isReady && dhcp.fixedIpList.any { RouterValidation.normalizeMac(it.mac) == saved.first && it.ip == saved.second }) {
                adding = false
            }
            submitted = null
        }
    }
    NetworkSettingsEditorSheet(
        adding = adding, listTitle = "静态 IP 绑定", editorTitle = "添加静态 IP 绑定",
        label = "static-ip-editor", onDismissRequest = onDismissRequest
    ) { editorVisible, pageActive ->
        if (!isReady) ConfigurationUnavailable()
        if (editorVisible) {
            TextButton(onClick = { adding = false }, enabled = enabled && pageActive, shapes = ButtonDefaults.shapes()) { Text("返回列表") }
            val macError = when {
                !RouterValidation.isMac(mac) -> "请输入有效的 MAC 地址"
                dhcp.fixedIpList.any { RouterValidation.normalizeMac(it.mac) == RouterValidation.normalizeMac(mac) } -> "该 MAC 已有绑定"
                else -> null
            }
            val validation = RouterValidation.staticIpError(dhcp, mac, ip)
            val ipError = if (macError == null) validation else if (RouterValidation.ipv4(ip) == null) "请输入有效的 IPv4 地址" else null
            OutlinedTextField(
                value = mac,
                onValueChange = { mac = it.uppercase(); macTouched = true },
                label = { Text("MAC 地址") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, autoCorrectEnabled = false),
                supportingText = { Text(if (macTouched && macError != null) macError else "例如 AA:BB:CC:DD:EE:FF") },
                isError = macTouched && macError != null,
                enabled = enabled && pageActive && isReady, modifier = Modifier.fillMaxWidth(), singleLine = true
            )
            OutlinedTextField(
                value = ip,
                onValueChange = { ip = it; ipTouched = true },
                label = { Text("IP 地址") },
                supportingText = { Text(if (ipTouched && ipError != null) ipError else "可用范围：${dhcp.start} – ${dhcp.end}") },
                isError = ipTouched && ipError != null,
                enabled = enabled && pageActive && isReady, modifier = Modifier.fillMaxWidth(), singleLine = true
            )
            Button(
                modifier = Modifier.fillMaxWidth(), shapes = ButtonDefaults.shapes(),
                contentPadding = ButtonDefaults.ContentPadding,
                enabled = enabled && pageActive && isReady && validation == null,
                onClick = {
                    if (onAdd(mac, ip)) submitted = RouterValidation.normalizeMac(mac) to ip.trim()
                }
            ) { MiFiActionContent(addingPending) { Text("添加绑定") } }
        } else {
            if (isReady && dhcp.fixedIpList.isEmpty()) {
                Text("暂无静态 IP 绑定", style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (isReady) dhcp.fixedIpList.forEach { entry ->
                NetworkListItem(title = entry.ip.ifBlank { "--" }, subtitle = entry.mac.ifBlank { "--" }) {
                    val removing = pending?.action == NetworkSettingsAction.REMOVE_STATIC_IP &&
                        pending.target == RouterValidation.normalizeMac(entry.mac)
                    IconButton(
                        modifier = Modifier.size(48.dp), shapes = IconButtonDefaults.shapes(),
                        enabled = enabled && pageActive, onClick = { onRemove(entry.mac) }
                    ) {
                        MiFiActionContent(removing) {
                            Icon(Icons.Default.DeleteOutline, contentDescription = "删除静态 IP 绑定 ${entry.ip}", modifier = Modifier.size(24.dp))
                        }
                    }
                }
            }
            OutlinedButton(
                onClick = {
                    mac = ""; ip = staticIpDraftPrefix(dhcp); macTouched = false; ipTouched = false; adding = true
                },
                enabled = enabled && pageActive && isReady,
                modifier = Modifier.fillMaxWidth(), shapes = ButtonDefaults.shapes(), contentPadding = ButtonDefaults.ContentPadding
            ) { Icon(Icons.Default.Add, contentDescription = null); Text(" 添加绑定") }
        }
    }
}

@Composable
internal fun MacBlacklistSheet(
    macFilters: WlanMacFiltersInfo,
    isReady: Boolean,
    isSyncing: Boolean,
    enabled: Boolean,
    pending: NetworkSettingsPending?,
    onDismissRequest: () -> Unit,
    onAdd: (String) -> Boolean,
    onRemove: (String) -> Unit
) {
    var adding by remember { mutableStateOf(false) }
    var mac by remember { mutableStateOf("") }
    var touched by remember { mutableStateOf(false) }
    var submitted by remember { mutableStateOf<String?>(null) }
    val removalButtonWidth = with(LocalDensity.current) { 80.sp.toDp() + 24.dp }
    val canEdit = enabled && isReady && !isSyncing && macFilters.isBlacklistMode()
    val addingPending = pending?.action == NetworkSettingsAction.ADD_BLACKLIST
    LaunchedEffect(macFilters.denyList, isReady, addingPending) {
        if (!addingPending && submitted != null) {
            if (isReady && blacklistEntryIndex(macFilters, submitted!!) >= 0) adding = false
            submitted = null
        }
    }
    NetworkSettingsEditorSheet(
        adding = adding, listTitle = "MAC 黑名单", editorTitle = "添加 MAC 地址",
        label = "blacklist-editor", onDismissRequest = onDismissRequest
    ) { editorVisible, pageActive ->
        if (!isReady) ConfigurationUnavailable()
        else {
            Text(blacklistSummary(macFilters, isReady, isSyncing).status,
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (macFilters.mode == "1") {
                Text("请在路由器管理页调整过滤模式，当前列表仅供查看。",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (editorVisible) {
            TextButton(onClick = { adding = false }, enabled = enabled && pageActive, shapes = ButtonDefaults.shapes()) { Text("返回列表") }
            val error = blacklistMacError(macFilters, mac)
            OutlinedTextField(
                value = mac,
                onValueChange = { mac = it.uppercase(); touched = true },
                label = { Text("MAC 地址") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, autoCorrectEnabled = false),
                supportingText = { Text(if (touched && error != null) error else "例如 AA:BB:CC:DD:EE:FF") },
                isError = touched && error != null,
                enabled = canEdit && pageActive,
                modifier = Modifier.fillMaxWidth(), singleLine = true
            )
            Text(
                if (RouterValidation.isMac(macFilters.currentDeviceMac)) "当前管理设备不会允许加入黑名单。"
                else "无法识别当前管理设备，请刷新后添加。",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Button(
                onClick = { if (onAdd(mac)) submitted = RouterValidation.normalizeMac(mac) },
                enabled = canEdit && pageActive && error == null,
                modifier = Modifier.fillMaxWidth(), shapes = ButtonDefaults.shapes(), contentPadding = ButtonDefaults.ContentPadding
            ) { MiFiActionContent(addingPending) { Text("添加到黑名单") } }
        } else {
            if (isReady && macFilters.denyList.isEmpty()) {
                Text("暂无黑名单 MAC", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (isReady) macFilters.denyList.forEach { entry ->
                NetworkListItem(title = entry.mac.ifBlank { "--" }) {
                    val removing = pending?.action == NetworkSettingsAction.REMOVE_BLACKLIST &&
                        pending.target == RouterValidation.normalizeMac(entry.mac)
                    TextButton(
                        onClick = { onRemove(entry.mac) }, enabled = canEdit && pageActive,
                        modifier = Modifier.width(removalButtonWidth), shapes = ButtonDefaults.shapes(), contentPadding = ButtonDefaults.TextButtonContentPadding
                    ) { MiFiActionContent(removing) { Text("移出黑名单", maxLines = 1) } }
                }
            }
            OutlinedButton(
                onClick = { mac = ""; touched = false; adding = true },
                enabled = canEdit && pageActive && RouterValidation.isMac(macFilters.currentDeviceMac),
                modifier = Modifier.fillMaxWidth(), shapes = ButtonDefaults.shapes(), contentPadding = ButtonDefaults.ContentPadding
            ) { Icon(Icons.Default.Add, contentDescription = null); Text(" 添加 MAC 地址") }
            if (isReady && macFilters.isBlacklistMode() && !RouterValidation.isMac(macFilters.currentDeviceMac)) {
                Text("无法识别当前管理设备，请刷新后添加。", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun NetworkListItem(title: String, subtitle: String = "", action: @Composable () -> Unit) {
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                if (subtitle.isNotBlank()) Text(subtitle, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            action()
        }
    }
}
