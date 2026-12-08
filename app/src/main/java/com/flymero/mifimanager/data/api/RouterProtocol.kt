package com.flymero.mifimanager.data.api

import com.google.gson.JsonParser
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.UnknownHostException
import java.net.URLEncoder
import kotlinx.coroutines.CancellationException

object RouterProtocol {
    // Empty arrays are valid. Missing configuration keys are not a successful read.
    private val requiredReadFields = mapOf(
        "homepage_info" to listOf("wlan_enable", "connect_disconnect", "sim_status"),
        "status_info" to listOf("sys_mode", "run_seconds"),
        "engineering_info" to listOf("sys_mode"),
        "wlan_info" to listOf("wlan_enable", "rf_band", "net_mode", "max_clients", "initial_max_clients"),
        "wlan_security_info" to listOf("ssid", "ssid_bcast", "mode"),
        "wan_info" to listOf("NW_mode_default", "NW_mode"),
        "wan_pdp_context_info" to listOf("pdp_context_list"),
        "wan_apn_profile_info" to listOf("auto_apn", "profile_list"),
        "device_management_info" to listOf("client_list", "known_devices_list"),
        "dhcp_info" to listOf("status", "ip", "mask", "start", "end", "dns_enable", "Fixed_IP_list"),
        "login_info" to listOf("login_status"),
        "firmware_info" to listOf("version_num"),
        "custom_fw_info" to listOf("custom_rules_list"),
        "wlan_mac_filters_info" to listOf("enable", "mode", "allow_list", "deny_list", "currnet_device_mac"),
        "wlan_wps_info" to listOf("wps_status"),
        "account_management_info" to listOf("multi_account", "router_username"),
        "statistics_info" to listOf("tx_byte", "rx_byte", "tx_byte_all", "rx_byte_all"),
        "mss_support_info" to listOf("switch_mode", "current_sim_id", "sole_sim_id", "sim_list")
    )

    fun hasExpectedReadFields(file: String, body: String): Boolean {
        val fields = requiredReadFields[file.removePrefix("json_")] ?: return true
        val json = runCatching { JsonParser.parseString(body) }.getOrNull() ?: return false
        if (!json.isJsonObject) return false
        return fields.all { key ->
            val value = json.asJsonObject.get(key)
            value != null && !value.isJsonNull &&
                if (key.endsWith("_list")) value.isJsonArray && value.asJsonArray.all { it.isJsonObject }
                else value.isJsonPrimitive
        }
    }

    fun encodeCredential(value: String): String = URLEncoder.encode(value, "UTF-8")
        .replace("+", "%20").replace("%21", "!").replace("%27", "'")
        .replace("%28", "(").replace("%29", ")").replace("%7E", "~")

    fun loginSucceeded(httpCode: Int, body: String): Boolean = httpCode == 200 &&
        !isAuthenticationFailure(body) && Regex("(?m)^(?:HTTP/1\\.[01] )?200 OK\\s*$").containsMatchIn(body.trim())

    fun isAuthenticationFailure(body: String): Boolean {
        val text = body.trim()
        if (text.equals("UNAUTHORIZED", true) || text.equals("KICKOFF", true)) return true
        if (Regex("^HTTP/1\\.[01] (401|403)\\b").containsMatchIn(text)) return true
        val jsonText = if (text.startsWith("HTTP/")) text.substringAfter("\r\n\r\n", "") else text
        val json = runCatching { JsonParser.parseString(jsonText) }.getOrNull() ?: return false
        if (!json.isJsonObject) return false
        val loginStatus = json.asJsonObject.get("login_status")
        if (loginStatus?.isJsonPrimitive == true && loginStatus.asString == "0") return true
        return listOf("result", "error", "status", "code", "message").any { key ->
            val value = json.asJsonObject.get(key)
            value?.isJsonPrimitive == true && value.asString.uppercase() in setOf("UNAUTHORIZED", "KICKOFF")
        }
    }
}

class RouterAuthenticationException : IOException("登录已失效，请重新登录")

fun isUncertainWriteFailure(error: Throwable?): Boolean = error is IOException &&
    error !is RouterAuthenticationException && error !is ConnectException &&
    error !is UnknownHostException && error !is NoRouteToHostException

/** Preserve coroutine cancellation instead of turning navigation cancellation into an error. */
suspend inline fun <T> routerCall(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Result.failure(e)
}

fun operationFailureMessage(error: Throwable?, action: String): String = when (error) {
    is RouterAuthenticationException -> error.message.orEmpty()
    is IllegalArgumentException, is IllegalStateException -> error.message ?: "${action}失败"
    is ConnectException, is UnknownHostException, is NoRouteToHostException -> "无法连接路由器"
    is IOException -> "${action}结果未知，请刷新查看"
    else -> "${action}失败"
}
