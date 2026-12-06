package com.flymero.mifimanager.ui.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.flymero.mifimanager.data.model.SmsAuthTerminal
import com.flymero.mifimanager.data.repository.MiFiRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

data class InternetAuthState(
    val terminals: List<SmsAuthTerminal> = emptyList(),
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val ready: Boolean = false,
    val error: String? = null,
    val actionResult: String? = null,
    val smsSent: Boolean = false,
    val verifyingMac: String? = null,
    val verifyingPhone: String = ""
)

@HiltViewModel
class InternetAuthViewModel @Inject constructor(
    private val repository: MiFiRepository
) : ViewModel() {

    private val _state = MutableStateFlow(InternetAuthState())
    val state: StateFlow<InternetAuthState> = _state

    init {
        repository.observeReadFailures(viewModelScope) { failed ->
            if ("*" in failed || "getSmsAuthTerminalList" in failed) _state.value = _state.value.copy(
                terminals = emptyList(), ready = false, isLoading = false)
        }
        refresh()
    }

    fun refresh() {
        if (_state.value.isRefreshing || (_state.value.smsSent && _state.value.ready)) return
        _state.value = _state.value.copy(isRefreshing = true)
        viewModelScope.launch {
          try {
            val result = repository.getSmsAuthTerminalList()
            if (result.isSuccess) {
                _state.value = _state.value.copy(
                    terminals = result.getOrNull()?.terminalList ?: emptyList(),
                    isLoading = false,
                    ready = true,
                    error = null
                )
            } else {
                _state.value = _state.value.copy(
                    isLoading = false,
                    terminals = emptyList(), ready = false,
                    error = "上网认证功能不可用"
                )
            }
          } finally { _state.value = _state.value.copy(isRefreshing = false) }
        }
    }

    fun sendSms(phoneNum: String, mac: String) {
        if (!_state.value.ready) return
        if (phoneNum.isBlank()) {
            _state.value = _state.value.copy(verifyingMac = mac, verifyingPhone = "", smsSent = false)
            return
        }
        viewModelScope.launch {
            val result = repository.sendSmsAuth(phoneNum, mac)
            if (result.isSuccess && result.getOrNull()?.isSuccess == true) {
                _state.value = _state.value.copy(
                    smsSent = true,
                    verifyingMac = mac,
                    verifyingPhone = phoneNum,
                    actionResult = "验证码已发送"
                )
            } else {
                _state.value = _state.value.copy(
                    actionResult = result.getOrNull()?.message?.ifBlank { "发送失败" } ?: "发送失败"
                )
            }
        }
    }

    fun verifyCode(mac: String, code: String) {
        if (!_state.value.ready || !_state.value.smsSent || _state.value.verifyingMac != mac || _state.value.verifyingPhone.isBlank()) return
        viewModelScope.launch {
            val phoneNum = _state.value.verifyingPhone
            val result = repository.verifySmsAuth(phoneNum, mac, code)
            if (result.isSuccess && result.getOrNull()?.isSuccess == true) {
                _state.value = _state.value.copy(
                    smsSent = false,
                    verifyingMac = null,
                    actionResult = result.getOrNull()?.message?.ifBlank { "认证成功" } ?: "认证成功"
                )
                delay(1500)
                refresh()
            } else {
                _state.value = _state.value.copy(
                    actionResult = result.getOrNull()?.message?.ifBlank { "验证失败" } ?: "验证失败"
                )
            }
        }
    }

    fun clearResult() {
        _state.value = _state.value.copy(actionResult = null)
    }

    fun cancelVerify() {
        _state.value = _state.value.copy(smsSent = false, verifyingMac = null, verifyingPhone = "")
    }
}
