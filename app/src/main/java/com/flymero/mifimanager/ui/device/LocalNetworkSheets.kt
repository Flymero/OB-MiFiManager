package com.flymero.mifimanager.ui.device

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.flymero.mifimanager.data.model.DhcpInfo
import com.flymero.mifimanager.data.model.RouterValidation
import com.flymero.mifimanager.ui.theme.SheetSystemBarsEffect
import com.flymero.mifimanager.ui.components.InfoRow
import com.flymero.mifimanager.ui.components.MiFiActionContent
import com.flymero.mifimanager.ui.theme.mifiDefaultSpatialSpec
import com.flymero.mifimanager.ui.theme.mifiFastEffectsSpec

@Composable
internal fun NetworkSettingsBottomSheet(
    title: String,
    onDismissRequest: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    NetworkSettingsSheetContainer(onDismissRequest) {
        NetworkSettingsSheetPage(title, content = content)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NetworkSettingsSheetContainer(
    onDismissRequest: () -> Unit,
    content: @Composable () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
        )
    ) {
        SheetSystemBarsEffect()
        // IME insets already animate with the platform; do not animate them a second time.
        Box(Modifier.fillMaxWidth().imePadding()) { content() }
    }
}

@Composable
internal fun NetworkSettingsSheetPage(
    title: String,
    active: Boolean = true,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth()
            .then(if (active) Modifier else Modifier.clearAndSetSemantics { })
            .verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        content()
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
internal fun ConfigurationUnavailable() {
    Text(
        "配置未读取，请关闭后下拉刷新。",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
internal fun DhcpDetailsSheet(dhcp: DhcpInfo, isReady: Boolean, onDismissRequest: () -> Unit) {
    NetworkSettingsBottomSheet("DHCP 详情", onDismissRequest) {
        if (!isReady) ConfigurationUnavailable()
        else {
            Text("以下为设备当前配置，仅供查看。", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            InfoRow("状态", dhcpStatusLabel(dhcp.status))
            InfoRow("局域网地址", dhcp.ip.ifBlank { "--" })
            InfoRow("子网掩码", dhcp.mask.ifBlank { "--" })
            InfoRow("地址池", "${dhcp.start.ifBlank { "--" }} – ${dhcp.end.ifBlank { "--" }}")
            InfoRow("租约时间", dhcpLeaseLabel(dhcp.leaseTime))
        }
    }
}

@Composable
internal fun DnsSettingsSheet(
    dhcp: DhcpInfo,
    isReady: Boolean,
    enabled: Boolean,
    loading: Boolean,
    onDismissRequest: () -> Unit,
    onSave: (Boolean, String, String) -> Boolean
) {
    var draft by remember { mutableStateOf(DnsDraft.from(dhcp)) }
    var previous by remember { mutableStateOf(dhcp) }
    var readRevision by remember { mutableStateOf(0) }
    var submitted by remember { mutableStateOf<DnsDraft?>(null) }
    var firstTouched by remember { mutableStateOf(false) }
    var secondTouched by remember { mutableStateOf(false) }
    // Refresh untouched drafts; never discard unsaved input on a refresh or failed write.
    LaunchedEffect(dhcp.dnsEnable, dhcp.dns1, dhcp.dns2, isReady, loading) {
        if (isReady) {
            if (draft.matches(previous) || (!loading && submitted?.matches(dhcp) == true)) {
                val updated = DnsDraft.from(dhcp)
                if (updated != draft) readRevision++
                draft = updated
            }
            previous = dhcp
        }
        if (!loading) submitted = null
    }
    val focusManager = LocalFocusManager.current
    val fieldsSpatialSpec = mifiDefaultSpatialSpec<IntSize>()
    val fieldsEffectsSpec = mifiFastEffectsSpec<Float>()
    val firstError = RouterValidation.dnsError(true, draft.first, "")
    val secondError = if (draft.second.isBlank()) null else RouterValidation.dnsError(true, draft.second, "")
    NetworkSettingsBottomSheet("DNS", onDismissRequest) {
        if (!isReady) ConfigurationUnavailable()
        androidx.compose.runtime.key(readRevision) {
            Column(Modifier.selectableGroup()) {
                DnsModeRow("自动", "使用运营商默认 DNS", !draft.custom, enabled && isReady) {
                    focusManager.clearFocus()
                    draft = draft.copy(custom = false)
                }
                DnsModeRow("自定义", "手动指定 DNS 地址", draft.custom, enabled && isReady) {
                    draft = draft.copy(custom = true)
                }
            }
            // Keep the reveal gap inside the animated region, avoiding a final spacing snap.
            Column(Modifier.fillMaxWidth()) {
                AnimatedVisibility(
                    visible = draft.custom,
                    enter = expandVertically(fieldsSpatialSpec, expandFrom = Alignment.Top) + fadeIn(fieldsEffectsSpec),
                    exit = shrinkVertically(fieldsSpatialSpec, shrinkTowards = Alignment.Top) + fadeOut(fieldsEffectsSpec),
                    label = "dns-custom-fields"
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)
                            .then(if (draft.custom) Modifier else Modifier.clearAndSetSemantics { }),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        OutlinedTextField(
                            value = draft.first,
                            onValueChange = { draft = draft.copy(first = it); firstTouched = true },
                            label = { Text("首选 DNS") },
                            supportingText = { Text(if (firstTouched && firstError != null) firstError else "请输入 IPv4 地址") },
                            isError = firstTouched && firstError != null,
                            enabled = enabled && isReady && draft.custom,
                            modifier = Modifier.fillMaxWidth(), singleLine = true
                        )
                        OutlinedTextField(
                            value = draft.second,
                            onValueChange = { draft = draft.copy(second = it); secondTouched = true },
                            label = { Text("备用 DNS（可选）") },
                            supportingText = { Text(if (secondTouched && secondError != null) secondError else "可以留空") },
                            isError = secondTouched && secondError != null,
                            enabled = enabled && isReady && draft.custom,
                            modifier = Modifier.fillMaxWidth(), singleLine = true
                        )
                    }
                }
                Text(
                    "选择模式不会立即生效，点击保存后应用。",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Button(
            shapes = ButtonDefaults.shapes(),
            contentPadding = ButtonDefaults.ContentPadding,
            modifier = Modifier.fillMaxWidth(),
            enabled = enabled && isReady && draft.validationError() == null && !draft.matches(dhcp),
            onClick = {
                val saving = draft
                if (onSave(saving.custom, saving.first, saving.second)) submitted = saving
            }
        ) { MiFiActionContent(loading) { Text("保存") } }
    }
}

@Composable
private fun DnsModeRow(title: String, subtitle: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().selectable(selected, enabled, Role.RadioButton, onClick = onClick)
            .heightIn(min = 72.dp).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        RadioButton(selected = selected, onClick = null, enabled = enabled)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
