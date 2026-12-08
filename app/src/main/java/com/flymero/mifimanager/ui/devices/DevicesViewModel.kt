package com.flymero.mifimanager.ui.devices

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.flymero.mifimanager.data.model.DeviceManagementInfo
import com.flymero.mifimanager.data.model.WlanMacFiltersInfo
import com.flymero.mifimanager.data.api.operationFailureMessage
import com.flymero.mifimanager.data.api.isUncertainWriteFailure
import com.flymero.mifimanager.data.repository.MiFiRepository
import com.flymero.mifimanager.data.repository.OperationPhase
import com.flymero.mifimanager.ui.GlobalMessageBus
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

data class DevicesState(
    val deviceInfo: DeviceManagementInfo = DeviceManagementInfo(),
    val macFiltersInfo: WlanMacFiltersInfo = WlanMacFiltersInfo(),
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isActing: Boolean = false,
    val devicesReady: Boolean = false,
    val macFiltersReady: Boolean = false,
    val error: String? = null,
    val actionResult: String? = null
)

@HiltViewModel
class DevicesViewModel @Inject constructor(
    private val repository: MiFiRepository,
    private val globalMessageBus: GlobalMessageBus
) : ViewModel() {
    private val _state = MutableStateFlow(DevicesState(isActing = repository.operations.state.value.let {
        it.owner == "devices" && it.phase == OperationPhase.Pending
    }))
    val state: StateFlow<DevicesState> = _state
    private var active = false
    private var detailVisible = false
    private var polling: Job? = null
    private var request: Job? = null
    private var reading = false

    init {
        repository.observeReadFailures(viewModelScope) { failed ->
            if (failed.none { it in setOf("*", "getDeviceManagementInfo", "getWlanMacFiltersInfo") }) return@observeReadFailures
            var current = _state.value
            if ("*" in failed || "getDeviceManagementInfo" in failed) current = current.copy(
                deviceInfo = DeviceManagementInfo(), devicesReady = false, isLoading = false)
            if ("*" in failed || "getWlanMacFiltersInfo" in failed) current = current.copy(
                macFiltersInfo = WlanMacFiltersInfo(), macFiltersReady = false)
            _state.value = current.copy(error = "设备或过滤信息读取失败")
        }
        viewModelScope.launch {
            repository.operations.state.collect { operation ->
                val wasActing = _state.value.isActing
                val pending = operation.owner == "devices" && operation.phase == OperationPhase.Pending
                _state.value = _state.value.copy(isActing = pending)
                if (wasActing && !pending && active) {
                    schedulePolling()
                }
            }
        }
    }

    fun setActive(value: Boolean, detail: Boolean = false) {
        if (active == value && detailVisible == detail) return
        detailVisible = detail
        active = value
        polling?.cancel()
        if (!value) request?.cancel()
        if (value) schedulePolling()
    }

    private fun schedulePolling() {
        polling?.cancel()
        if (!active) return
        polling = viewModelScope.launch {
            launch {
                repository.observeRead<DeviceManagementInfo>("getDeviceManagementInfo", 15_000).collect { result ->
                    _state.value = _state.value.copy(deviceInfo = result.getOrDefault(DeviceManagementInfo()),
                        devicesReady = result.isSuccess, isLoading = false)
                    clearRecoveredError()
                }
            }
            if (!detailVisible) launch {
                repository.observeRead<WlanMacFiltersInfo>("getWlanMacFiltersInfo", 60_000).collect { result ->
                    _state.value = _state.value.copy(macFiltersInfo = result.getOrDefault(WlanMacFiltersInfo()),
                        macFiltersReady = result.isSuccess)
                    clearRecoveredError()
                }
            }
        }
    }

    private fun clearRecoveredError() {
        if (_state.value.devicesReady && _state.value.macFiltersReady) _state.value = _state.value.copy(error = null)
    }

    fun refresh(automatic: Boolean = false) {
        if (_state.value.isActing || repository.mutationBusy || _state.value.isRefreshing) return
        if (reading) {
            if (!automatic) {
                val inFlight = request
                polling?.cancel()
                _state.value = _state.value.copy(isRefreshing = true)
                viewModelScope.launch {
                    try { inFlight?.join() }
                    finally { _state.value = _state.value.copy(isRefreshing = false); schedulePolling() }
                }
            }
            return
        }
        if (!automatic) repository.retryReadsNow()
        reading = true
        _state.value = _state.value.copy(isRefreshing = !automatic)
        request = viewModelScope.launch {
            try { read() }
            finally {
                reading = false
                _state.value = _state.value.copy(isRefreshing = false)
            }
        }
    }

    private suspend fun read(): Boolean = coroutineScope {
        val session = repository.generation
        val dataVersion = repository.localDataVersion
        val deviceRequest = async { repository.getDeviceManagementInfo() }
        val filtersRequest = async { repository.getWlanMacFiltersInfo() }
        val devices = deviceRequest.await()
        val filters = filtersRequest.await()
        if (session != repository.generation || dataVersion != repository.localDataVersion) return@coroutineScope false
        if (devices.isFailure && filters.isFailure) repository.invalidateLocalData()
        _state.value = _state.value.copy(
            deviceInfo = devices.getOrDefault(DeviceManagementInfo()),
            macFiltersInfo = filters.getOrDefault(WlanMacFiltersInfo()),
            devicesReady = devices.isSuccess,
            macFiltersReady = filters.isSuccess,
            isLoading = false,
            error = if (devices.isFailure || filters.isFailure)
                "设备或过滤信息读取失败" else null
        )
        devices.isSuccess && filters.isSuccess
    }

    fun blockDevice(mac: String) = changeDevice(mac, blocked = true)
    fun unblockDevice(mac: String) = changeDevice(mac, blocked = false)

    private fun changeDevice(mac: String, blocked: Boolean) {
        if (!canAct()) return
        val normalized = mac.trim().replace('-', ':').uppercase()
        if (blocked && normalized == _state.value.macFiltersInfo.normalizedCurrentDeviceMac()) {
            globalMessageBus.post("不能屏蔽当前设备"); return
        }
        val token = repository.claimMutation() ?: return
        _state.value = _state.value.copy(isActing = true)
        polling?.cancel()
        val session = repository.generation
        val label = if (blocked) "屏蔽设备" else "解除屏蔽"
        var accepted = false
        var failure: String? = null
        var stable = 0
        repository.operations.start(label, 15_000, owner = "devices",
            verifyImmediately = true, verificationIntervalMillis = 1_000,
            submit = {
                val result = if (blocked) repository.blockDevice(mac) else repository.unblockDevice(mac)
                accepted = result.getOrNull()?.isSuccess == true || isUncertainWriteFailure(result.exceptionOrNull())
                if (!accepted) failure = operationFailureMessage(result.exceptionOrNull(), label)
                accepted && !repository.sessionExpired.value
            }, verify = {
                val fresh = read()
                val current = _state.value
                val client = current.deviceInfo.clientList.firstOrNull { it.mac.equals(mac, true) }
                val denied = current.macFiltersInfo.denyList.any { it.mac.equals(mac, true) }
                val matches = if (blocked) client?.status == "2" || (current.macFiltersInfo.isEnabled() && denied)
                    else client?.status != "2" && !denied
                stable = if (fresh && matches) stable + 1 else 0
                stable >= 2
            }, onResult = { confirmed, text ->
                repository.releaseMutation(token)
                if (session == repository.generation) globalMessageBus.post(when {
                    confirmed -> if (blocked) "设备已屏蔽" else "已解除屏蔽"
                    accepted -> "${label}结果未知，请刷新查看"
                    else -> failure ?: text
                })
            })
    }

    fun showMessage(message: String) { globalMessageBus.post(message) }
    private fun canAct(): Boolean {
        val current = _state.value
        if (current.isActing || reading || repository.mutationBusy) return false
        if (!current.devicesReady || !current.macFiltersReady || current.macFiltersInfo.normalizedCurrentDeviceMac().isBlank()) {
            globalMessageBus.post("无法识别设备，请刷新")
            return false
        }
        return true
    }
    fun clearResult() { _state.value = _state.value.copy(actionResult = null) }
}
