package com.flymero.mifimanager.ui.signal

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.flymero.mifimanager.data.model.*
import com.flymero.mifimanager.data.repository.MiFiRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SignalState(
    val engineeringInfo: EngineeringInfo = EngineeringInfo(),
    val statusInfo: StatusInfo = StatusInfo(),
    val pdpContext: PdpContext? = null,
    val networkName: String = "",
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val error: String? = null,
    val connectionFresh: Boolean = false,
    val localCurrentConnSeconds: Long = 0,
    val localTotalConnSeconds: Long = 0
)

@HiltViewModel
class SignalViewModel @Inject constructor(private val repository: MiFiRepository) : ViewModel() {
    private val _state = MutableStateFlow(SignalState())
    val state: StateFlow<SignalState> = _state
    private var lastConnectionReadNanos = 0L

    private var active = false
    private var polling: Job? = null
    private var counter: Job? = null
    private var manual: Job? = null

    fun setActive(value: Boolean) {
        if (active == value) return
        active = value
        polling?.cancel(); counter?.cancel()
        if (value) {
            if (manual?.isActive != true) startPolling()
            counter = viewModelScope.launch {
                while (isActive) {
                    delay(1_000)
                    val current = _state.value
                    val fresh = current.connectionFresh && System.nanoTime() - lastConnectionReadNanos < 40_000_000_000L
                    if (fresh && current.pdpContext?.isActive() == true) {
                        _state.value = current.copy(localCurrentConnSeconds = current.localCurrentConnSeconds + 1,
                            localTotalConnSeconds = current.localTotalConnSeconds + 1)
                    } else if (current.connectionFresh && !fresh) {
                        _state.value = current.copy(connectionFresh = false, error = "数据更新超时，当前显示上次读取结果")
                    }
                }
            }
        }
    }

    private fun startPolling(immediate: Boolean = true) {
        polling = viewModelScope.launch {
            if (!immediate) delay(15_000)
            while (isActive) { read(); delay(15_000) }
        }
    }

    fun refresh() {
        if (manual?.isActive == true) return
        polling?.cancel()
        _state.value = _state.value.copy(isRefreshing = true)
        manual = viewModelScope.launch {
            try { read() }
            finally {
                _state.value = _state.value.copy(isRefreshing = false)
                if (active) startPolling(immediate = false)
            }
        }
    }

    private suspend fun read() = coroutineScope {
        val engineering = async { repository.getEngineeringInfo() }
        val status = async { repository.getStatusInfo() }
        val connection = async { repository.getWanPdpContextInfo() }
        val eng = engineering.await()
        val statusResult = status.await()
        val pdpResult = connection.await()
        val old = _state.value
        val pdp = if (pdpResult.isSuccess) pdpResult.getOrNull()?.activeContext() else old.pdpContext
        val fresh = pdpResult.isSuccess && statusResult.isSuccess
        if (fresh) lastConnectionReadNanos = System.nanoTime()
        _state.value = old.copy(
            engineeringInfo = eng.getOrDefault(old.engineeringInfo),
            statusInfo = statusResult.getOrDefault(old.statusInfo),
            pdpContext = pdp,
            networkName = pdpResult.getOrNull()?.networkName ?: old.networkName,
            isLoading = false,
            error = if (eng.isFailure || statusResult.isFailure || pdpResult.isFailure)
                "部分数据读取失败，当前显示上次读取结果" else null,
            connectionFresh = fresh,
            localCurrentConnSeconds = if (pdpResult.isSuccess) pdp?.currentConnSeconds?.toLongOrNull() ?: 0 else old.localCurrentConnSeconds,
            localTotalConnSeconds = if (pdpResult.isSuccess) pdp?.totalConnSeconds?.toLongOrNull() ?: 0 else old.localTotalConnSeconds
        )
    }
}
