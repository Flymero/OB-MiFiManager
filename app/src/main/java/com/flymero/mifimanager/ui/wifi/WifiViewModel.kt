package com.flymero.mifimanager.ui.wifi

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.flymero.mifimanager.data.api.operationFailureMessage
import com.flymero.mifimanager.data.model.*
import com.flymero.mifimanager.data.repository.MiFiRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject

data class WifiState(
    val wlanInfo: WlanInfo = WlanInfo(),
    val securityInfo: WlanSecurityInfo = WlanSecurityInfo(),
    val wpsInfo: WpsInfo = WpsInfo(),
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isSaving: Boolean = false,
    val wlanReady: Boolean = false,
    val securityReady: Boolean = false,
    val wpsReady: Boolean = false,
    val error: String? = null,
    val saveResult: String? = null
) {
    val canEditWlan get() = wlanReady && !isSaving && !isRefreshing
    val canEditSecurity get() = securityReady && !isSaving && !isRefreshing
    val canUseWps get() = wlanReady && securityReady && wpsReady && !isSaving && !isRefreshing
    val canCancelWps get() = wlanReady && securityReady && wpsInfo.isMatching() && !isSaving && !isRefreshing
}

@HiltViewModel
class WifiViewModel @Inject constructor(private val repository: MiFiRepository) : ViewModel() {
    private val _state = MutableStateFlow(WifiState())
    val state: StateFlow<WifiState> = _state
    private var wpsPollJob: Job? = null

    init { refresh() }

    fun refresh() {
        if (_state.value.isSaving || _state.value.isRefreshing) return
        _state.value = _state.value.copy(isRefreshing = true)
        viewModelScope.launch {
            loadInfo()
            if (_state.value.wpsInfo.isMatching() && _state.value.wpsReady) startWpsPolling()
        }
    }

    private suspend fun loadInfo() = coroutineScope {
        val wlanRequest = async { repository.getWlanInfo() }
        val securityRequest = async { repository.getWlanSecurityInfo() }
        val wpsRequest = async { repository.getWlanWpsInfo() }
        val wlan = wlanRequest.await()
        val security = securityRequest.await()
        val wps = wpsRequest.await()
        val failed = buildList {
            if (wlan.isFailure) add("WiFi 配置")
            if (security.isFailure) add("安全配置")
            if (wps.isFailure) add("WPS 状态")
        }
        _state.value = _state.value.copy(
            wlanInfo = wlan.getOrDefault(_state.value.wlanInfo),
            securityInfo = security.getOrDefault(_state.value.securityInfo),
            wpsInfo = wps.getOrDefault(_state.value.wpsInfo),
            wlanReady = wlan.isSuccess, securityReady = security.isSuccess, wpsReady = wps.isSuccess,
            isLoading = false, isRefreshing = false,
            error = failed.takeIf { it.isNotEmpty() }?.joinToString("、")?.plus("读取失败，请刷新后操作")
        )
    }

    private fun save(ready: Boolean, label: String, write: suspend () -> Result<ApiResult>, confirmed: ((WifiState) -> Boolean)? = null, wps: Boolean = false) {
        if (_state.value.isSaving || _state.value.isRefreshing) return
        if (!ready) { message("配置尚未读取成功，请刷新后重试"); return }
        _state.value = _state.value.copy(isSaving = true)
        viewModelScope.launch {
            try {
                val result = write()
                if (repository.sessionExpired.value) {
                    message("登录已失效，请重新登录")
                    return@launch
                }
                loadInfo()
                val message = when {
                    result.getOrNull()?.isSuccess != true -> operationFailureMessage(result.exceptionOrNull(), label)
                    confirmed != null && !confirmed(_state.value) -> "$label 已提交，结果待确认，请恢复连接后刷新"
                    else -> "$label 成功"
                }
                _state.value = _state.value.copy(saveResult = message)
                if (wps && (result.getOrNull()?.isSuccess == true || _state.value.wpsInfo.isMatching())) startWpsPolling()
            } finally {
                _state.value = _state.value.copy(isSaving = false)
            }
        }
    }

    fun setWifiEnabled(enabled: Boolean) = save(_state.value.wlanReady, "WiFi 开关设置",
        write = { repository.setWlan(mapOf("wlan_enable" to if (enabled) "1" else "0")) },
        confirmed = { it.wlanReady && (it.wlanInfo.wlanEnable == "1") == enabled })

