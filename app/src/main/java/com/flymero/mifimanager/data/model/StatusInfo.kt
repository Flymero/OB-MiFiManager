package com.flymero.mifimanager.data.model

import com.google.gson.annotations.SerializedName

data class StatusInfo(
    @SerializedName("wifi_clients_num") val wifiClientsNum: String = "",
    @SerializedName("run_seconds") val runSeconds: String = "",
    @SerializedName("battery_connect") val batteryConnect: String = "",
    @SerializedName("battery_charging") val batteryCharging: String = "",
    @SerializedName("battery_charge") val batteryCharge: String = "",
    @SerializedName("battery_percent") val batteryPercent: String = "",
    @SerializedName("tx_byte_all") val txByteAll: String = "",
    @SerializedName("rx_byte_all") val rxByteAll: String = "",
    @SerializedName("signal_quality") val signalQuality: String = "",
    @SerializedName("rssi") val rssi: String = "",
    @SerializedName("sys_mode") val sysMode: String = "",
    @SerializedName("roaming") val roaming: String = "",
    @SerializedName("new_sms_num") val newSmsNum: String = "",
    @SerializedName("tx_speed") val txSpeed: String = "",
    @SerializedName("rx_speed") val rxSpeed: String = "",
    @SerializedName("tx_max_speed") val txMaxSpeed: String = "",
    @SerializedName("rx_max_speed") val rxMaxSpeed: String = "",
    @SerializedName("login_status") val loginStatus: String = "",
    @SerializedName("pc_valid") val pcValid: String = "",
    @SerializedName("password_status") val passwordStatus: String = ""
) {
    fun networkType(): String = when (sysMode) {
        "3" -> "GSM"
        "5", "15" -> "3G"
        "17" -> "LTE"
        "0" -> "无服务"
        "" -> "--"
        else -> "未知 ($sysMode)"
    }

    fun formattedUptime(): String {
        val totalSeconds = runSeconds.toLongOrNull() ?: return "--"
        val days = totalSeconds / 86400
        val hours = (totalSeconds % 86400) / 3600
        val minutes = (totalSeconds % 3600) / 60
        val secs = totalSeconds % 60
        return buildString {
            if (days > 0) append("${days}天 ")
            if (hours > 0) append("${hours}时 ")
            append("${minutes}分 ${secs}秒")
        }
    }

    fun formattedTraffic(bytes: String): String {
        val b = bytes.toLongOrNull() ?: return "--"
        return when {
            b >= 1073741824L -> "%.2f GB".format(b / 1073741824.0)
            b >= 1048576L -> "%.2f MB".format(b / 1048576.0)
            b >= 1024L -> "%.2f KB".format(b / 1024.0)
            else -> "$b B"
        }
    }

    fun formattedSpeed(bytesPerSec: String): String {
        val b = bytesPerSec.toLongOrNull() ?: return "--"
        return when {
            b >= 1048576L -> "%.1f MB/s".format(b / 1048576.0)
            b >= 1024L -> "%.1f KB/s".format(b / 1024.0)
            else -> "$b B/s"
        }
    }
}
