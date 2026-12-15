package com.flymero.mifimanager.ui.wifi

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.flymero.mifimanager.data.api.operationFailureMessage
import com.flymero.mifimanager.data.model.*
import com.flymero.mifimanager.data.repository.MiFiRepository
import com.flymero.mifimanager.data.repository.OperationPhase
import com.flymero.mifimanager.data.repository.OperationStatus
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
    val savingAction: WifiAction? = null,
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

enum class WifiAction(val owner: String, val label: String, val successMessage: String) {
    Enable("wifi-enable", "开启 WiFi", "WiFi已开启"),
    Disable("wifi-disable", "关闭 WiFi", "WiFi已关闭"),
    Security("wifi-security", "保存 WiFi设置", "WiFi设置已保存"),
    Advanced("wifi-advanced", "保存 WiFi设置", "WiFi设置已保存"),
    AutoOff("wifi-auto-off", "保存自动关闭设置", "自动关闭设置已保存"),
    StartWps("wifi-wps-start", "启动 WPS", "WPS请求已发送"),
    CancelWps("wifi-wps-cancel", "取消 WPS", "WPS已取消")
}

private data class WifiOperationFeedback(
    val token: Long,
    val owner: String,
    val phase: OperationPhase = OperationPhase.Pending,
    val message: String? = null,
    val consumed: Boolean = false
)

@HiltViewModel
class WifiViewModel @Inject constructor(private val repository: MiFiRepository) : ViewModel() {
    private val _state = MutableStateFlow((repository.snapshot<WifiState>("wifi") ?: WifiState()).copy(
        isRefreshing = false, isSaving = repository.operations.busy))
    val state: StateFlow<WifiState> = _state
    private var wpsPollJob: Job? = null
    private var subscriptions: Job? = null
    private var refreshJob: Job? = null
    private var displayedResultToken: Long? = null

    private var pageActive = false
    private var wpsDeadline = repository.snapshot<Long>("wps-deadline") ?: 0L
    private val dataGeneration = repository.generation
    private var stateDataVersion = repository.localDataVersion
    init {
        repository.observeReadFailures(viewModelScope) { failed ->
            if (failed.none { it in setOf("*", "getWlanInfo", "getWlanSecurityInfo", "getWlanWpsInfo") }) return@observeReadFailures
            val all = "*" in failed
            var current = _state.value
            if (all || "getWlanInfo" in failed) current = current.copy(wlanInfo = WlanInfo(), wlanReady = false)
            if (all || "getWlanSecurityInfo" in failed) current = current.copy(securityInfo = WlanSecurityInfo(), securityReady = false)
            if (all || "getWlanWpsInfo" in failed) current = current.copy(wpsInfo = WpsInfo(), wpsReady = false)
            if (all) {
                wpsPollJob?.cancel()
                stateDataVersion = repository.localDataVersion
                current = current.copy(isLoading = false, error = "无法连接设备，请检查 WiFi")
            }
            else current = current.copy(error = "部分配置读取失败，请刷新")
            _state.value = current
        }
        viewModelScope.launch { state.collect { saveSnapshot() } }
        viewModelScope.launch {
            repository.operations.state.collect { operation ->
                val wifiOperation = operation.owner?.startsWith("wifi") == true
                val finished = wifiOperation && operation.phase != OperationPhase.Pending && operation.phase != OperationPhase.Idle
                val restored = if (finished) repository.snapshot<WifiState>("wifi") else null
                val feedback = if (finished) operationFeedback(operation) else null
                val result = feedback?.takeIf { !it.consumed && _state.value.saveResult == null }
                if (result != null) displayedResultToken = result.token
                _state.value = (restored ?: _state.value).copy(
                    isSaving = operation.phase == OperationPhase.Pending,
                    savingAction = WifiAction.entries.firstOrNull {
                        operation.phase == OperationPhase.Pending && it.owner == operation.owner
                    },
                    saveResult = _state.value.saveResult ?: result?.message
                )
                if (finished) {
                    stateDataVersion = repository.localDataVersion
                    clearRecoveredError()
                    wpsDeadline = repository.snapshot<Long>("wps-deadline") ?: wpsDeadline
                    if (pageActive && _state.value.wpsReady && _state.value.wpsInfo.isMatching()) startWpsPolling()
                }
            }
        }
        viewModelScope.launch {
            repository.sessionExpired.collect { expired ->
                if (expired) {
                    wpsPollJob?.cancel()
                    _state.value = _state.value.copy(wpsInfo = WpsInfo(), wpsReady = false)
                }
            }
        }
    }
    fun setActive(value: Boolean) {
        if (pageActive == value) return
        pageActive = value
        subscriptions?.cancel()
        if (!value) { wpsPollJob?.cancel(); refreshJob?.cancel() }
        else {
            startSubscriptions()
            if (_state.value.wpsReady && _state.value.wpsInfo.isMatching()) startWpsPolling()
        }
    }

