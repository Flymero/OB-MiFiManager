package com.flymero.mifimanager.ui.dashboard

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.flymero.mifimanager.data.model.EngineeringInfo
import com.flymero.mifimanager.data.model.HomepageInfo
import com.flymero.mifimanager.data.model.OrderItem
import com.flymero.mifimanager.data.model.PlanInfo
import com.flymero.mifimanager.data.model.StatisticsInfo
import com.flymero.mifimanager.data.model.StatusInfo
import com.flymero.mifimanager.data.local.DataStoreHelper
import com.flymero.mifimanager.data.repository.MiFiRepository
import com.flymero.mifimanager.data.api.operationFailureMessage
import com.flymero.mifimanager.ui.GlobalMessageBus
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

data class DashboardState(
    val statusInfo: StatusInfo = StatusInfo(),
    val homepageInfo: HomepageInfo = HomepageInfo(),
    val statisticsInfo: StatisticsInfo = StatisticsInfo(),
    val planInfo: PlanInfo? = null,
    val engineeringInfo: EngineeringInfo = EngineeringInfo(),
    val isLoading: Boolean = true,
    val error: String? = null,
    val localUptimeSeconds: Long = 0,
    val cellularConnecting: Boolean = false,
    val isPlanRefreshing: Boolean = false,
    val refreshMessage: String? = null,
    val bandSummary: String = "--",
    val routerReachable: Boolean = true,
    val lastReachableAtLeastOnce: Boolean = false,
    val homepageReady: Boolean = false,
    val orderList: List<OrderItem> = emptyList(),
    val isOrderLoading: Boolean = false,
    val orderError: String? = null,
    val showPlanHint: Boolean = false,
    val speedSamples: List<SpeedSample> = emptyList(),
    val dashboardCards: List<DashboardCardType> = DashboardCardType.defaultOrder
) {
    val connectionStatus: DashboardConnectionStatus
        get() = when {
            !routerReachable -> DashboardConnectionStatus.Unreachable
            isLoading || !lastReachableAtLeastOnce -> DashboardConnectionStatus.Waiting
            cellularConnecting -> DashboardConnectionStatus.Switching
            !homepageReady -> if (homepageInfo.connectDisconnect.isBlank()) {
                DashboardConnectionStatus.Waiting
            } else {
                DashboardConnectionStatus.Unstable
            }
            homepageInfo.connectDisconnect == "cellular" -> DashboardConnectionStatus.Connected
            homepageInfo.connectDisconnect == "disabled" -> DashboardConnectionStatus.Disconnected
            else -> DashboardConnectionStatus.Waiting
        }
}

enum class DashboardConnectionStatus {
    Connected, Disconnected, Waiting, Unreachable, Unstable, Switching
}

data class SpeedSample(
    val timestampMillis: Long,
    val rxBytesPerSec: Long,
    val txBytesPerSec: Long
) {
    val totalBytesPerSec: Long get() = rxBytesPerSec + txBytesPerSec
}

private data class PlanRefreshResult(
    val success: Boolean,
    val message: String? = null
)

private const val MAX_SPEED_SAMPLES = 30

private fun StatusInfo.toSpeedSample(): SpeedSample {
    return SpeedSample(
        timestampMillis = System.currentTimeMillis(),
        rxBytesPerSec = rxSpeed.toLongOrNull() ?: 0L,
        txBytesPerSec = txSpeed.toLongOrNull() ?: 0L
    )
}

