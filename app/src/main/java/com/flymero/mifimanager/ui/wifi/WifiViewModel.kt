package com.flymero.mifimanager.ui.wifi

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.flymero.mifimanager.data.api.operationFailureMessage
import com.flymero.mifimanager.data.model.*
import com.flymero.mifimanager.data.repository.MiFiRepository
import com.flymero.mifimanager.data.repository.OperationPhase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.*
import com.flymero.mifimanager.data.api.isUncertainWriteFailure
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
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
    val canUseWps get() = wlanReady && securityReady && wpsReady && !wpsInfo.isMatching() && !isSaving && !isRefreshing
    val canCancelWps get() = wlanReady && securityReady && wpsInfo.isMatching() && !isSaving && !isRefreshing
}

@HiltViewModel
class WifiViewModel @Inject constructor(private val repository: MiFiRepository) : ViewModel() {
    private val _state = MutableStateFlow((repository.snapshot<WifiState>("wifi") ?: WifiState()).copy(
        isRefreshing = false, isSaving = repository.operations.busy))
    val state: StateFlow<WifiState> = _state
    private var wpsPollJob: Job? = null

    private var pageActive = false
    private var wpsDeadline = repository.snapshot<Long>("wps-deadline") ?: 0L
    private val dataGeneration = repository.generation
    private var stateDataVersion = repository.localDataVersion
    init {
        repository.observeReadFailures(viewModelScope) { failed ->
            val all = "*" in failed
            var current = _state.value
            if (all || "getWlanInfo" in failed) current = current.copy(wlanInfo = WlanInfo(), wlanReady = false)
            if (all || "getWlanSecurityInfo" in failed) current = current.copy(securityInfo = WlanSecurityInfo(), securityReady = false)
            if (all || "getWlanWpsInfo" in failed) current = current.copy(wpsInfo = WpsInfo(), wpsReady = false)
            if (all) {
                stateDataVersion = repository.localDataVersion
                current = current.copy(isLoading = false)
            }
            _state.value = current
        }
        viewModelScope.launch { state.collect { saveSnapshot() } }
        viewModelScope.launch {
            var awaitingResult = repository.operations.state.value.let { it.owner?.startsWith("wifi") == true && it.phase == OperationPhase.Pending }
            repository.operations.state.collect { operation ->
                val wifiOperation = operation.owner?.startsWith("wifi") == true
                if (wifiOperation && operation.phase == OperationPhase.Pending) awaitingResult = true
                val finished = wifiOperation && operation.phase != OperationPhase.Pending && operation.phase != OperationPhase.Idle
                val restored = if (finished) repository.snapshot<WifiState>("wifi") else null
                val result = operation.message?.replace("结果尚未确认", "结果待确认")?.let {
                    if (operation.owner == "wifi-wps" && operation.phase == OperationPhase.Confirmed) it.replace("已确认生效", "已提交") else it
                }
                _state.value = (restored ?: _state.value).copy(
                    isSaving = operation.phase == OperationPhase.Pending,
                    saveResult = _state.value.saveResult ?: result.takeIf { finished && (awaitingResult || operation.phase == OperationPhase.Failed) }
                )
                if (finished) {
                    stateDataVersion = repository.localDataVersion
                    awaitingResult = false
                    wpsDeadline = repository.snapshot<Long>("wps-deadline") ?: wpsDeadline
                    if (pageActive && _state.value.wpsReady && _state.value.wpsInfo.isMatching()) startWpsPolling()
                }
            }
        }
        viewModelScope.launch {
            repository.operations.state.first { it.phase != OperationPhase.Pending }
            if (_state.value.isLoading) refresh()
        }
    }
    fun setActive(value: Boolean) {
        pageActive = value
        if (value && _state.value.wpsReady && _state.value.wpsInfo.isMatching()) startWpsPolling()
    }

    fun refresh() {
        if (_state.value.isSaving || _state.value.isRefreshing || repository.operations.busy) return
        _state.value = _state.value.copy(isRefreshing = true)
        viewModelScope.launch {
            try {
                loadInfo()
                repository.operations.recheck()
                if (_state.value.wpsInfo.isMatching() && _state.value.wpsReady) startWpsPolling()
            } finally { _state.value = _state.value.copy(isRefreshing = false) }
        }
    }

    private fun saveSnapshot() {
        if (stateDataVersion == repository.localDataVersion) {
            repository.saveSnapshot("wifi", _state.value.copy(saveResult = null), dataGeneration)
        }
    }

