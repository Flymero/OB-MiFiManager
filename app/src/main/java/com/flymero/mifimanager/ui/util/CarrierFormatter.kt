package com.flymero.mifimanager.ui.util

import androidx.annotation.DrawableRes
import com.flymero.mifimanager.R
import com.flymero.mifimanager.data.model.SimCard

enum class CarrierType {
    ChinaMobile,
    ChinaUnicom,
    ChinaTelecom,
    ChinaBroadnet
}

fun carrierTypeOf(value: String): CarrierType? {
    val text = value.trim()
    return when {
        text.contains("移动", ignoreCase = true) ||
            text.contains("cmcc", ignoreCase = true) ||
            text.contains("chn mobile", ignoreCase = true) ||
            text.contains("china mobile", ignoreCase = true) -> CarrierType.ChinaMobile
        text.contains("联通", ignoreCase = true) ||
            text.contains("unicom", ignoreCase = true) ||
            text.contains("chn unicom", ignoreCase = true) ||
            text.contains("china unicom", ignoreCase = true) -> CarrierType.ChinaUnicom
        text.contains("电信", ignoreCase = true) ||
            text.contains("telecom", ignoreCase = true) ||
            text.contains("chn telecom", ignoreCase = true) ||
            text.contains("china telecom", ignoreCase = true) -> CarrierType.ChinaTelecom
        text.contains("广电", ignoreCase = true) ||
            text.contains("china broadnet", ignoreCase = true) -> CarrierType.ChinaBroadnet
        else -> null
    }
}

fun formatCarrierName(value: String): String {
    val text = value.trim()
    if (text.isEmpty()) return ""
    return when (carrierTypeOf(text)) {
        CarrierType.ChinaMobile -> if (text.contains("中国移动")) text else "中国移动"
        CarrierType.ChinaUnicom -> if (text.contains("中国联通")) text else "中国联通"
        CarrierType.ChinaTelecom -> if (text.contains("中国电信")) text else "中国电信"
        CarrierType.ChinaBroadnet -> if (text.contains("中国广电")) text else "中国广电"
        null -> text
    }
}

/** Uses the same local ICCID prefixes as the router's SIM management page. */
private fun carrierNameFromIccid(iccid: String): String = when (iccid.trim().take(6)) {
    "898600", "898602", "898604", "898607", "898608", "898613" -> "中国移动"
    "898601", "898606", "898609" -> "中国联通"
    "898603", "898605", "898611" -> "中国电信"
    "898615" -> "中国广电"
    else -> ""
}

fun simCarrierName(sim: SimCard, currentSimId: String, networkName: String): String {
    if (!sim.isPresent()) return "未插入"

    // Only the active SIM can use the homepage's serving network name.
    if (sim.simId.isNotBlank() && sim.simId == currentSimId) {
        formatCarrierName(networkName).takeIf { it.isNotBlank() }?.let { return it }
    }
    if (carrierTypeOf(sim.simName) != null) return formatCarrierName(sim.simName)
    return carrierNameFromIccid(sim.simIccid).ifBlank { "未知运营商" }
}

@DrawableRes
fun carrierLogoRes(value: String): Int? = when (carrierTypeOf(value)) {
    CarrierType.ChinaMobile -> R.drawable.china_mobile_square_
    CarrierType.ChinaUnicom -> R.drawable.china_unicom_square_
    CarrierType.ChinaTelecom -> R.drawable.china_telecom_1
    CarrierType.ChinaBroadnet, null -> null
}
