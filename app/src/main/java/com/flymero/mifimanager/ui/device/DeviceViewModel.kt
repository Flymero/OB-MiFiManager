package com.flymero.mifimanager.ui.device

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.flymero.mifimanager.data.local.DataStoreHelper
import com.flymero.mifimanager.data.model.*
import com.flymero.mifimanager.data.api.operationFailureMessage
import com.flymero.mifimanager.data.api.isUncertainWriteFailure
import com.flymero.mifimanager.data.repository.MiFiRepository
import com.flymero.mifimanager.ui.GlobalMessageBus
import dagger.hilt.android.lifecycle.HiltViewModel
import com.flymero.mifimanager.data.repository.OperationPhase
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import javax.inject.Inject

data class DeviceState(
    val homepageInfo: HomepageInfo = HomepageInfo(),
    val wanInfo: WanInfo = WanInfo(),
    val dhcpInfo: DhcpInfo = DhcpInfo(),
    val apnInfo: ApnProfileInfo = ApnProfileInfo(),
    val simInfo: SimInfo = SimInfo(),
    val firmwareInfo: FirmwareInfo = FirmwareInfo(),
    val macFiltersInfo: WlanMacFiltersInfo = WlanMacFiltersInfo(),
    val planEquipment: PlanEquipment? = null,
    val isLoading: Boolean = true,
    val isPlanLoading: Boolean = false,
    val actionResult: String? = null,
    val isLoggedOut: Boolean = false,
    val isMacFilterSyncing: Boolean = false,
    val isRefreshing: Boolean = false,
    val routerReachable: Boolean = false,
    val hasLoadedRouter: Boolean = false,
    val wanReady: Boolean = false,
    val dhcpReady: Boolean = false,
    val apnReady: Boolean = false,
    val simReady: Boolean = false,
    val macFiltersReady: Boolean = false,
    val readError: String? = null,
    val operationInProgress: Boolean = false,
    val operationPhase: OperationPhase = OperationPhase.Idle,
    val operationMessage: String? = null,
    val operationAffectsConnection: Boolean = false
) {
    val isReconnecting get() = operationInProgress && operationAffectsConnection
}

