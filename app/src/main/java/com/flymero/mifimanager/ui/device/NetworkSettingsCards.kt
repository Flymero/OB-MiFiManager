package com.flymero.mifimanager.ui.device

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.flymero.mifimanager.data.model.DhcpInfo
import com.flymero.mifimanager.data.model.WlanMacFiltersInfo
import com.flymero.mifimanager.ui.components.InfoRow
import com.flymero.mifimanager.ui.components.MiFiActionSwitch

@Composable
internal fun LocalNetworkCard(
    dhcp: DhcpInfo,
    isReady: Boolean,
    enabled: Boolean,
    onOpen: (NetworkSettingsSheet) -> Unit
) {
    val summary = localNetworkSummary(dhcp, isReady)
    ManagementCard(title = "局域网", icon = {
        Icon(Icons.Default.Lan, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
    }) {
        InfoRow("局域网地址", summary.address)
        SettingsSummaryRow("DHCP", summary.dhcp, enabled) { onOpen(NetworkSettingsSheet.DHCP) }
        SettingsSummaryRow("DNS", summary.dns, enabled) { onOpen(NetworkSettingsSheet.DNS) }
        SettingsSummaryRow("静态 IP 绑定", summary.bindings, enabled) { onOpen(NetworkSettingsSheet.STATIC_IP) }
    }
}

@Composable
internal fun MacBlacklistCard(
    loading: Boolean,
    macFilters: WlanMacFiltersInfo,
    isSyncing: Boolean,
    isReady: Boolean,
    enabled: Boolean,
    onToggleEnabled: (Boolean) -> Unit,
    onOpenManagement: () -> Unit
) {
    val summary = blacklistSummary(macFilters, isReady, isSyncing)
    ManagementCard(title = "MAC 黑名单", icon = {
        Icon(Icons.Default.Shield, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
    }) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("启用黑名单", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                Text(
                    summary.status,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            MiFiActionSwitch(
                label = "启用 MAC 黑名单",
                checked = summary.checked,
                loading = loading,
                onCheckedChange = onToggleEnabled,
                enabled = enabled && summary.canToggle
            )
        }
        if (isReady && !isSyncing && macFilters.mode == "1") {
            Text(
                "请在路由器管理页调整过滤模式，当前不能修改黑名单。",
                modifier = Modifier.padding(top = 8.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        SettingsSummaryRow("管理黑名单", "", enabled, onOpenManagement)
    }
}

@Composable
internal fun SettingsSummaryRow(label: String, value: String, enabled: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        if (value.isNotBlank()) {
            Text(
                value,
                modifier = Modifier.weight(0.7f),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = androidx.compose.ui.text.style.TextAlign.End
            )
        }
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp)
        )
    }
}
