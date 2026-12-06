package com.flymero.mifimanager.ui.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.flymero.mifimanager.data.model.SmsAuthTerminal
import com.flymero.mifimanager.data.repository.MiFiRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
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
    val isSendingSms: Boolean = false,
    val isVerifyingCode: Boolean = false,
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
    private val sessionGeneration = repository.generation
    private var verificationVersion = 0L
    private var sendJob: Job? = null
    private var verifyJob: Job? = null

    init {
        repository.observeReadFailures(viewModelScope) { failed ->
            if ("*" in failed || "getSmsAuthTerminalList" in failed) {
                cancelVerify()
                _state.value = _state.value.copy(terminals = emptyList(), ready = false, isLoading = false)
            }
        }
        viewModelScope.launch {
            repository.sessionExpired.collect { expired ->
                if (expired) invalidateSession()
            }
        }
        refresh()
    }

    fun refresh() {
        if (!sessionIsCurrent()) { invalidateSession(); return }
        if (_state.value.isRefreshing || _state.value.isSendingSms || _state.value.isVerifyingCode ||
            (_state.value.smsSent && _state.value.ready)) return
        _state.value = _state.value.copy(isRefreshing = true)
        viewModelScope.launch {
          try {
            val result = repository.getSmsAuthTerminalList()
            currentCoroutineContext().ensureActive()
            if (!sessionIsCurrent()) { invalidateSession(); return@launch }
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
        if (!sessionIsCurrent()) { invalidateSession(); return }
        if (!_state.value.ready || _state.value.isRefreshing || mac.isBlank()) return
        val current = _state.value
        if (current.verifyingMac == mac && (current.isSendingSms || current.isVerifyingCode || current.smsSent)) return
        cancelVerify()
        val phone = phoneNum.trim()
        _state.value = _state.value.copy(verifyingMac = mac, verifyingPhone = phone)
        if (phoneNum.isBlank()) {
            return
        }
        val version = verificationVersion
        _state.value = _state.value.copy(isSendingSms = true)
        sendJob = viewModelScope.launch {
            try {
                val result = repository.sendSmsAuth(phone, mac)
                currentCoroutineContext().ensureActive()
                if (!acceptResult(version)) return@launch
                if (result.isSuccess && result.getOrNull()?.isSuccess == true) {
                    _state.value = _state.value.copy(smsSent = true, actionResult = "验证码已发送")
                } else {
                    _state.value = _state.value.copy(
                        actionResult = result.getOrNull()?.message?.ifBlank { "发送失败" } ?: "发送失败"
                    )
                }
            } finally {
                if (version == verificationVersion) _state.value = _state.value.copy(isSendingSms = false)
            }
        }
    }

    fun verifyCode(mac: String, code: String) {
        if (!sessionIsCurrent()) { invalidateSession(); return }
        val current = _state.value
        if (!current.ready || !current.smsSent || current.isSendingSms || current.isVerifyingCode ||
            current.verifyingMac != mac || current.verifyingPhone.isBlank() || code.isBlank()) return
        val version = verificationVersion
        val phoneNum = current.verifyingPhone
        _state.value = current.copy(isVerifyingCode = true, actionResult = null)
        verifyJob = viewModelScope.launch {
            try {
                val result = repository.verifySmsAuth(phoneNum, mac, code.trim())
                currentCoroutineContext().ensureActive()
                if (!acceptResult(version)) return@launch
                if (result.isSuccess && result.getOrNull()?.isSuccess == true) {
                    _state.value = _state.value.copy(
                        smsSent = false,
                        verifyingMac = null,
                        verifyingPhone = "",
                        isVerifyingCode = false,
                        actionResult = result.getOrNull()?.message?.ifBlank { "认证成功" } ?: "认证成功"
                    )
                    delay(1500)
                    if (acceptResult(version)) refresh()
                } else {
                    _state.value = _state.value.copy(
                        actionResult = result.getOrNull()?.message?.ifBlank { "验证失败" } ?: "验证失败"
                    )
                }
            } finally {
                if (version == verificationVersion) _state.value = _state.value.copy(isVerifyingCode = false)
            }
        }
    }

    fun clearResult() {
        _state.value = _state.value.copy(actionResult = null)
    }

    fun cancelVerify() {
        verificationVersion++
        sendJob?.cancel()
        verifyJob?.cancel()
        sendJob = null
        verifyJob = null
        _state.value = _state.value.copy(smsSent = false, verifyingMac = null, verifyingPhone = "",
            isSendingSms = false, isVerifyingCode = false, actionResult = null)
    }

    private fun sessionIsCurrent(): Boolean =
        sessionGeneration == repository.generation && !repository.sessionExpired.value

    private fun acceptResult(version: Long): Boolean {
        if (version != verificationVersion) return false
        if (!sessionIsCurrent()) { invalidateSession(); return false }
        return true
    }

    private fun invalidateSession() {
        cancelVerify()
        _state.value = _state.value.copy(terminals = emptyList(), ready = false, isLoading = false,
            error = "登录已失效，请重新登录")
    }
}
