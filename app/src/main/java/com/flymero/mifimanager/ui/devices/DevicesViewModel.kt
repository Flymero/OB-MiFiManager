package com.flymero.mifimanager.ui.devices

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.flymero.mifimanager.data.model.DeviceManagementInfo
import com.flymero.mifimanager.data.model.WlanMacFiltersInfo
import com.flymero.mifimanager.data.api.operationFailureMessage
import com.flymero.mifimanager.data.repository.MiFiRepository
import com.flymero.mifimanager.ui.GlobalMessageBus
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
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

    init { refresh() }

    fun refresh() {
        if (_state.value.isRefreshing) return
        _state.value = _state.value.copy(isRefreshing = true)
        viewModelScope.launch {
            val deviceResult = async { repository.getDeviceManagementInfo() }
            val macFiltersResult = async { repository.getWlanMacFiltersInfo() }
            val devices = deviceResult.await()
            val filters = macFiltersResult.await()
            _state.value = _state.value.copy(
                deviceInfo = devices.getOrDefault(_state.value.deviceInfo),
                macFiltersInfo = filters.getOrDefault(_state.value.macFiltersInfo),
                devicesReady = devices.isSuccess,
                macFiltersReady = filters.isSuccess,
                isLoading = false, isRefreshing = false,
                error = if (devices.isFailure || filters.isFailure) "设备或过滤信息读取失败，当前显示上次结果，请刷新后操作" else null
            )
        }
    }

    fun blockDevice(mac: String) {
        if (!canAct()) return
        val normalizedMac = mac.trim().replace('-', ':').uppercase()
        if (normalizedMac == _state.value.macFiltersInfo.normalizedCurrentDeviceMac()) {
            globalMessageBus.post("不能屏蔽当前设备")
            return
        }
        _state.value = _state.value.copy(isActing = true)
        viewModelScope.launch {
            val result = repository.blockDevice(mac)
            globalMessageBus.post(if (result.getOrNull()?.isSuccess == true) "屏蔽请求已提交，正在刷新" else operationFailureMessage(result.exceptionOrNull(), "屏蔽设备"))
            _state.value = _state.value.copy(isActing = false)
            refresh()
        }
    }

    fun unblockDevice(mac: String) {
        if (!canAct()) return
        _state.value = _state.value.copy(isActing = true)
        viewModelScope.launch {
            val result = repository.unblockDevice(mac)
            globalMessageBus.post(if (result.getOrNull()?.isSuccess == true) "解除屏蔽请求已提交，正在刷新" else operationFailureMessage(result.exceptionOrNull(), "解除屏蔽"))
            _state.value = _state.value.copy(isActing = false)
            refresh()
        }
    }

    fun showMessage(message: String) {
        globalMessageBus.post(message)
    }

    private fun canAct(): Boolean {
        val current = _state.value
        if (current.isActing || current.isRefreshing) return false
        if (!current.devicesReady || !current.macFiltersReady || current.macFiltersInfo.normalizedCurrentDeviceMac().isBlank()) {
            globalMessageBus.post("设备身份尚未确认，请刷新后重试")
            return false
        }
        return true
    }

    fun clearResult() {
        _state.value = _state.value.copy(actionResult = null)
    }
}