@HiltViewModel
class DeviceViewModel @Inject constructor(
    private val repository: MiFiRepository,
    private val dataStore: DataStoreHelper,
    private val globalMessageBus: GlobalMessageBus
) : ViewModel() {
    private val _state = MutableStateFlow((repository.snapshot<DeviceState>("settings") ?: DeviceState()).copy(
        isRefreshing = false, operationInProgress = repository.operations.busy,
        operationPhase = repository.operations.state.value.phase, operationMessage = repository.operations.state.value.message,
        operationAffectsConnection = repository.operations.state.value.let { it.owner == "settings" && it.reconnecting }))
    val state: StateFlow<DeviceState> = _state

    private val dataGeneration = repository.generation
    private var stateDataVersion = repository.localDataVersion
    private var mutationToken: Long? = null
    private var carrierRefresh: Job? = null
    init {
        repository.observeReadFailures(viewModelScope) { failed ->
            val all = "*" in failed
            var current = _state.value
            if (all || "getHomepageInfo" in failed) current = current.copy(homepageInfo = HomepageInfo())
            if (all || "getWanInfo" in failed) current = current.copy(wanInfo = WanInfo(), wanReady = false)
            if (all || "getDhcpInfo" in failed) current = current.copy(dhcpInfo = DhcpInfo(), dhcpReady = false)
            if (all || "getApnProfileInfo" in failed) current = current.copy(apnInfo = ApnProfileInfo(), apnReady = false)
            if (all || "getSimInfo" in failed) current = current.copy(simInfo = SimInfo(), simReady = false)
            if (all || "getFirmwareInfo" in failed) current = current.copy(firmwareInfo = FirmwareInfo())
            if (all || "getWlanMacFiltersInfo" in failed) current = current.copy(macFiltersInfo = WlanMacFiltersInfo(), macFiltersReady = false)
            if (all) {
                stateDataVersion = repository.localDataVersion
                current = current.copy(routerReachable = false, isLoading = false)
            }
            _state.value = current
        }
        viewModelScope.launch { state.collect { saveSnapshot(it.copy(actionResult = null)) } }
        viewModelScope.launch {
            repository.planState.collect { plan ->
                _state.value = _state.value.copy(planEquipment = plan.info?.equipment, isPlanLoading = plan.refreshing)
            }
        }
        viewModelScope.launch {
            repository.operations.state.collect { operation ->
                val updated = if (operation.phase == OperationPhase.Confirmed && operation.owner == "settings")
                    repository.snapshot<DeviceState>("settings") ?: _state.value else _state.value
                _state.value = updated.copy(actionResult = _state.value.actionResult, operationPhase = operation.phase,
                    operationInProgress = operation.phase == OperationPhase.Pending, operationMessage = operation.message,
                    operationAffectsConnection = operation.owner == "settings" && operation.reconnecting)
            }
        }
        viewModelScope.launch {
            repository.operations.state.first { it.phase != OperationPhase.Pending }
            if (_state.value.isLoading) refresh()
        }
    }

    fun refresh() {
        if (_state.value.isRefreshing || _state.value.operationInProgress || _state.value.isLoggedOut) return
        _state.value = _state.value.copy(isRefreshing = true)
        viewModelScope.launch {
            try { loadRouter(); repository.operations.recheck() }
            finally { _state.value = _state.value.copy(isRefreshing = false) }
        }
    }

    private suspend fun loadRouter(): Boolean = coroutineScope {
        val session = repository.generation
        val dataVersion = repository.localDataVersion
        val homeRequest = async { repository.getHomepageInfo() }
        val wanRequest = async { repository.getWanInfo() }
        val dhcpRequest = async { repository.getDhcpInfo() }
        val apnRequest = async { repository.getApnProfileInfo() }
        val simRequest = async { repository.getSimInfo() }
        val firmwareRequest = async { repository.getFirmwareInfo() }
        val macRequest = async { repository.getWlanMacFiltersInfo() }
        val home = homeRequest.await()
        val wan = wanRequest.await()
        val dhcp = dhcpRequest.await()
        val apn = apnRequest.await()
        val sim = simRequest.await()
        val firmware = firmwareRequest.await()
        val mac = macRequest.await()
        if (session != repository.generation || dataVersion != repository.localDataVersion) return@coroutineScope false
        val results = listOf("设备信息" to home, "移动网络" to wan, "DHCP" to dhcp,
            "APN" to apn, "SIM" to sim, "固件" to firmware, "MAC 过滤" to mac)
        val failed = results.filter { it.second.isFailure }.map { it.first }
        val reachable = results.any { it.second.isSuccess }
        if (!reachable) repository.invalidateLocalData()
        stateDataVersion = repository.localDataVersion
        val old = _state.value
        _state.value = old.copy(
            homepageInfo = home.getOrDefault(HomepageInfo()), wanInfo = wan.getOrDefault(WanInfo()),
            dhcpInfo = dhcp.getOrDefault(DhcpInfo()), apnInfo = apn.getOrDefault(ApnProfileInfo()),
            simInfo = sim.getOrDefault(SimInfo()), firmwareInfo = firmware.getOrDefault(FirmwareInfo()),
            macFiltersInfo = mac.getOrDefault(WlanMacFiltersInfo()),
            wanReady = wan.isSuccess, dhcpReady = dhcp.isSuccess, apnReady = apn.isSuccess,
            simReady = sim.isSuccess, macFiltersReady = mac.isSuccess,
            routerReachable = reachable, hasLoadedRouter = old.hasLoadedRouter || reachable,
            operationMessage = old.operationMessage,
            operationAffectsConnection = old.operationInProgress && old.operationAffectsConnection,
            isLoading = false,
            readError = failed.takeIf { it.isNotEmpty() }?.joinToString("、")?.plus("读取失败，对应设置暂不可修改")
        )
        failed.isEmpty()
    }

    private fun saveSnapshot(value: DeviceState = _state.value.copy(actionResult = null)) {
        if (stateDataVersion == repository.localDataVersion) repository.saveSnapshot("settings", value, dataGeneration)
    }


    private fun beginOperation(label: String, ready: Boolean, affectsConnection: Boolean): Boolean {
        if (_state.value.operationInProgress || _state.value.isRefreshing || repository.operations.busy) return false
        if (!ready) { message("相关配置尚未读取成功，请刷新后重试"); return false }
        mutationToken = repository.claimMutation() ?: return false
        _state.value = _state.value.copy(operationInProgress = true, operationMessage = "正在$label…", operationAffectsConnection = affectsConnection)
        return true
    }

    private fun perform(label: String, ready: Boolean, affectsConnection: Boolean = false,
        write: suspend () -> Result<ApiResult>, verify: suspend () -> Boolean,
        onConfirmed: () -> Unit = {}) {
        if (!beginOperation(label, ready, affectsConnection)) return
        val token = mutationToken
        var failure: String? = null
        repository.operations.start(label, timeout = null, owner = "settings", reconnecting = affectsConnection,
            submit = {
                val result = write()
                val accepted = result.getOrNull()?.isSuccess == true || isUncertainWriteFailure(result.exceptionOrNull())
                if (!accepted) failure = operationFailureMessage(result.exceptionOrNull(), label)
                accepted && !repository.sessionExpired.value
            },
            verify = {
                val matches = !repository.sessionExpired.value && verify()
                val recovered = !repository.operations.state.value.reconnecting || (matches && loadRouter())
                saveSnapshot()
                matches && recovered
            },
            onResult = { success, text ->
                _state.value = _state.value.copy(isMacFilterSyncing = false, operationAffectsConnection = false)
                repository.releaseMutation(token)
                saveSnapshot(_state.value.copy(operationInProgress = false, actionResult = null))
                if (success) onConfirmed() else message(failure ?: text)
            }
        )
    }

    fun setNetworkMode(mode: String) {
        val allowed = _state.value.wanInfo.supportedNetworkModes()
        if (mode !in allowed) { message("设备不支持此网络模式"); return }
        perform("切换网络模式", _state.value.wanReady,
            write = { repository.setNetworkMode(_state.value.wanInfo, mode) }, verify = {
                confirm {
                    val read = repository.getWanInfo()
                    _state.value = _state.value.copy(wanInfo = read.getOrDefault(WanInfo()), wanReady = read.isSuccess)
                    read.getOrNull()?.nwMode == mode
                }
            })
    }

    fun switchSim(simId: String) {
        if (simId != "4" && _state.value.simInfo.simList.none { it.simId == simId && it.isPresent() && !it.isBanned() }) {
            message("该 SIM 不可用"); return
        }
        perform("切换 SIM", _state.value.simReady,
            write = {
                carrierRefresh?.cancel()
                _state.value = _state.value.copy(homepageInfo = _state.value.homepageInfo.copy(networkName = ""))
                if (simId == "4") repository.setSimConfig("0") else repository.setSimConfig("1", simId)
            }, verify = {
                confirm {
                    val read = repository.getSimInfo()
                    _state.value = _state.value.copy(simInfo = read.getOrDefault(SimInfo()), simReady = read.isSuccess)
                    read.getOrNull()?.let { info ->
                        if (simId == "4") info.switchMode == "0"
                        else info.switchMode == "1" && info.soleSimId == simId && info.currentSimId == simId && info.currentSimBanned != "1"
                    } == true
                }
            }, onConfirmed = {
                // Carrier enrichment runs after completion and never gates switching or queries plans.
                val confirmedSim = _state.value.simInfo.currentSimId
                carrierRefresh = repository.sessionScope.launch {
                    val home = repository.getHomepageInfo(fresh = true).getOrDefault(HomepageInfo())
                    if (dataGeneration == repository.generation && _state.value.simInfo.currentSimId == confirmedSim) {
                        val card = _state.value.simInfo.simList.firstOrNull { it.simId == confirmedSim }
                        val carrierMatches = card != null &&
                            ((card.simIccid.isNotBlank() && home.iccid == card.simIccid) ||
                                (card.simImsi.isNotBlank() && home.imsi == card.simImsi))
                        _state.value = _state.value.copy(homepageInfo = if (carrierMatches) home else home.copy(networkName = ""))
                        saveSnapshot()
                    }
                }
            })
    }

    fun restartDevice() {
        if (!beginOperation("重启设备", _state.value.routerReachable, true)) return
        val token = mutationToken
        var before = -1L
        var wentOffline = false
        repository.operations.start("重启设备", timeout = null, owner = "settings", reconnecting = true, submit = {
            before = repository.getStatusInfo().getOrNull()?.runSeconds?.toLongOrNull() ?: -1L
            val result = repository.restartDevice()
            val accepted = result.getOrNull() == true || isUncertainWriteFailure(result.exceptionOrNull())
            if (accepted) repository.invalidateLocalData()
            accepted
        }, verify = {
            val read = repository.getStatusInfo()
            if (read.isFailure) wentOffline = true
            val uptime = read.getOrNull()?.runSeconds?.toLongOrNull()
            val rebooted = uptime != null && ((before >= 0 && uptime < before) || (before < 0 && wentOffline && uptime < 120))
            val recovered = rebooted && loadRouter()
            saveSnapshot()
            recovered
        }, onResult = { success, text ->
            repository.releaseMutation(token)
            saveSnapshot(_state.value)
            if (!success) message(text)
        })
    }

    fun restoreFactory() {
        if (!beginOperation("恢复出厂设置", _state.value.routerReachable, true)) return
        val token = mutationToken
        repository.operations.start("恢复出厂设置", 120_000,
            submit = {
                val result = repository.restoreFactory()
                if (result.getOrNull() == true || isUncertainWriteFailure(result.exceptionOrNull())) {
                    globalMessageBus.post("设备正在恢复出厂设置，请重新连接 WiFi 并登录")
                    _state.value = _state.value.copy(isLoggedOut = true)
                    repository.endSession()
                }
                false
            }, verify = { false }, onResult = { _, text ->
                repository.releaseMutation(token)
                message(text)
                globalMessageBus.post(text)
            })
    }

    fun changePassword(newPassword: String) {
        if (newPassword.isBlank()) { message("密码不能为空"); return }
        if (!beginOperation("修改管理密码", _state.value.routerReachable, false)) return
        val token = mutationToken
        var failure: String? = null
        repository.operations.start("修改管理密码", 15_000, submit = {
                val result = repository.changePassword(newPassword)
                if (result.getOrNull()?.isSuccess == true) {
                    globalMessageBus.post("密码修改请求已接受，请使用新密码重新登录确认")
                    _state.value = _state.value.copy(isLoggedOut = true)
                    repository.endSession()
                } else failure = operationFailureMessage(result.exceptionOrNull(), "修改密码")
                false
        }, verify = { false }, onResult = { _, text ->
            repository.releaseMutation(token)
            message(failure ?: text)
        })
    }

    fun saveDns(enable: Boolean, dns1: String, dns2: String) {
        RouterValidation.dnsError(enable, dns1, dns2)?.let { message(it); return }
        perform("保存 DNS", _state.value.dhcpReady, write = {
            repository.setLan(linkedMapOf("dns_enable" to if (enable) "1" else "0", "dns1" to dns1.trim(), "dns2" to dns2.trim()))
        }, verify = { confirmDhcp { (it.dnsEnable == "1") == enable && (!enable || (it.dns1 == dns1.trim() && it.dns2 == dns2.trim())) } })
    }

    fun addStaticIp(mac: String, ip: String) {
        RouterValidation.staticIpError(_state.value.dhcpInfo, mac, ip)?.let { message(it); return }
        val normalizedMac = RouterValidation.normalizeMac(mac)
        perform("添加静态 IP", _state.value.dhcpReady, write = {
            repository.setLan(mapOf("Fixed_IP_list" to listOf(mapOf("index" to 1, "mac" to normalizedMac, "ip" to ip.trim()))))
        }, verify = { confirmDhcp { info -> info.fixedIpList.any { RouterValidation.normalizeMac(it.mac) == normalizedMac && it.ip == ip.trim() } } })
    }

    fun deleteStaticIp(mac: String) {
        if (_state.value.dhcpInfo.fixedIpList.none { it.mac.equals(mac, true) }) { message("未找到此绑定，请刷新"); return }
        perform("删除静态 IP", _state.value.dhcpReady, write = {
            repository.setLan(mapOf("Fixed_IP_list" to listOf(mapOf("delete" to 1, "mac" to mac))))
        }, verify = { confirmDhcp { info -> info.fixedIpList.none { it.mac.equals(mac, true) } } })
    }

    private suspend fun confirmDhcp(predicate: (DhcpInfo) -> Boolean): Boolean = confirm {
        val read = repository.getDhcpInfo()
        _state.value = _state.value.copy(dhcpInfo = read.getOrDefault(DhcpInfo()), dhcpReady = read.isSuccess)
        read.getOrNull()?.let(predicate) == true
    }

    private fun canEditBlacklist(): Boolean = _state.value.macFiltersReady && _state.value.macFiltersInfo.isBlacklistMode()

    fun setMacBlacklistEnabled(enabled: Boolean) {
        val current = _state.value.macFiltersInfo
        perform("设置 MAC 黑名单", canEditBlacklist(),
            write = { repository.setMacBlacklistEnabled(current, enabled) },
            verify = { confirmMac { it.isBlacklistMode() && it.isEnabled() == enabled } })
    }

    fun addMacToBlacklist(mac: String) {
        val current = _state.value.macFiltersInfo
        val normalized = RouterValidation.normalizeMac(mac)
        if (!RouterValidation.isMac(mac)) { message("MAC 地址无效"); return }
        if (current.normalizedCurrentDeviceMac().isBlank()) { message("无法识别当前设备，请刷新后重试"); return }
        if (normalized == current.normalizedCurrentDeviceMac()) { message("不能将当前设备加入黑名单"); return }
        perform("添加 MAC 黑名单", canEditBlacklist(),
            write = { repository.addMacToBlacklist(current, normalized) },
            verify = { confirmMac { info -> info.isBlacklistMode() && info.denyList.any { RouterValidation.normalizeMac(it.mac) == normalized } } })
    }

    fun removeMacFromBlacklist(index: Int) {
        val current = _state.value.macFiltersInfo
        val entry = current.denyList.getOrNull(index) ?: return
        perform("移除 MAC 黑名单", canEditBlacklist(),
            write = { repository.removeMacFromBlacklist(current, index) },
            verify = { confirmMac { info -> info.isBlacklistMode() && info.denyList.none { it.mac.equals(entry.mac, true) } } })
    }

    private suspend fun confirmMac(predicate: (WlanMacFiltersInfo) -> Boolean): Boolean {
        _state.value = _state.value.copy(isMacFilterSyncing = true)
        return try {
            confirm {
                val read = repository.getWlanMacFiltersInfo()
                _state.value = _state.value.copy(macFiltersInfo = read.getOrDefault(WlanMacFiltersInfo()), macFiltersReady = read.isSuccess)
                read.getOrNull()?.let(predicate) == true
            }
        } finally { _state.value = _state.value.copy(isMacFilterSyncing = false) }
    }

    private suspend fun confirm(check: suspend () -> Boolean): Boolean {
        // One valid target read confirms an operation; cellular connectivity is unrelated.
        if (repository.sessionExpired.value) return false
        return check()
    }

    private suspend fun confirmApn(predicate: (ApnProfileInfo) -> Boolean): Boolean {
        val read = repository.getApnProfileInfo()
        _state.value = _state.value.copy(apnInfo = read.getOrDefault(ApnProfileInfo()), apnReady = read.isSuccess)
        return read.getOrNull()?.let(predicate) == true
    }

    fun saveApnProfile(profileName: String, apn: String, ipType: String, authType: String, username: String, password: String) =
        perform("保存 APN", _state.value.apnReady, write = {
            repository.saveApnProfile(_state.value.apnInfo, profileName, apn, ipType, authType, username, password)
        }, verify = { confirmApn { info -> info.profileList.any { it.profileName == profileName &&
            it.apn == apn && it.ipType == ipType && it.authType() == authType &&
            it.username() == username && it.password() == password } } })

    fun setDefaultApn(profileName: String) = perform("切换 APN", _state.value.apnReady,
        write = { repository.setDefaultApn(_state.value.apnInfo, profileName) }, verify = {
            confirmApn { it.profileList.any { profile -> profile.profileName == profileName && profile.isDefault() } }
        })

    fun deleteApnProfile(profileName: String) = perform("删除 APN", _state.value.apnReady,
        write = { repository.deleteApnProfile(profileName) }, verify = {
            confirmApn { it.profileList.none { profile -> profile.profileName == profileName } }
        })

    fun logout() {
        viewModelScope.launch {
            repository.logout()
            if (!dataStore.shouldRemember()) dataStore.clearLoginCredentials()
            _state.value = _state.value.copy(isLoggedOut = true)
        }
    }

    private fun message(value: String) { _state.value = _state.value.copy(actionResult = value) }
    fun clearResult() { _state.value = _state.value.copy(actionResult = null) }
}
