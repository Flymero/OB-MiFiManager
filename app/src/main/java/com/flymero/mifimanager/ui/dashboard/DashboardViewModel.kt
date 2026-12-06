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
import com.flymero.mifimanager.data.api.isUncertainWriteFailure
import com.flymero.mifimanager.ui.GlobalMessageBus
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.*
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
    val isRefreshing: Boolean = false,
    val error: String? = null,
    val localUptimeSeconds: Long = 0,
    val cellularConnecting: Boolean = false,
    val isPlanRefreshing: Boolean = false,
    val refreshMessage: String? = null,
    val bandSummary: String = "--",
    val routerReachable: Boolean = true,
    val lastReachableAtLeastOnce: Boolean = false,
    val homepageReady: Boolean = false,
    val homepageLoading: Boolean = true,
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
            isLoading || homepageLoading -> DashboardConnectionStatus.Waiting
            cellularConnecting -> DashboardConnectionStatus.Switching
            !homepageReady -> DashboardConnectionStatus.Unstable
            homepageInfo.connectDisconnect == "cellular" -> DashboardConnectionStatus.Connected
            homepageInfo.connectDisconnect == "disabled" -> DashboardConnectionStatus.Disconnected
            else -> DashboardConnectionStatus.Unstable
        }

    val canDisableCellular get() = routerReachable && homepageReady &&
        homepageInfo.connectDisconnect == "cellular" && !cellularConnecting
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

    private var active = false
    private val polling = mutableListOf<Job>()
    private var manual: Job? = null
    private var planRequest: Job? = null
    private var ordersRevision = -1L
    private var ordersLoaded = false
    private var orderRequest: Job? = null

    init {
        repository.observeReadFailures(viewModelScope) { failed ->
            val all = "*" in failed
            var current = _state.value
            if (all || "getStatusInfo" in failed) {
                lastApiUptime = 0
                current = current.copy(statusInfo = StatusInfo(), speedSamples = emptyList(),
                    localUptimeSeconds = 0, routerReachable = false, isLoading = false)
            }
            if (all || "getHomepageInfo" in failed) current = current.copy(
                homepageInfo = HomepageInfo(), homepageReady = false, homepageLoading = false)
            if (all || "getStatisticsInfo" in failed) current = current.copy(statisticsInfo = StatisticsInfo())
            if (all || "getEngineeringInfo" in failed) current = current.copy(engineeringInfo = EngineeringInfo(), bandSummary = "--")
            _state.value = current
        }
        loadDashboardCards()
        viewModelScope.launch {
            repository.planState.collect { plan ->
                if (ordersRevision != plan.ordersRevision) {
                    ordersRevision = plan.ordersRevision
                    ordersLoaded = false
                    orderRequest?.cancel()
                    _state.value = _state.value.copy(orderList = emptyList(), isOrderLoading = false, orderError = null)
                }
                _state.value = _state.value.copy(planInfo = plan.info, isPlanRefreshing = plan.refreshing,
                    showPlanHint = plan.info != null && !dataStore.hasSeenPlanUsageHint())
            }
        }
        planRequest = viewModelScope.launch { repository.ensurePlanInfo() }
    }

    fun setActive(value: Boolean) {
        if (active == value) return
        active = value
        stopPolling()
        if (value && manual?.isActive != true) startPolling()
    }

    private fun stopPolling() { polling.forEach { it.cancel() }; polling.clear() }
    private fun startPolling(immediate: Boolean = true) {
        fun poll(interval: Long, read: suspend () -> Unit) {
            polling += viewModelScope.launch {
                if (!immediate) delay(interval)
                while (isActive) { read(); delay(interval) }
            }
        }
        poll(1_000) { if (!_state.value.cellularConnecting) refreshStatus() }
        poll(5_000) { if (!_state.value.cellularConnecting) { refreshHomepage(); refreshStatistics() } }
        poll(15_000) { refreshEngineering() }
        polling += viewModelScope.launch {
            while (isActive) {
                delay(1_000)
                val current = _state.value
                if (current.localUptimeSeconds > 0 && current.routerReachable)
                    _state.value = current.copy(localUptimeSeconds = current.localUptimeSeconds + 1)
            }
        }
    }

    fun refresh() {
        if (_state.value.cellularConnecting) return
        _state.value = _state.value.copy(isRefreshing = true)
        if (manual?.isActive != true) {
            stopPolling()
            manual = viewModelScope.launch {
                try {
                    coroutineScope {
                        launch { refreshStatus() }
                        launch { refreshHomepage() }
                        launch { refreshStatistics() }
                        launch { refreshEngineering() }
                        launch { repository.getWanPdpContextInfo() }
                    }
                } finally {
                    if (active) startPolling(immediate = false)
                }
            }
        }
        if (planRequest?.isActive != true) planRequest = viewModelScope.launch { repository.getPlanInfo() }
        // The gesture acknowledges dispatch. Local and external requests finish independently.
        viewModelScope.launch { yield(); _state.value = _state.value.copy(isRefreshing = false) }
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

    private suspend fun refreshStatus(): Boolean {
        val statusResult = repository.getStatusInfo()
        val status = statusResult.getOrDefault(StatusInfo())

        val apiUptime = status.runSeconds.toLongOrNull() ?: 0
        if (!statusResult.isSuccess || apiUptime != lastApiUptime) {
            lastApiUptime = apiUptime
            _state.value = _state.value.copy(localUptimeSeconds = apiUptime)
        }

        val current = _state.value
        val newReachable = statusResult.isSuccess
        val newError = statusResult.exceptionOrNull()?.message
        val speedSamples = if (statusResult.isSuccess) {
            (current.speedSamples + status.toSpeedSample()).takeLast(MAX_SPEED_SAMPLES)
        } else {
            emptyList()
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
        return statusResult.isSuccess
    }

    private suspend fun refreshHomepage(): Boolean {
        val result = repository.getHomepageInfo()
        updateHomepage(result)
        return result.isSuccess
    }

    private fun updateHomepage(result: Result<HomepageInfo>) {
        val current = _state.value
        _state.value = current.copy(
            homepageInfo = result.getOrDefault(HomepageInfo()),
            homepageReady = result.isSuccess,
            homepageLoading = false
        )
    }

    private suspend fun refreshStatistics(): Boolean {
        val result = repository.getStatisticsInfo()
        val stats = result.getOrDefault(StatisticsInfo())
        if (stats != _state.value.statisticsInfo) {
            _state.value = _state.value.copy(statisticsInfo = stats)
        }
        return result.isSuccess
    }

    private suspend fun refreshEngineering(): Boolean {
        val result = repository.getEngineeringInfo()
        val engineering = result.getOrDefault(EngineeringInfo())
        val lte = engineering.lte
        val bandSummary = if (lte != null && lte.band.isNotBlank()) {
            "Band ${lte.band} · ${lte.bandwidthMhz()}"
        } else {
            "--"
        }
        if (engineering != _state.value.engineeringInfo || bandSummary != _state.value.bandSummary) {
            _state.value = _state.value.copy(engineeringInfo = engineering, bandSummary = bandSummary)
        }
        return result.isSuccess
    }

    fun markPlanHintSeen() {
        if (!dataStore.hasSeenPlanUsageHint()) {
            dataStore.setPlanUsageHintSeen()
        }
        _state.value = _state.value.copy(showPlanHint = false)
    }

    fun toggleCellular(connect: Boolean) {
        if (connect || !_state.value.canDisableCellular || _state.value.isRefreshing || repository.operations.busy) return
        val token = repository.claimMutation() ?: return
        _state.value = _state.value.copy(cellularConnecting = true)
        var failure: String? = null
        repository.operations.start("蜂窝网络切换", 90_000, submit = {
            val result = repository.toggleCellular(false)
            val accepted = result.getOrNull()?.isSuccess == true || isUncertainWriteFailure(result.exceptionOrNull())
            if (!accepted) failure = operationFailureMessage(result.exceptionOrNull(), "蜂窝网络切换")
            accepted && !repository.sessionExpired.value
        }, verify = {
            val homepage = repository.getHomepageInfo()
            updateHomepage(homepage)
            homepage.getOrNull()?.connectDisconnect == "disabled"
        }, onResult = { confirmed, message ->
            repository.releaseMutation(token)
            _state.value = _state.value.copy(cellularConnecting = false)
            if (!confirmed) globalMessageBus.post(failure ?: message)
        })
    }

    fun clearRefreshMessage() {
        _state.value = _state.value.copy(refreshMessage = null)
    }

    fun fetchOrders() {
        if (ordersLoaded || _state.value.isOrderLoading) return
        val revision = ordersRevision
        val generation = repository.generation
        _state.value = _state.value.copy(isOrderLoading = true, orderError = null)
        orderRequest = viewModelScope.launch {
          try {
            val result = repository.getOrderList()
            if (revision != repository.planState.value.ordersRevision || generation != repository.generation) return@launch
            if (result.isSuccess && result.getOrNull()?.isSuccess == true) {
                ordersLoaded = true
                _state.value = _state.value.copy(
                    orderList = result.getOrNull()?.data ?: emptyList(),
                    isOrderLoading = false
                )
            } else {
                _state.value = _state.value.copy(
                    isOrderLoading = false,
                    orderList = emptyList(),
                    orderError = result.getOrNull()?.msg?.ifBlank { null }
                        ?: result.exceptionOrNull()?.message
                        ?: "获取订单失败"
                )
            }
          } finally { _state.value = _state.value.copy(isOrderLoading = false) }
        }
    }
}