@HiltViewModel
class DashboardViewModel @Inject constructor(
    private val repository: MiFiRepository,
    private val dataStore: DataStoreHelper,
    private val globalMessageBus: GlobalMessageBus
) : ViewModel() {

    private val _state = MutableStateFlow(DashboardState())
    val state: StateFlow<DashboardState> = _state

    private var lastApiUptime: Long = 0

    init {
        loadDashboardCards()
        startStatusPolling()
        startUptimeCounter()
        startSlowPolling()
        refreshPlanOnce()
    }

    private fun loadDashboardCards() {
        _state.value = _state.value.copy(
            dashboardCards = DashboardCardType.normalize(dataStore.getDashboardCardIds())
        )
    }

    private fun saveDashboardCards(cards: List<DashboardCardType>) {
        val normalizedCards = cards.distinct().ifEmpty { DashboardCardType.defaultOrder }
        dataStore.setDashboardCardIds(normalizedCards.map { it.id })
        _state.value = _state.value.copy(dashboardCards = normalizedCards)
    }

    fun moveDashboardCard(fromIndex: Int, toIndex: Int) {
        val currentCards = _state.value.dashboardCards
        if (fromIndex !in currentCards.indices || toIndex !in currentCards.indices || fromIndex == toIndex) return
        val updatedCards = currentCards.toMutableList()
        val movedCard = updatedCards.removeAt(fromIndex)
        updatedCards.add(toIndex, movedCard)
        saveDashboardCards(updatedCards)
    }

    fun saveDashboardCardOrder(cards: List<DashboardCardType>) {
        saveDashboardCards(cards)
    }

    fun removeDashboardCard(card: DashboardCardType) {
        val currentCards = _state.value.dashboardCards
        if (currentCards.size <= 1) {
            globalMessageBus.post("至少保留一张首页卡片")
            return
        }
        saveDashboardCards(currentCards.filterNot { it == card })
    }

    fun addDashboardCard(card: DashboardCardType) {
        val currentCards = _state.value.dashboardCards
        if (card in currentCards) return
        saveDashboardCards(currentCards + card)
    }

    fun resetDashboardCards() {
        saveDashboardCards(DashboardCardType.defaultOrder)
        globalMessageBus.post("首页卡片已恢复默认")
    }

    fun consumeDashboardEditHint(): Boolean {
        if (dataStore.hasSeenDashboardEditHint()) return false
        dataStore.setDashboardEditHintSeen()
        return true
    }

    private fun startStatusPolling() {
        viewModelScope.launch {
            while (true) {
                refreshStatus()
                delay(1000)
            }
        }
    }

    private fun startUptimeCounter() {
        viewModelScope.launch {
            while (true) {
                delay(1000)
                val current = _state.value.localUptimeSeconds
                if (current > 0) {
                    _state.value = _state.value.copy(localUptimeSeconds = current + 1)
                }
            }
        }
    }

    private fun startSlowPolling() {
        viewModelScope.launch {
            while (true) {
                refreshHomepage()
                refreshStatistics()
                refreshEngineering()
                delay(5000)
            }
        }
    }

    private suspend fun refreshStatus() {
        val statusResult = repository.getStatusInfo()
        val status = statusResult.getOrDefault(_state.value.statusInfo)

        val apiUptime = status.runSeconds.toLongOrNull() ?: 0
        if (statusResult.isSuccess && apiUptime != lastApiUptime) {
            lastApiUptime = apiUptime
            _state.value = _state.value.copy(localUptimeSeconds = apiUptime)
        }

        val current = _state.value
        val newReachable = statusResult.isSuccess
        val newError = statusResult.exceptionOrNull()?.message
        val speedSamples = if (statusResult.isSuccess) {
            (current.speedSamples + status.toSpeedSample()).takeLast(MAX_SPEED_SAMPLES)
        } else {
            current.speedSamples
        }
        if (
            current.statusInfo != status ||
            current.speedSamples != speedSamples ||
            current.isLoading ||
            current.routerReachable != newReachable ||
            current.error != newError
        ) {
            _state.value = current.copy(
                statusInfo = status,
                speedSamples = speedSamples,
                isLoading = false,
                error = newError,
                routerReachable = newReachable,
                lastReachableAtLeastOnce = current.lastReachableAtLeastOnce || newReachable
            )
        }
    }

    private suspend fun refreshHomepage() {
        updateHomepage(repository.getHomepageInfo())
    }

    private fun updateHomepage(result: Result<HomepageInfo>) {
        val current = _state.value
        _state.value = current.copy(
            homepageInfo = result.getOrDefault(current.homepageInfo),
            homepageReady = result.isSuccess
        )
    }

    private suspend fun refreshStatistics() {
        val result = repository.getStatisticsInfo()
        val stats = result.getOrDefault(_state.value.statisticsInfo)
        if (stats != _state.value.statisticsInfo) {
            _state.value = _state.value.copy(statisticsInfo = stats)
        }
    }

    private suspend fun refreshPlan(): PlanRefreshResult {
        val result = repository.getPlanInfo()
        val response = result.getOrNull()
        return if (result.isSuccess && response?.isSuccess == true) {
            _state.value = _state.value.copy(
                planInfo = response.data,
                showPlanHint = response.data != null && !dataStore.hasSeenPlanUsageHint()
            )
            PlanRefreshResult(success = true)
        } else {
            PlanRefreshResult(
                success = false,
                message = response?.msg?.ifBlank { null } ?: result.exceptionOrNull()?.message ?: "套餐信息刷新失败"
            )
        }
    }

    private fun refreshPlanOnce() {
        viewModelScope.launch {
            _state.value = _state.value.copy(isPlanRefreshing = true)
            runCatching { refreshPlan() }
            _state.value = _state.value.copy(isPlanRefreshing = false)
        }
    }

    fun refreshPlanManually() {
        viewModelScope.launch {
            _state.value = _state.value.copy(isPlanRefreshing = true)
            globalMessageBus.post("正在刷新套餐信息")
            runCatching {
                refreshPlan()
            }.onSuccess { result ->
                _state.value = _state.value.copy(
                    isPlanRefreshing = false
                )
                globalMessageBus.post(if (result.success) "套餐信息已刷新" else result.message ?: "套餐信息刷新失败")
            }.onFailure {
                _state.value = _state.value.copy(
                    isPlanRefreshing = false
                )
                globalMessageBus.post("套餐信息刷新失败")
            }
        }
    }

    private suspend fun refreshEngineering() {
        val result = repository.getEngineeringInfo()
        val engineering = result.getOrDefault(_state.value.engineeringInfo)
        val lte = engineering.lte
        val bandSummary = if (lte != null) {
            "Band ${lte.band} · ${lte.bandwidthMhz()}"
        } else {
            "--"
        }
        if (engineering != _state.value.engineeringInfo || bandSummary != _state.value.bandSummary) {
            _state.value = _state.value.copy(engineeringInfo = engineering, bandSummary = bandSummary)
        }
    }

    fun markPlanHintSeen() {
        if (!dataStore.hasSeenPlanUsageHint()) {
            dataStore.setPlanUsageHintSeen()
        }
        _state.value = _state.value.copy(showPlanHint = false)
    }

    fun toggleCellular(connect: Boolean) {
        if (_state.value.cellularConnecting) return
        _state.value = _state.value.copy(cellularConnecting = true)
        viewModelScope.launch {
            val result = repository.toggleCellular(connect)
            val success = result.getOrNull()?.isSuccess == true
            var confirmed = false
            if (success) {
                for (attempt in 1..6) {
                    delay(2000)
                    val homepage = repository.getHomepageInfo()
                    updateHomepage(homepage)
                    val expected = if (connect) "cellular" else "disabled"
                    confirmed = homepage.getOrNull()?.connectDisconnect == expected
                    if (confirmed && connect) confirmed = repository.getWanPdpContextInfo().getOrNull()?.activeContext() != null
                    if (confirmed) break
                }
            }
            _state.value = _state.value.copy(
                cellularConnecting = false
            )
            globalMessageBus.post(
                if (confirmed) {
                    if (connect) "蜂窝网络已连接" else "蜂窝网络已断开"
                } else if (success) {
                    "切换请求已提交，连接结果待确认，请稍后刷新"
                } else {
                    operationFailureMessage(result.exceptionOrNull(), "蜂窝网络切换")
                }
            )
        }
    }

    fun clearRefreshMessage() {
        _state.value = _state.value.copy(refreshMessage = null)
    }

    fun fetchOrders() {
        viewModelScope.launch {
            _state.value = _state.value.copy(isOrderLoading = true, orderError = null)
            val result = repository.getOrderList()
            if (result.isSuccess && result.getOrNull()?.isSuccess == true) {
                _state.value = _state.value.copy(
                    orderList = result.getOrNull()?.data ?: emptyList(),
                    isOrderLoading = false
                )
            } else {
                _state.value = _state.value.copy(
                    isOrderLoading = false,
                    orderError = result.getOrNull()?.msg?.ifBlank { null }
                        ?: result.exceptionOrNull()?.message
                        ?: "获取订单失败"
                )
            }
        }
    }
}
