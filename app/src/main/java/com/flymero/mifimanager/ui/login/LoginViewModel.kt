package com.flymero.mifimanager.ui.login

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.flymero.mifimanager.data.local.DataStoreHelper
import com.flymero.mifimanager.data.repository.LoginResult
import com.flymero.mifimanager.data.repository.MiFiRepository
import com.flymero.mifimanager.ui.GlobalMessageBus
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class LoginState(
    val isLoading: Boolean = false,
    val isSuccess: Boolean = false,
    val error: String? = null,
    val username: String = "",
    val password: String = "",
    val rechargeNo: String = "",
    val rememberMe: Boolean = false,
    val autoLoginAttempted: Boolean = false
)

@HiltViewModel
class LoginViewModel @Inject constructor(
    private val repository: MiFiRepository,
    private val dataStore: DataStoreHelper,
    private val messages: GlobalMessageBus
) : ViewModel() {
    // Draft passwords survive configuration changes in memory, never in a saved-state Bundle.
    private val _state = MutableStateFlow(
        LoginState(
            username = dataStore.getSavedUsername(),
            password = dataStore.getSavedPassword(),
            rechargeNo = dataStore.getSavedRechargeNo(),
            rememberMe = dataStore.hasSavedCredentials()
        )
    )
    val state: StateFlow<LoginState> = _state

    private fun edit(transform: (LoginState) -> LoginState) {
        if (!_state.value.isLoading && !_state.value.isSuccess) {
            _state.update { transform(it).copy(error = null) }
        }
    }

    fun updateUsername(value: String) = edit { it.copy(username = value) }
    fun updatePassword(value: String) = edit { it.copy(password = value) }
    fun updateRechargeNo(value: String) = edit { it.copy(rechargeNo = value) }
    fun updateRememberMe(value: Boolean) = edit { it.copy(rememberMe = value) }

    fun submitLogin() {
        val draft = _state.value
        login(draft.username, draft.password, draft.rechargeNo, draft.rememberMe)
    }

    fun login(username: String, password: String, rechargeNo: String = "", remember: Boolean = false) {
        if (_state.value.isLoading || _state.value.isSuccess) return
        if (username.isBlank() || password.isEmpty()) {
            _state.update { it.copy(error = "请输入用户名和密码") }
            return
        }
        // Set synchronously: button and IME events in the same frame cannot launch two jobs.
        _state.update { it.copy(
            username = username.trim(), password = password, rechargeNo = rechargeNo,
            rememberMe = remember, isLoading = true, isSuccess = false, error = null,
            autoLoginAttempted = true
        ) }
        viewModelScope.launch {
            try {
                when (val result = repository.login(username.trim(), password)) {
                    LoginResult.Success -> {
                        dataStore.saveRechargeNo(rechargeNo)
                        if (remember) {
                            if (!dataStore.saveCredentials(username.trim(), password, rechargeNo)) {
                                messages.post("已登录，但无法安全保存密码，下次需手动登录")
                            }
                        } else {
                            dataStore.clearLoginCredentials()
                        }
                        _state.update { it.copy(isLoading = false, isSuccess = true, error = null) }
                    }
                    else -> _state.update { it.copy(
                        isLoading = false, isSuccess = false,
                        error = when (result) {
                            LoginResult.InvalidCredentials -> "账号或密码错误，请重新输入"
                            LoginResult.Unreachable -> "无法连接路由器，请确认已连接随身 WiFi"
                            LoginResult.Timeout -> "连接路由器超时，请稍后重试"
                            LoginResult.InvalidResponse -> "路由器登录响应异常，请重试"
                            LoginResult.Busy -> "登录状态正在更新，请稍后重试"
                            LoginResult.Success -> null
                        }
                    ) }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } finally {
                _state.update { it.copy(isLoading = false) }
            }
        }
    }

    fun autoLogin() {
        if (_state.value.autoLoginAttempted) return
        _state.update { it.copy(autoLoginAttempted = true) }
        if (dataStore.canAutoLogin()) submitLogin()
    }
}