    private fun startSubscriptions() {
        if (!pageActive) return
        subscriptions?.cancel()
        subscriptions = viewModelScope.launch {
            launch {
                repository.observeRead<WlanInfo>("getWlanInfo", null, 30_000).collect { result ->
                    _state.value = _state.value.copy(wlanInfo = result.getOrDefault(WlanInfo()),
                        wlanReady = result.isSuccess, isLoading = false)
                    stateDataVersion = repository.localDataVersion
                    clearRecoveredError()
                }
            }
            launch {
                repository.observeRead<WlanSecurityInfo>("getWlanSecurityInfo", null, 30_000).collect { result ->
                    _state.value = _state.value.copy(securityInfo = result.getOrDefault(WlanSecurityInfo()),
                        securityReady = result.isSuccess, isLoading = false)
                    stateDataVersion = repository.localDataVersion
                    clearRecoveredError()
                }
            }
            launch {
                repository.observeRead<WpsInfo>("getWlanWpsInfo", null, 30_000).collect { result ->
                    _state.value = _state.value.copy(wpsInfo = result.getOrDefault(WpsInfo()), wpsReady = result.isSuccess)
                    stateDataVersion = repository.localDataVersion
                    clearRecoveredError()
                    if (result.getOrNull()?.isMatching() == true && !repository.mutationBusy) startWpsPolling()
                }
            }
        }
    }

    private fun clearRecoveredError() {
        if (_state.value.wlanReady && _state.value.securityReady && _state.value.wpsReady)
            _state.value = _state.value.copy(error = null)
    }

