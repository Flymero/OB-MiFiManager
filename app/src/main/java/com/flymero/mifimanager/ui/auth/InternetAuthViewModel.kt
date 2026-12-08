package com.flymero.mifimanager.ui.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.flymero.mifimanager.data.api.RouterAuthenticationException
import com.flymero.mifimanager.data.model.SmsAuthResult
import com.flymero.mifimanager.data.model.SmsAuthTerminal
import com.flymero.mifimanager.data.repository.MiFiRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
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
    private var subscription: Job? = null
    private var refreshJob: Job? = null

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
    }

    fun setActive(active: Boolean) {
        subscription?.cancel()
        if (!active) { refreshJob?.cancel(); return }
        subscription = viewModelScope.launch {
            updateTerminals(repository.getSmsAuthTerminalList(maxAge = 15_000))
        }
    }

    private fun updateTerminals(result: Result<com.flymero.mifimanager.data.model.SmsAuthTerminalList>) {
        if (!sessionIsCurrent()) { invalidateSession(); return }
        _state.value = _state.value.copy(terminals = result.getOrNull()?.terminalList.orEmpty(),
            isLoading = false, ready = result.isSuccess, error = if (result.isSuccess) null else "上网认证不可用")
    }

    fun refresh() {
        if (!sessionIsCurrent()) { invalidateSession(); return }
        if (_state.value.isRefreshing || _state.value.isSendingSms || _state.value.isVerifyingCode ||
            (_state.value.smsSent && _state.value.ready)) return
        repository.retryReadsNow()
        _state.value = _state.value.copy(isRefreshing = true)
        refreshJob = viewModelScope.launch {
            try { updateTerminals(repository.getSmsAuthTerminalList()) }
            finally { _state.value = _state.value.copy(isRefreshing = false) }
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
                        actionResult = smsFailureMessage(result, "发送失败")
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
                        actionResult = "认证成功"
                    )
                    updateTerminals(repository.getSmsAuthTerminalList())
                    if (_state.value.terminals.none { it.terminalMac.equals(mac, true) && it.isAuthenticated() }) {
                        delay(2_000)
                        if (acceptResult(version)) updateTerminals(repository.getSmsAuthTerminalList())
                    }
                } else {
                    _state.value = _state.value.copy(
                        actionResult = smsFailureMessage(result, "验证失败")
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

    private fun smsFailureMessage(result: Result<SmsAuthResult>, fallback: String): String {
        when (result.exceptionOrNull()) {
            is RouterAuthenticationException -> return "登录失效，请重新登录"
            is SocketTimeoutException -> return "连接超时，请重试"
            is ConnectException, is UnknownHostException, is NoRouteToHostException -> return "无法连接，请检查 WiFi"
            is IOException -> return "连接中断，请重试"
        }
        val detail = result.getOrNull()?.message.orEmpty()
        fun containsAny(vararg reasons: String) = reasons.any { detail.contains(it, ignoreCase = true) }
        return when {
            containsAny("频繁", "too many", "rate limit") -> "操作频繁，请稍后"
            containsAny("验证码过期", "验证码已过期", "验证码失效", "code expired", "expired code") -> "验证码已过期，请重发"
            containsAny("验证码错误", "验证码不正确", "验证码无效", "incorrect code", "invalid code", "code mismatch") -> "验证码错误，请重输"
            containsAny("手机号错误", "手机号无效", "手机号码错误", "手机号码无效", "invalid phone") -> "手机号无效"
            containsAny("余额不足", "欠费", "insufficient balance") -> "余额不足，请充值"
            containsAny("超时", "timeout", "timed out") -> "连接超时，请重试"
            else -> fallback
        }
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
            error = "登录失效，请重新登录")
    }
}
