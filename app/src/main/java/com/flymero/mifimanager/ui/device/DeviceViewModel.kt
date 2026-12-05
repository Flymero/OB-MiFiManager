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
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.IOException
import java.net.ConnectException
import java.net.UnknownHostException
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
    val operationMessage: String? = null,
    val operationAffectsConnection: Boolean = false
)

@HiltViewModel
class DeviceViewModel @Inject constructor(
    private val repository: MiFiRepository,
    private val dataStore: DataStoreHelper,
    private val globalMessageBus: GlobalMessageBus
) : ViewModel() {
    private val _state = MutableStateFlow(DeviceState())
    val state: StateFlow<DeviceState> = _state

    init { refresh() }

    fun refresh() {
        if (_state.value.isRefreshing || _state.value.operationInProgress || _state.value.isLoggedOut) return
        _state.value = _state.value.copy(isRefreshing = true)
        viewModelScope.launch {
            loadRouter()
            _state.value = _state.value.copy(isPlanLoading = true)
            val plan = repository.getPlanInfo()
            _state.value = _state.value.copy(
                planEquipment = plan.getOrNull()?.takeIf { it.isSuccess }?.data?.equipment,
                isPlanLoading = false
            )
        }
    }

    private suspend fun loadRouter() = coroutineScope {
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
        val results = listOf("设备信息" to home, "移动网络" to wan, "DHCP" to dhcp,
            "APN" to apn, "SIM" to sim, "固件" to firmware, "MAC 过滤" to mac)
        val failed = results.filter { it.second.isFailure }.map { it.first }
        val reachable = results.any { it.second.isSuccess }
        val old = _state.value
        _state.value = old.copy(
            homepageInfo = home.getOrDefault(old.homepageInfo), wanInfo = wan.getOrDefault(old.wanInfo),
            dhcpInfo = dhcp.getOrDefault(old.dhcpInfo), apnInfo = apn.getOrDefault(old.apnInfo),
            simInfo = sim.getOrDefault(old.simInfo), firmwareInfo = firmware.getOrDefault(old.firmwareInfo),
            macFiltersInfo = mac.getOrDefault(old.macFiltersInfo),
            wanReady = wan.isSuccess, dhcpReady = dhcp.isSuccess, apnReady = apn.isSuccess,
            simReady = sim.isSuccess, macFiltersReady = mac.isSuccess,
            routerReachable = reachable, hasLoadedRouter = old.hasLoadedRouter || reachable,
            operationMessage = if (reachable && !old.operationInProgress) null else old.operationMessage,
            operationAffectsConnection = old.operationInProgress && old.operationAffectsConnection,
            isLoading = false, isRefreshing = false,
            readError = failed.takeIf { it.isNotEmpty() }?.joinToString("、")?.plus("读取失败，对应设置暂不可修改")
        )
    }

    fun onResume() = refresh()

    private fun beginOperation(label: String, ready: Boolean, affectsConnection: Boolean): Boolean {
        if (_state.value.operationInProgress || _state.value.isRefreshing) return false
        if (!ready) { message("相关配置尚未读取成功，请刷新后重试"); return false }
        _state.value = _state.value.copy(operationInProgress = true, operationMessage = "正在$label…", operationAffectsConnection = affectsConnection)
        return true
    }

    private fun perform(label: String, ready: Boolean, affectsConnection: Boolean = false,
        write: suspend () -> Result<ApiResult>, verify: (suspend () -> Boolean)? = null) {
        if (!beginOperation(label, ready, affectsConnection)) return
        viewModelScope.launch {
            try {
                val result = write()
                val error = result.exceptionOrNull()
                val accepted = result.getOrNull()?.isSuccess == true
                val uncertain = isUncertainWriteFailure(error)
                val verified = if ((accepted || uncertain) && verify != null) verify() else false
                message(when {
                    verified -> "$label 成功"
                    accepted && verify == null -> "$label 请求已提交"
                    accepted -> "$label 已提交，结果待确认，请稍后刷新"
                    else -> operationFailureMessage(error, label)
                })
                if (!_state.value.isLoggedOut && !repository.sessionExpired.value) loadRouter()
            } finally {
                _state.value = _state.value.copy(operationInProgress = false, operationMessage = null,
                    operationAffectsConnection = false, isMacFilterSyncing = false)
            }
        }
    }

    fun setNetworkMode(mode: String) {
        val allowed = _state.value.wanInfo.supportedNetworkModes()
        if (mode !in allowed) { message("设备不支持此网络模式"); return }
        perform("切换网络模式", _state.value.wanReady, true,
            write = { repository.setNetworkMode(_state.value.wanInfo, mode) }, verify = {
                confirm(6, 2000) {
                    val read = repository.getWanInfo()
                    _state.value = _state.value.copy(wanInfo = read.getOrDefault(_state.value.wanInfo), wanReady = read.isSuccess)
                    read.getOrNull()?.nwMode == mode
                }
            })
    }

    fun switchSim(simId: String) {
        if (simId != "4" && _state.value.simInfo.simList.none { it.simId == simId && it.isPresent() && !it.isBanned() }) {
            message("该 SIM 不可用"); return
        }
        perform("切换 SIM", _state.value.simReady, true,
            write = { if (simId == "4") repository.setSimConfig("0") else repository.setSimConfig("1", simId) }, verify = {
                confirm(8, 3000) {
                    val read = repository.getSimInfo()
                    _state.value = _state.value.copy(simInfo = read.getOrDefault(_state.value.simInfo), simReady = read.isSuccess)
                    read.getOrNull()?.let { info ->
                        if (simId == "4") info.switchMode == "0"
                        else info.switchMode == "1" && info.soleSimId == simId && info.currentSimId == simId && info.currentSimBanned != "1"
                    } == true
                }
            })
    }

    private fun deviceAction(label: String, write: suspend () -> Result<Boolean>) {
        if (!beginOperation(label, _state.value.routerReachable, true)) return
        viewModelScope.launch {
            try {
                val result = write()
                val feedback = if (result.getOrNull() == true) "$label 请求已发送，请等待设备重新连接" else operationFailureMessage(result.exceptionOrNull(), label)
                globalMessageBus.post(feedback)
                _state.value = _state.value.copy(operationMessage = feedback, wanReady = false, dhcpReady = false,
                    apnReady = false, simReady = false, macFiltersReady = false, routerReachable = false)
            } finally { _state.value = _state.value.copy(operationInProgress = false) }
        }
    }

    fun restartDevice() = deviceAction("重启设备") { repository.restartDevice() }
    fun restoreFactory() = deviceAction("恢复出厂设置") { repository.restoreFactory() }

    fun changePassword(newPassword: String) {
        if (newPassword.isBlank()) { message("密码不能为空"); return }
        if (!beginOperation("修改管理密码", _state.value.routerReachable, false)) return
        viewModelScope.launch {
            try {
                val result = repository.changePassword(newPassword)
                if (result.getOrNull()?.isSuccess == true) {
                    globalMessageBus.post("密码已修改，请使用新密码重新登录")
                    _state.value = _state.value.copy(isLoggedOut = true)
                } else message(operationFailureMessage(result.exceptionOrNull(), "修改密码"))
            } finally { _state.value = _state.value.copy(operationInProgress = false, operationMessage = null) }
        }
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

    private suspend fun confirmDhcp(predicate: (DhcpInfo) -> Boolean): Boolean = confirm(4, 700) {
        val read = repository.getDhcpInfo()
        _state.value = _state.value.copy(dhcpInfo = read.getOrDefault(_state.value.dhcpInfo), dhcpReady = read.isSuccess)
        read.getOrNull()?.let(predicate) == true
    }

    private fun canEditBlacklist(): Boolean = _state.value.macFiltersReady && _state.value.macFiltersInfo.isBlacklistMode()

    fun setMacBlacklistEnabled(enabled: Boolean) {
        val current = _state.value.macFiltersInfo
        perform("设置 MAC 黑名单", canEditBlacklist(), true,
            write = { repository.setMacBlacklistEnabled(current, enabled) },
            verify = { confirmMac { it.isBlacklistMode() && it.isEnabled() == enabled } })
    }

    fun addMacToBlacklist(mac: String) {
        val current = _state.value.macFiltersInfo
        val normalized = RouterValidation.normalizeMac(mac)
        if (!RouterValidation.isMac(mac)) { message("MAC 地址无效"); return }
        if (current.normalizedCurrentDeviceMac().isBlank()) { message("无法识别当前设备，请刷新后重试"); return }
        if (normalized == current.normalizedCurrentDeviceMac()) { message("不能将当前设备加入黑名单"); return }
        perform("添加 MAC 黑名单", canEditBlacklist(), true,
            write = { repository.addMacToBlacklist(current, normalized) },
            verify = { confirmMac { info -> info.isBlacklistMode() && info.denyList.any { RouterValidation.normalizeMac(it.mac) == normalized } } })
    }

    fun removeMacFromBlacklist(index: Int) {
        val current = _state.value.macFiltersInfo
        val entry = current.denyList.getOrNull(index) ?: return
        perform("移除 MAC 黑名单", canEditBlacklist(), true,
            write = { repository.removeMacFromBlacklist(current, index) },
            verify = { confirmMac { info -> info.isBlacklistMode() && info.denyList.none { it.mac.equals(entry.mac, true) } } })
    }

    private suspend fun confirmMac(predicate: (WlanMacFiltersInfo) -> Boolean): Boolean {
        _state.value = _state.value.copy(isMacFilterSyncing = true)
        return confirm(6, 2000) {
            val read = repository.getWlanMacFiltersInfo()
            _state.value = _state.value.copy(macFiltersInfo = read.getOrDefault(_state.value.macFiltersInfo), macFiltersReady = read.isSuccess)
            read.getOrNull()?.let(predicate) == true
        }
    }

    private suspend fun confirm(attempts: Int, interval: Long, check: suspend () -> Boolean): Boolean {
        repeat(attempts) {
            if (repository.sessionExpired.value) return false
            delay(interval)
            if (check()) return true
        }
        return false
    }

    fun saveApnProfile(profileName: String, apn: String, ipType: String, authType: String, username: String, password: String) =
        perform("保存 APN", _state.value.apnReady, true, write = {
            repository.saveApnProfile(_state.value.apnInfo, profileName, apn, ipType, authType, username, password)
        })

    fun setDefaultApn(profileName: String) = perform("切换 APN", _state.value.apnReady, true,
        write = { repository.setDefaultApn(_state.value.apnInfo, profileName) })

    fun deleteApnProfile(profileName: String) = perform("删除 APN", _state.value.apnReady,
        write = { repository.deleteApnProfile(profileName) })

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
