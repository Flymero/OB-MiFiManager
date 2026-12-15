package com.flymero.mifimanager.data.model

object RouterValidation {
    fun normalizeMac(value: String): String = value.trim().replace('-', ':').uppercase()

    fun isMac(value: String): Boolean = normalizeMac(value).matches(Regex("(?:[0-9A-F]{2}:){5}[0-9A-F]{2}"))

    fun ipv4(value: String): Long? {
        val parts = value.trim().split('.')
        if (parts.size != 4) return null
        val octets = parts.map { part ->
            if (part.isEmpty() || !part.all { it in '0'..'9' }) return null
            part.toIntOrNull()?.takeIf { it in 0..255 } ?: return null
        }
        return octets.fold(0L) { result, octet -> (result shl 8) or octet.toLong() }
    }

    fun dnsError(enabled: Boolean, first: String, second: String): String? {
        if (!enabled) return null
        if (first.isBlank()) return "请输入首选 DNS 地址"
        for (address in listOf(first, second).filter { it.isNotBlank() }) {
            val parsed = ipv4(address)
            if (parsed == null || parsed == 0L || (parsed ushr 24) !in 1..223) return "请输入有效的 IPv4 DNS 地址"
        }
        return null
    }

    fun staticIpError(info: DhcpInfo, mac: String, address: String): String? {
        if (!isMac(mac)) return "请输入有效的 MAC 地址"
        val ip = ipv4(address) ?: return "请输入有效的 IPv4 地址"
        val lan = ipv4(info.ip) ?: return "请先刷新 DHCP 配置"
        val mask = ipv4(info.mask) ?: return "请先刷新子网掩码"
        val start = ipv4(info.start) ?: return "请先刷新地址池"
        val end = ipv4(info.end) ?: return "请先刷新地址池"
        val hostMask = mask xor 0xffffffffL
        if (mask == 0L || (hostMask and (hostMask + 1)) != 0L || start > end) return "DHCP 配置无效"
        if (ip == lan) return "不能使用路由器的 IP"
        if ((ip and mask) != (lan and mask)) return "IP 须与路由器在同一子网"
        if ((ip and hostMask) == 0L || (ip and hostMask) == hostMask) return "不能使用网络地址或广播地址"
        if (ip !in start..end) return "IP 须在 ${info.start}–${info.end} 内"
        if (info.fixedIpList.any { normalizeMac(it.mac) == normalizeMac(mac) || ipv4(it.ip) == ip }) return "该 MAC 或 IP 已有绑定"
        return null
    }

    fun maxClientsError(info: WlanInfo, value: String): String? {
        val limit = info.maxClientsLimit() ?: return "连接数上限未知，请刷新"
        val count = value.toIntOrNull()
        return if (count == null || count !in 1..limit) "最大连接数须为 1–$limit" else null
    }

    fun supportsWifiMode(current: WlanSecurityInfo, mode: String): Boolean = when (mode) {
        "None" -> true
        "Mixed" -> current.mixed != null
        "WPA-PSK" -> current.wpaPsk != null
        "WPA2-PSK" -> current.wpa2Psk != null
        "WPA3-SAE" -> current.wpa3Sae != null
        "WPA2-WPA3" -> current.wpa2Wpa3 != null
        "WEP" -> current.wep != null
        "WAPI-PSK" -> current.wapiPsk != null
        else -> false
    }

    fun wifiSecurityError(current: WlanSecurityInfo, ssid: String, password: String, mode: String): String? {
        if (ssid.trim().isEmpty()) return "WiFi 名称不能为空"
        if (ssid.toByteArray(Charsets.UTF_8).size > 32) return "WiFi 名称不能超过 32 字节"
        if (ssid.any { it.isISOControl() }) return "WiFi 名称含无效字符"
        if (ssid != current.decodedSsid() && ssid.any { it.code > 127 || it in ",\";\\'<>?^" }) return "请使用英文、数字或常用符号命名"
        if (!supportsWifiMode(current, mode)) return "此加密方式不可用，请刷新"
        if (mode == "None") return null
        // Preserve an existing key even when older firmware used different validation rules.
        if (mode == current.mode && password == current.currentKey() && password.isNotEmpty()) return null
        if (mode == "WEP" || mode == "WAPI-PSK") return "请在路由器后台修改此密码"
        if (!password.matches(Regex("[a-zA-Z0-9!@#%*&]{8,32}"))) return "密码须为 8–32 位，仅支持字母、数字及 !@#%*&"
        return null
    }
}
