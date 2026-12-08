package com.flymero.mifimanager.ui.wifi

internal enum class WifiToggleControl { WifiPower, HiddenSsid }

internal data class WifiToggleIntent(val control: WifiToggleControl, val checked: Boolean) {
    val needsConfirmation: Boolean
        get() = when (control) {
            WifiToggleControl.WifiPower -> !checked
            WifiToggleControl.HiddenSsid -> checked
        }

    val title: String
        get() = when (control) {
            WifiToggleControl.WifiPower -> "关闭 WiFi？"
            WifiToggleControl.HiddenSsid -> "隐藏 SSID？"
        }

    val explanation: String
        get() = when (control) {
            WifiToggleControl.WifiPower ->
                "关闭后，设备将停止提供 WiFi 网络。您可能需要额外的操作来重新开启 WiFi。"
            WifiToggleControl.HiddenSsid ->
                "隐藏后，网络名称将不再公开显示。连接或恢复显示时，您可能需要额外的操作。\n\n确认后仅修改当前选项，点击“保存设置”后生效。"
        }

    val confirmLabel: String
        get() = when (control) {
            WifiToggleControl.WifiPower -> "继续关闭"
            WifiToggleControl.HiddenSsid -> "继续隐藏"
        }
}

internal sealed interface WifiToggleDecision {
    data object Ignore : WifiToggleDecision
    data class Apply(val intent: WifiToggleIntent) : WifiToggleDecision
    data class Confirm(val intent: WifiToggleIntent) : WifiToggleDecision
}

/** Only a user request enters this path. Data loads never ask for confirmation or apply writes. */
internal fun decideWifiToggle(intent: WifiToggleIntent, current: Boolean, enabled: Boolean): WifiToggleDecision =
    when {
        !enabled || current == intent.checked -> WifiToggleDecision.Ignore
        intent.needsConfirmation -> WifiToggleDecision.Confirm(intent)
        else -> WifiToggleDecision.Apply(intent)
    }

/** Revalidate after the closing animation; a stale dialog cannot apply a now-unavailable action. */
internal fun resolveWifiToggleConfirmation(
    intent: WifiToggleIntent, confirmed: Boolean, current: Boolean, enabled: Boolean
): WifiToggleIntent? = intent.takeIf {
    confirmed && it.needsConfirmation && enabled && current != it.checked
}

/** A confirmed hidden-SSID choice edits only the draft, retaining the existing save boundary. */
internal fun WifiEditorPresentation.withHiddenSsid(hidden: Boolean): WifiEditorPresentation =
    copy(security = security.copy(broadcast = !hidden))
