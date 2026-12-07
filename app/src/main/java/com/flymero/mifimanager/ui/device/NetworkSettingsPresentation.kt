package com.flymero.mifimanager.ui.device

import com.flymero.mifimanager.data.model.DhcpInfo
import com.flymero.mifimanager.data.model.RouterValidation
import com.flymero.mifimanager.data.model.WlanMacFiltersInfo

internal enum class NetworkSettingsSheet { DHCP, DNS, STATIC_IP, BLACKLIST }
internal enum class NetworkSettingsAction { SAVE_DNS, ADD_STATIC_IP, REMOVE_STATIC_IP, TOGGLE_BLACKLIST, ADD_BLACKLIST, REMOVE_BLACKLIST }
internal data class NetworkSettingsPending(val action: NetworkSettingsAction, val target: String = "")

internal data class DnsDraft(val custom: Boolean, val first: String, val second: String) {
    fun matches(info: DhcpInfo): Boolean = custom == (info.dnsEnable == "1") &&
        (!custom || (first.trim() == info.dns1.trim() && second.trim() == info.dns2.trim()))
    fun validationError(): String? = RouterValidation.dnsError(custom, first, second)
    companion object {
        fun from(info: DhcpInfo) = DnsDraft(info.dnsEnable == "1", info.dns1, info.dns2)
    }
}

internal data class LocalNetworkSummary(val address: String, val dhcp: String, val dns: String, val bindings: String)
internal fun localNetworkSummary(info: DhcpInfo, ready: Boolean): LocalNetworkSummary =
    if (!ready) LocalNetworkSummary("--", "未读取", "未读取", "未读取")
    else LocalNetworkSummary(
        address = info.ip.ifBlank { "--" },
        dhcp = dhcpStatusLabel(info.status),
        dns = when (info.dnsEnable) { "0" -> "自动"; "1" -> "自定义"; else -> "未知" },
        bindings = "${info.fixedIpList.size} 条"
    )

internal fun dhcpStatusLabel(status: String): String = when (status) {
    "1" -> "已启用"
    "0" -> "已关闭"
    else -> "未知"
}

internal fun dhcpLeaseLabel(value: String): String {
    val seconds = value.toLongOrNull()?.takeIf { it > 0 } ?: return "--"
    val hours = seconds / 3600
    val minutes = seconds % 3600 / 60
    val remaining = seconds % 60
    return listOfNotNull(
        "$hours 小时".takeIf { hours > 0 },
        "$minutes 分钟".takeIf { minutes > 0 },
        "$remaining 秒".takeIf { remaining > 0 }
    ).joinToString(" ")
}

internal fun staticIpDraftPrefix(info: DhcpInfo): String =
    if (RouterValidation.ipv4(info.start) != null) info.start.substringBeforeLast('.') + "." else ""

internal data class BlacklistSummary(val status: String, val checked: Boolean, val canToggle: Boolean)
internal fun blacklistSummary(info: WlanMacFiltersInfo, ready: Boolean, syncing: Boolean): BlacklistSummary {
    val knownMode = info.isBlacklistMode()
    val knownEnable = info.enable in listOf("0", "1")
    return BlacklistSummary(
        status = when {
            syncing -> "正在同步…"
            !ready -> "配置未读取，请刷新"
            info.mode == "1" -> "设备当前为白名单模式"
            !knownMode -> "过滤模式未知，请刷新"
            !knownEnable -> "启用状态未知，请刷新"
            info.isEnabled() -> "已启用 · 已保存 ${info.denyList.size} 条"
            else -> "已关闭 · 已保存 ${info.denyList.size} 条，暂不生效"
        },
        checked = ready && knownMode && info.isEnabled(),
        canToggle = ready && !syncing && knownMode && knownEnable
    )
}

internal fun blacklistMacError(info: WlanMacFiltersInfo, mac: String): String? {
    if (!RouterValidation.isMac(mac)) return "请输入有效的 MAC 地址"
    val normalized = RouterValidation.normalizeMac(mac)
    if (!RouterValidation.isMac(info.currentDeviceMac)) return "无法识别当前管理设备，请刷新后添加"
    if (normalized == info.normalizedCurrentDeviceMac()) return "不能将当前管理设备加入黑名单"
    if (info.denyList.any { RouterValidation.normalizeMac(it.mac) == normalized }) return "该 MAC 已在黑名单中"
    return null
}

internal fun blacklistEntryIndex(info: WlanMacFiltersInfo, mac: String): Int =
    info.denyList.indexOfFirst { RouterValidation.normalizeMac(it.mac) == RouterValidation.normalizeMac(mac) }
