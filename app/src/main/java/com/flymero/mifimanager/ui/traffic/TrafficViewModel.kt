package com.flymero.mifimanager.ui.traffic

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.flymero.mifimanager.data.model.StatisticsInfo
import com.flymero.mifimanager.data.repository.MiFiRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

data class TrafficState(
    val stats: StatisticsInfo = StatisticsInfo(),
    val isLoading: Boolean = true,
    val actionResult: String? = null
)

@HiltViewModel
class TrafficViewModel @Inject constructor(
    private val repository: MiFiRepository
) : ViewModel() {

    private val _state = MutableStateFlow(TrafficState())
    val state: StateFlow<TrafficState> = _state

    init {
        repository.observeReadFailures(viewModelScope) { failed ->
            if ("*" in failed || "getStatisticsInfo" in failed) _state.value = _state.value.copy(stats = StatisticsInfo(), isLoading = false)
        }
    }

    private var polling: Job? = null
    fun setActive(active: Boolean) {
        polling?.cancel()
        if (active) polling = viewModelScope.launch {
            while (isActive) { refresh(); delay(15_000) }
        }
    }

    private suspend fun refresh() {
        val result = repository.getStatisticsInfo()
        val newStats = result.getOrDefault(StatisticsInfo())
        if (newStats != _state.value.stats || _state.value.isLoading) {
            _state.value = _state.value.copy(
                stats = newStats,
                isLoading = false
            )
        }
    }

    fun clearStats() {
        viewModelScope.launch {
            val result = repository.clearTrafficStats()
            _state.value = _state.value.copy(
                actionResult = if (result.getOrNull()?.isSuccess == true) "流量统计已清零" else "操作失败"
            )
            refresh()
        }
    }

    fun clearResult() {
        _state.value = _state.value.copy(actionResult = null)
    }
}
