package com.flymero.mifimanager.ui.devices

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.flymero.mifimanager.data.model.DeviceManagementInfo
import com.flymero.mifimanager.data.model.WlanMacFiltersInfo
import com.flymero.mifimanager.data.api.operationFailureMessage
import com.flymero.mifimanager.data.api.isUncertainWriteFailure
import com.flymero.mifimanager.data.repository.MiFiRepository
import com.flymero.mifimanager.ui.GlobalMessageBus
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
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
    private val _state = MutableStateFlow(DevicesState())
    val state: StateFlow<DevicesState> = _state
    private var active = false
    private var polling: Job? = null
    private var request: Job? = null
    private var reading = false

    init {
        repository.observeReadFailures(viewModelScope) { failed ->
            var current = _state.value
            if ("*" in failed || "getDeviceManagementInfo" in failed) current = current.copy(
                deviceInfo = DeviceManagementInfo(), devicesReady = false, isLoading = false)
            if ("*" in failed || "getWlanMacFiltersInfo" in failed) current = current.copy(
                macFiltersInfo = WlanMacFiltersInfo(), macFiltersReady = false)
            _state.value = current
        }
    }

    fun setActive(value: Boolean) {
        if (active == value) return
        active = value
        polling?.cancel()
        if (!value) request?.cancel()
        if (value) { refresh(automatic = true); schedulePolling() }
    }

    private fun schedulePolling() {
        polling?.cancel()
        if (!active) return
        polling = viewModelScope.launch {
            request?.join()
            while (isActive) {
                delay(15_000)
                refresh(automatic = true)
                request?.join()
            }
        }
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
        reading = true
        if (!automatic) polling?.cancel()
        _state.value = _state.value.copy(isRefreshing = !automatic)
        request = viewModelScope.launch {
            try { read() }
            finally {
                reading = false
                _state.value = _state.value.copy(isRefreshing = false)
                if (!automatic) schedulePolling()
            }
        }
    }

    private suspend fun read(): Boolean = coroutineScope {
        val deviceRequest = async { repository.getDeviceManagementInfo() }
        val filtersRequest = async { repository.getWlanMacFiltersInfo() }
        val devices = deviceRequest.await()
        val filters = filtersRequest.await()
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
        viewModelScope.launch {
            val label = if (blocked) "屏蔽设备" else "解除屏蔽"
            try {
                val result = if (blocked) repository.blockDevice(mac) else repository.unblockDevice(mac)
                val accepted = result.getOrNull()?.isSuccess == true || isUncertainWriteFailure(result.exceptionOrNull())
                val deadline = android.os.SystemClock.elapsedRealtime() + 15_000
                val confirmed = if (accepted) withTimeoutOrNull(15_000) {
                    var stable = 0
                    while (true) {
                        repository.foreground.first { it }
                        if (android.os.SystemClock.elapsedRealtime() >= deadline) return@withTimeoutOrNull false
                        val fresh = read()
                        val current = _state.value
                        val client = current.deviceInfo.clientList.firstOrNull { it.mac.equals(mac, true) }
                        val denied = current.macFiltersInfo.denyList.any { it.mac.equals(mac, true) }
                        val matches = if (blocked) client?.status == "2" || (current.macFiltersInfo.isEnabled() && denied)
                            else client?.status != "2" && !denied
                        stable = if (fresh && matches) stable + 1 else 0
                        if (stable >= 2) return@withTimeoutOrNull true
                        delay(700)
                    }
                    @Suppress("UNREACHABLE_CODE") false
                } == true else false
                globalMessageBus.post(when {
                    confirmed -> "$label 已确认生效"
                    accepted -> "$label 结果待确认，请恢复连接后下拉检查"
                    else -> operationFailureMessage(result.exceptionOrNull(), label)
                })
            } finally {
                repository.releaseMutation(token)
                _state.value = _state.value.copy(isActing = false)
                refresh()
            }
        }
    }

    fun showMessage(message: String) { globalMessageBus.post(message) }
    private fun canAct(): Boolean {
        val current = _state.value
        if (current.isActing || reading || repository.mutationBusy) return false
        if (!current.devicesReady || !current.macFiltersReady || current.macFiltersInfo.normalizedCurrentDeviceMac().isBlank()) {
            globalMessageBus.post("设备身份尚未确认，请下拉后重试")
            return false
        }
        return true
    }
    fun clearResult() { _state.value = _state.value.copy(actionResult = null) }
}
