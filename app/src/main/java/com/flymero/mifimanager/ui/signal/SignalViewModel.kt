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
    private var lastConnectionReadAt = 0L

    private var active = false
    private var polling: Job? = null
    private var counter: Job? = null
    private val failedReads = mutableSetOf<String>()

    private fun recordRead(key: String, success: Boolean) {
        if (success) failedReads -= key else failedReads += key
        _state.value = _state.value.copy(error = if (failedReads.isEmpty()) null else "部分数据读取失败")
    }

    init {
        repository.observeReadFailures(viewModelScope) { failed ->
            if (failed.none { it in setOf("*", "getEngineeringInfo", "getWanPdpContextInfo") }) return@observeReadFailures
            val all = "*" in failed
            if (all || "getEngineeringInfo" in failed) failedReads += "getEngineeringInfo"
            if (all || "getWanPdpContextInfo" in failed) failedReads += "getWanPdpContextInfo"
            var current = _state.value
            if (all || "getEngineeringInfo" in failed) current = current.copy(engineeringInfo = EngineeringInfo())
            if (all || "getWanPdpContextInfo" in failed) current = current.copy(pdpContext = null,
                networkName = "", connectionFresh = false, localCurrentConnSeconds = 0, localTotalConnSeconds = 0)
            if (all) current = current.copy(isLoading = false)
            _state.value = current.copy(error = "部分数据读取失败")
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
                    val fresh = current.connectionFresh && repository.readClock() - lastConnectionReadAt < 40_000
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
            launch {
                repository.observeRead<EngineeringInfo>("getEngineeringInfo", 3_000).collect { result ->
                    _state.value = _state.value.copy(engineeringInfo = result.getOrDefault(EngineeringInfo()),
                        isLoading = false)
                    recordRead("getEngineeringInfo", result.isSuccess)
                }
            }
            launch {
                repository.observeRead<WanPdpContextInfo>("getWanPdpContextInfo", 15_000).collect { result ->
                    val pdp = result.getOrNull()?.activeContext()
                    val age = repository.readAge("getWanPdpContextInfo")
                    val fresh = result.isSuccess && age < 40_000
                    if (fresh) lastConnectionReadAt = repository.readClock() - age
                    val elapsed = if (fresh && pdp?.isActive() == true) age / 1_000 else 0L
                    _state.value = _state.value.copy(pdpContext = pdp,
                        networkName = result.getOrNull()?.networkName.orEmpty(), connectionFresh = fresh,
                        localCurrentConnSeconds = (pdp?.currentConnSeconds?.toLongOrNull() ?: 0) + elapsed,
                        localTotalConnSeconds = (pdp?.totalConnSeconds?.toLongOrNull() ?: 0) + elapsed)
                    recordRead("getWanPdpContextInfo", result.isSuccess)
                }
            }
        }
    }
}