    fun refresh() {
        if (_state.value.isSaving || _state.value.isRefreshing || repository.operations.busy) return
        repository.retryReadsNow()
        wpsPollJob?.cancel()
        _state.value = _state.value.copy(isRefreshing = true)
        refreshJob = viewModelScope.launch {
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

    private fun operationFeedback(operation: OperationStatus): WifiOperationFeedback? {
        if (dataGeneration != repository.generation) return null
        val saved = repository.snapshot<WifiOperationFeedback>("wifi-feedback")
            ?.takeIf { it.owner == operation.owner } ?: return null
        if (saved.phase == operation.phase) return saved
        val text = if (operation.phase == OperationPhase.Confirmed) {
            WifiAction.entries.firstOrNull { it.owner == operation.owner }?.successMessage ?: "操作成功"
        } else "结果未知，请刷新查看"
        // A later manual read can turn an unknown result into a newly confirmed result.
        return saved.copy(phase = operation.phase, message = text, consumed = false).also {
            repository.saveSnapshot("wifi-feedback", it, dataGeneration)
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

    private suspend fun readTarget(action: WifiAction): Boolean {
        val version = repository.localDataVersion
        val result: Result<*> = when (action) {
            WifiAction.Security -> repository.getWlanSecurityInfo().also {
                if (version == repository.localDataVersion) _state.value = _state.value.copy(
                    securityInfo = it.getOrDefault(WlanSecurityInfo()), securityReady = it.isSuccess)
            }
            WifiAction.StartWps, WifiAction.CancelWps -> repository.getWlanWpsInfo().also {
                if (version == repository.localDataVersion) _state.value = _state.value.copy(
                    wpsInfo = it.getOrDefault(WpsInfo()), wpsReady = it.isSuccess)
            }
            else -> repository.getWlanInfo().also {
                if (version == repository.localDataVersion) _state.value = _state.value.copy(
                    wlanInfo = it.getOrDefault(WlanInfo()), wlanReady = it.isSuccess)
            }
        }
        if (version != repository.localDataVersion || dataGeneration != repository.generation) return false
        stateDataVersion = version
        saveSnapshot()
        return result.isSuccess
    }

    private fun save(ready: Boolean, action: WifiAction, write: suspend () -> Result<ApiResult>, confirmed: ((WifiState) -> Boolean)? = null) {
        if (_state.value.isSaving || _state.value.isRefreshing || repository.operations.busy) return
        if (!ready) { message("请刷新后重试"); return }
        val token = repository.claimMutation() ?: return
        wpsPollJob?.cancel()
        displayedResultToken = null
        repository.saveSnapshot("wifi-feedback", WifiOperationFeedback(token, action.owner), dataGeneration)
        _state.value = _state.value.copy(isSaving = true, savingAction = action, saveResult = null)
        var accepted = false
        var submitted = false
        var failure: String? = null
        var matches = 0
        val previousWpsStatus = _state.value.wpsInfo.wpsStatus
        repository.operations.start(action.label, if (action in listOf(WifiAction.Enable, WifiAction.Disable, WifiAction.Security)) 90_000 else 15_000, owner = action.owner,
            verifyImmediately = true,
            submit = {
                val result = write()
                submitted = result.getOrNull()?.isSuccess == true
                accepted = submitted || isUncertainWriteFailure(result.exceptionOrNull())
                if (!accepted) failure = operationFailureMessage(result.exceptionOrNull(), action.label)
                if (action == WifiAction.StartWps && accepted) {
                    wpsDeadline = repository.readClock() + 180_000L
                    repository.saveSnapshot("wps-deadline", wpsDeadline, dataGeneration)
                }
                accepted && !repository.sessionExpired.value
            }, verify = {
                val fresh = readTarget(action)
                if (confirmed == null) {
                    val observedWpsStart = fresh && _state.value.wpsReady &&
                        (_state.value.wpsInfo.isMatching() || (_state.value.wpsInfo.wpsStatus == "2" && previousWpsStatus != "2"))
                    (submitted || observedWpsStart) && !repository.sessionExpired.value
                }
                else {
                    matches = if (fresh && confirmed(_state.value)) matches + 1 else 0
                    matches >= 2
                }
            }, onResult = { success, _ ->
                repository.releaseMutation(token)
                if (dataGeneration == repository.generation) {
                    val result = when {
                        success -> action.successMessage
                        accepted && action == WifiAction.StartWps -> "WPS结果未知，请刷新查看"
                        accepted -> "结果未知，请刷新查看"
                        else -> failure ?: "${action.label}失败"
                    }
                    repository.saveSnapshot("wifi-feedback", WifiOperationFeedback(token, action.owner,
                        if (success) OperationPhase.Confirmed else OperationPhase.Failed, result), dataGeneration)
                    if (success && action == WifiAction.CancelWps) {
                        wpsDeadline = 0L
                        repository.saveSnapshot("wps-deadline", 0L, dataGeneration)
                    }
                    // The shared-operation collector is the only publisher, including after page recreation.
                    _state.value = _state.value.copy(isSaving = false, savingAction = null)
                    saveSnapshot()
                }
            })
    }

    fun setWifiEnabled(enabled: Boolean) = save(_state.value.wlanReady, if (enabled) WifiAction.Enable else WifiAction.Disable,
        write = { repository.setWlan(mapOf("wlan_enable" to if (enabled) "1" else "0")) },
        confirmed = { it.wlanReady && (it.wlanInfo.wlanEnable == "1") == enabled })

    fun saveSecurity(ssid: String, password: String, mode: String, ssidBroadcast: Boolean) {
        RouterValidation.wifiSecurityError(_state.value.securityInfo, ssid, password, mode)?.let { message(it); return }
        save(_state.value.securityReady, WifiAction.Security, write = {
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
        save(_state.value.wlanReady, WifiAction.Advanced, write = {
            repository.saveWifiSettings(current, current.wlanEnable == "1", apIsolate, bandwidthAcs, channel, bandwidth, maxClients)
        }, confirmed = { it.wlanReady && it.wlanInfo.maxClients == maxClients &&
            (it.wlanInfo.apIsolate == "1") == apIsolate && (it.wlanInfo.bandwidthAcs == "1") == bandwidthAcs &&
            (bandwidthAcs || (it.wlanInfo.channel == channel && it.wlanInfo.bandwidth == bandwidth)) })
    }

    fun saveWifiAutoOff(enabled: Boolean, minutes: String) {
        val value = if (!enabled) "0" else minutes.toIntOrNull()?.takeIf { it in 10..60 }?.toString()
        if (value == null) { message("请输入 10–60 分钟"); return }
        save(_state.value.wlanReady, WifiAction.AutoOff, write = { repository.saveWifiAutoOff(value) },
            confirmed = { it.wlanReady && it.wlanInfo.wifiSleepTime == value })
    }

    fun startWpsPushButton() = save(_state.value.canUseWps && _state.value.wlanInfo.wlanEnable == "1", WifiAction.StartWps, { repository.startWpsPushButton() })

    fun startWpsPin(pin: String) {
        if (!pin.matches(Regex("(?:[0-9]{4}|[0-9]{8})"))) { message("WPS PIN 须为 4 位或 8 位数字"); return }
        save(_state.value.canUseWps && _state.value.wlanInfo.wlanEnable == "1", WifiAction.StartWps, { repository.startWpsPin(pin) })
    }

    fun cancelWps() {
        if (!_state.value.canCancelWps) return
        wpsPollJob?.cancel()
        save(_state.value.canCancelWps, WifiAction.CancelWps, { repository.cancelWps() },
            confirmed = { it.wpsReady && !it.wpsInfo.isMatching() })
    }

    private fun startWpsPolling() {
        if (wpsPollJob?.isActive == true || !pageActive || dataGeneration != repository.generation || repository.sessionExpired.value) return
        val dataVersion = repository.localDataVersion
        wpsPollJob = viewModelScope.launch {
            if (wpsDeadline == 0L) wpsDeadline = repository.readClock() + 180_000L
            repository.saveSnapshot("wps-deadline", wpsDeadline, dataGeneration)
            val remaining = (wpsDeadline - repository.readClock()).coerceIn(1L, 180_000L)
            val completed = withTimeoutOrNull(remaining) {
              while (true) {
                delay(4000)
                repository.foreground.first { it }
                if (!canReportWps(dataVersion) || repository.mutationBusy) return@withTimeoutOrNull true
                if (repository.readClock() >= wpsDeadline) return@withTimeoutOrNull false
                val result = repository.getWlanWpsInfo()
                currentCoroutineContext().ensureActive()
                repository.foreground.first { it }
                if (!canReportWps(dataVersion) || repository.mutationBusy) return@withTimeoutOrNull true
                if (result.isFailure) {
                    reportWpsError("WPS状态读取失败，请刷新")
                    return@withTimeoutOrNull true
                }
                val status = result.getOrThrow()
                _state.value = _state.value.copy(wpsInfo = status, wpsReady = true, error = null)
                if (!status.isMatching()) {
                    wpsDeadline = 0L
                    repository.saveSnapshot("wps-deadline", 0L, dataGeneration)
                    message(when (status.wpsStatus) {
                        "0" -> "WPS不可用"
                        "2" -> "WPS配对成功"
                        "3" -> "WPS配对失败"
                        "4" -> "WPS已中断"
                        "5" -> "WPS PIN错误"
                        else -> "WPS状态未知，请刷新"
                    })
                    return@withTimeoutOrNull true
                }
              }
            }
            if (completed != true) {
                repository.foreground.first { it }
                if (canReportWps(dataVersion)) reportWpsError("WPS等待超时，请重试")
            }
        }
    }

    private fun canReportWps(dataVersion: Long): Boolean = pageActive &&
        dataGeneration == repository.generation && dataVersion == repository.localDataVersion &&
        !repository.sessionExpired.value

    private fun reportWpsError(text: String) {
        _state.value = _state.value.copy(wpsInfo = WpsInfo(), wpsReady = false, error = text)
        message(text)
    }

    private fun consumeOperationFeedback() {
        val token = displayedResultToken ?: return
        repository.snapshot<WifiOperationFeedback>("wifi-feedback")?.takeIf { it.token == token }?.let {
            repository.saveSnapshot("wifi-feedback", it.copy(consumed = true), dataGeneration)
        }
        displayedResultToken = null
    }

    private fun message(value: String) {
        consumeOperationFeedback()
        _state.value = _state.value.copy(saveResult = value)
    }

    fun clearResult() {
        consumeOperationFeedback()
        _state.value = _state.value.copy(saveResult = null)
    }
}
