package com.flymero.mifimanager.ui.device

internal enum class DeviceConfirmationAction {
    Restart, FactoryReset;

    val title: String
        get() = when (this) {
            Restart -> "重启设备？"
            FactoryReset -> "恢复出厂设置？"
        }

    val explanation: String
        get() = when (this) {
            Restart -> "重启期间网络将暂时断开。设备重新启动后，您可能需要重新连接 WiFi。"
            FactoryReset -> "将清除所有配置并重启设备，此操作不可撤销。\n\n恢复后，您需要重新连接 WiFi 并配置设备。"
        }

    val confirmLabel: String
        get() = when (this) {
            Restart -> "重启设备"
            FactoryReset -> "恢复出厂设置"
        }

    val destructive: Boolean get() = this == FactoryReset
}

/** Match the operation guards before opening the dialog and again after its exit animation. */
internal val DeviceState.canConfirmDeviceAction: Boolean
    get() = routerReachable && !operationInProgress && !isRefreshing && !isLoggingOut && !isLoggedOut

internal fun resolveDeviceActionConfirmation(
    action: DeviceConfirmationAction,
    confirmed: Boolean,
    state: DeviceState
): DeviceConfirmationAction? = action.takeIf { confirmed && state.canConfirmDeviceAction }