    fun saveSecurity(ssid: String, password: String, mode: String, ssidBroadcast: Boolean) {
        RouterValidation.wifiSecurityError(_state.value.securityInfo, ssid, password, mode)?.let { message(it); return }
        save(_state.value.securityReady, "WiFi 安全设置", write = {
            repository.saveWifiSecurity(_state.value.securityInfo, ssid.trim(), password, mode, ssidBroadcast)
        }, confirmed = { it.securityReady && it.securityInfo.decodedSsid() == ssid.trim() &&
            it.securityInfo.mode == mode && (mode == "None" || it.securityInfo.currentKey() == password) &&
            (it.securityInfo.ssidBcast == "1") == ssidBroadcast })
    }

    fun saveWlanSettings(apIsolate: Boolean, bandwidthAcs: Boolean, channel: String, bandwidth: String, maxClients: String) {
        val current = _state.value.wlanInfo
        RouterValidation.maxClientsError(current, maxClients)?.let { message(it); return }
        if (!bandwidthAcs) {
            val first = current.firstChannel.toIntOrNull()
            val last = current.lastChannel.toIntOrNull()
            val selected = channel.toIntOrNull()
            if (first == null || last == null || selected == null || selected !in first..last) { message("请选择设备支持的信道"); return }
            if (bandwidth !in listOf("1", "2") || (current.only20m == "1" && bandwidth != "1")) { message("请选择设备支持的带宽"); return }
        }
        save(_state.value.wlanReady, "WiFi 高级设置", write = {
            repository.saveWifiSettings(current, current.wlanEnable == "1", apIsolate, bandwidthAcs, channel, bandwidth, maxClients)
        }, confirmed = { it.wlanReady && it.wlanInfo.maxClients == maxClients &&
            (it.wlanInfo.apIsolate == "1") == apIsolate && (it.wlanInfo.bandwidthAcs == "1") == bandwidthAcs &&
            (bandwidthAcs || (it.wlanInfo.channel == channel && it.wlanInfo.bandwidth == bandwidth)) })
    }

    fun saveWifiAutoOff(enabled: Boolean, minutes: String) {
        val value = if (!enabled) "0" else minutes.toIntOrNull()?.takeIf { it in 10..60 }?.toString()
        if (value == null) { message("请输入 10–60 分钟"); return }
        save(_state.value.wlanReady, "自动关闭设置", write = { repository.saveWifiAutoOff(value) },
            confirmed = { it.wlanReady && it.wlanInfo.wifiSleepTime == value })
    }

    fun startWpsPushButton() = save(_state.value.canUseWps && _state.value.wlanInfo.wlanEnable == "1", "WPS 启动请求", { repository.startWpsPushButton() }, wps = true)

    fun startWpsPin(pin: String) {
        if (!pin.matches(Regex("(?:[0-9]{4}|[0-9]{8})"))) { message("WPS PIN 须为 4 位或 8 位数字"); return }
        save(_state.value.canUseWps && _state.value.wlanInfo.wlanEnable == "1", "WPS PIN 启动请求", { repository.startWpsPin(pin) }, wps = true)
    }

    fun cancelWps() {
        if (!_state.value.canCancelWps) return
        wpsPollJob?.cancel()
        save(_state.value.canCancelWps, "取消 WPS", { repository.cancelWps() },
            confirmed = { it.wpsReady && !it.wpsInfo.isMatching() }, wps = true)
    }

    private fun startWpsPolling() {
        if (wpsPollJob?.isActive == true) return
        wpsPollJob = viewModelScope.launch {
            val completed = withTimeoutOrNull(180_000L) {
              while (true) {
                delay(4000)
                val result = repository.getWlanWpsInfo()
                if (result.isFailure) {
                    _state.value = _state.value.copy(wpsReady = false, error = "WPS 状态读取失败，请刷新确认配对结果")
                    return@withTimeoutOrNull true
                }
                val status = result.getOrThrow()
                _state.value = _state.value.copy(wpsInfo = status, wpsReady = true)
                if (!status.isMatching()) { message("WPS：${status.statusText()}"); return@withTimeoutOrNull true }
              }
            }
            if (completed == null) _state.value = _state.value.copy(wpsReady = false, error = "WPS 等待超时，请刷新确认或取消配对")
        }
    }

    private fun message(value: String) { _state.value = _state.value.copy(saveResult = value) }
    fun clearResult() { _state.value = _state.value.copy(saveResult = null) }
}
