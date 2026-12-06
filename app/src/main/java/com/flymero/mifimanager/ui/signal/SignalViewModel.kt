package com.flymero.mifimanager.ui.signal

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.flymero.mifimanager.data.model.*
import com.flymero.mifimanager.data.repository.MiFiRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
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

    init {
        repository.observeReadFailures(viewModelScope) { failed ->
            val all = "*" in failed
            var current = _state.value
            if (all || "getEngineeringInfo" in failed) current = current.copy(engineeringInfo = EngineeringInfo())
            if (all || "getStatusInfo" in failed) current = current.copy(statusInfo = StatusInfo(), connectionFresh = false)
            if (all || "getWanPdpContextInfo" in failed) current = current.copy(pdpContext = null,
                networkName = "", connectionFresh = false, localCurrentConnSeconds = 0, localTotalConnSeconds = 0)
            if (all) current = current.copy(isLoading = false)
            _state.value = current
        }
    }

    fun setActive(value: Boolean) {
        if (active == value) return
        active = value
        polling?.cancel(); counter?.cancel()
        if (value) {
            startPolling()
            counter = viewModelScope.launch {
                while (isActive) {
                    delay(1_000)
                    val current = _state.value
                    val fresh = current.connectionFresh && System.nanoTime() - lastConnectionReadNanos < 40_000_000_000L
                    if (fresh && current.pdpContext?.isActive() == true) {
                        _state.value = current.copy(localCurrentConnSeconds = current.localCurrentConnSeconds + 1,
                            localTotalConnSeconds = current.localTotalConnSeconds + 1)
                    } else if (current.connectionFresh && !fresh) {
                        _state.value = current.copy(connectionFresh = false, pdpContext = null,
                            networkName = "", localCurrentConnSeconds = 0, localTotalConnSeconds = 0)
                    }
                }
            }
        }
    }

    private fun startPolling() {
        polling = viewModelScope.launch {
            while (isActive) { read(); delay(15_000) }
        }
    }

    private suspend fun read() = coroutineScope {
        val session = repository.generation
        val dataVersion = repository.localDataVersion
        val engineering = async { repository.getEngineeringInfo() }
        val status = async { repository.getStatusInfo() }
        val connection = async { repository.getWanPdpContextInfo() }
        val eng = engineering.await()
        val statusResult = status.await()
        val pdpResult = connection.await()
        if (session != repository.generation || dataVersion != repository.localDataVersion) return@coroutineScope
        val old = _state.value
        val pdp = pdpResult.getOrNull()?.activeContext()
        val fresh = pdpResult.isSuccess && statusResult.isSuccess
        if (fresh) lastConnectionReadNanos = System.nanoTime()
        _state.value = old.copy(
            engineeringInfo = eng.getOrDefault(EngineeringInfo()),
            statusInfo = statusResult.getOrDefault(StatusInfo()),
            pdpContext = pdp,
            networkName = pdpResult.getOrNull()?.networkName.orEmpty(),
            isLoading = false,
            error = if (eng.isFailure || statusResult.isFailure || pdpResult.isFailure)
                "部分数据读取失败" else null,
            connectionFresh = fresh,
            localCurrentConnSeconds = pdp?.currentConnSeconds?.toLongOrNull() ?: 0,
            localTotalConnSeconds = pdp?.totalConnSeconds?.toLongOrNull() ?: 0
        )
    }
}