    private suspend fun loadInfo(): Boolean = coroutineScope {
        val session = repository.generation
        val dataVersion = repository.localDataVersion
        val wlanRequest = async { repository.getWlanInfo() }
        val securityRequest = async { repository.getWlanSecurityInfo() }
        val wpsRequest = async { repository.getWlanWpsInfo() }
        val wlan = wlanRequest.await()
        val security = securityRequest.await()
        val wps = wpsRequest.await()
        if (session != repository.generation || dataVersion != repository.localDataVersion) return@coroutineScope false
        if (wlan.isFailure && security.isFailure && wps.isFailure) repository.invalidateLocalData()
        val failed = buildList {
            if (wlan.isFailure) add("WiFi 配置")
            if (security.isFailure) add("安全配置")
            if (wps.isFailure) add("WPS 状态")
        }
        _state.value = _state.value.copy(
            wlanInfo = wlan.getOrDefault(WlanInfo()),
            securityInfo = security.getOrDefault(WlanSecurityInfo()),
            wpsInfo = wps.getOrDefault(WpsInfo()),
            wlanReady = wlan.isSuccess, securityReady = security.isSuccess, wpsReady = wps.isSuccess,
            isLoading = false,
            error = failed.takeIf { it.isNotEmpty() }?.joinToString("、")?.plus("读取失败，请刷新后操作")
        )
        stateDataVersion = repository.localDataVersion
        saveSnapshot()
        true
    }

    private fun save(ready: Boolean, label: String, write: suspend () -> Result<ApiResult>, confirmed: ((WifiState) -> Boolean)? = null, wps: Boolean = false) {
        if (_state.value.isSaving || _state.value.isRefreshing || repository.operations.busy) return
        if (!ready) { message("配置尚未读取成功，请刷新后重试"); return }
        val token = repository.claimMutation() ?: return
        _state.value = _state.value.copy(isSaving = true, saveResult = null)
        var accepted = false
        var failure: String? = null
        var matches = 0
        repository.operations.start(label, 90_000, owner = if (wps && confirmed == null) "wifi-wps" else "wifi",
            verifyImmediately = true, verificationIntervalMillis = 2_000,
            submit = {
                val result = write()
                accepted = result.getOrNull()?.isSuccess == true || isUncertainWriteFailure(result.exceptionOrNull())
                if (!accepted) failure = operationFailureMessage(result.exceptionOrNull(), label)
                if (wps && accepted) {
                    wpsDeadline = android.os.SystemClock.elapsedRealtime() + 180_000L
                    repository.saveSnapshot("wps-deadline", wpsDeadline, dataGeneration)
                }
                accepted && !repository.sessionExpired.value
            }, verify = {
                val fresh = loadInfo()
                if (confirmed == null) accepted && !repository.sessionExpired.value
                else {
                    matches = if (fresh && confirmed(_state.value)) matches + 1 else 0
                    matches >= 2
                }
            }, onResult = { success, text ->
                repository.releaseMutation(token)
                if (dataGeneration == repository.generation) {
                    val result = when {
                        success && wps && confirmed == null -> "$label 已提交"
                        success -> "$label 已确认生效"
                        accepted -> "$label 结果待确认，请恢复连接后下拉检查"
                        else -> failure ?: text
                    }
                    _state.value = _state.value.copy(isSaving = false, saveResult = result)
                    saveSnapshot()
                }
            })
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
            if (wpsDeadline == 0L) wpsDeadline = android.os.SystemClock.elapsedRealtime() + 180_000L
            repository.saveSnapshot("wps-deadline", wpsDeadline, dataGeneration)
            val remaining = (wpsDeadline - android.os.SystemClock.elapsedRealtime()).coerceIn(1L, 180_000L)
            val completed = withTimeoutOrNull(remaining) {
              while (true) {
                delay(4000)
                repository.foreground.first { it }
                while (!pageActive) delay(250)
                repository.foreground.first { it }
                if (android.os.SystemClock.elapsedRealtime() >= wpsDeadline) return@withTimeoutOrNull false
                val result = repository.getWlanWpsInfo()
                if (result.isFailure) {
                    _state.value = _state.value.copy(wpsInfo = WpsInfo(), wpsReady = false, error = "WPS 状态读取失败")
                    return@withTimeoutOrNull true
                }
                val status = result.getOrThrow()
                _state.value = _state.value.copy(wpsInfo = status, wpsReady = true)
                if (!status.isMatching()) { message("WPS：${status.statusText()}"); return@withTimeoutOrNull true }
              }
            }
            if (completed != true) _state.value = _state.value.copy(wpsInfo = WpsInfo(), wpsReady = false, error = "WPS 等待超时")
        }
    }

    private fun message(value: String) { _state.value = _state.value.copy(saveResult = value) }
    fun clearResult() { _state.value = _state.value.copy(saveResult = null) }
}
