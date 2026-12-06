@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.flymero.mifimanager

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import com.flymero.mifimanager.data.api.*
import com.flymero.mifimanager.data.local.DataStoreHelper
import com.flymero.mifimanager.data.model.*
import com.flymero.mifimanager.data.repository.MiFiRepository
import com.flymero.mifimanager.data.repository.OperationPhase
import com.flymero.mifimanager.ui.signal.SignalViewModel
import com.flymero.mifimanager.ui.wifi.WifiViewModel
import com.flymero.mifimanager.ui.devices.DevicesViewModel
import com.flymero.mifimanager.ui.device.DeviceViewModel
import com.flymero.mifimanager.ui.dashboard.DashboardConnectionStatus
import com.flymero.mifimanager.ui.dashboard.DashboardViewModel
import com.flymero.mifimanager.ui.GlobalMessageBus
import java.lang.reflect.Proxy
import java.net.ConnectException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.*
import okhttp3.OkHttpClient
import okhttp3.RequestBody
import okio.Buffer
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.COROUTINE_SUSPENDED
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class RouterStateTest {
    private val dispatcher = StandardTestDispatcher()
    private val store = ViewModelStore()
    private val calls = mutableListOf<String>()
    private val bodies = mutableMapOf<String, String>()
    private val replies = mutableMapOf<String, () -> Any>(
        "getWlanInfo" to { WlanInfo(wlanEnable = "1", initialMaxClients = "10", maxClients = "10", rfBand = "1", netMode = "4") },
        "getWlanSecurityInfo" to { WlanSecurityInfo(mode = "Mixed", ssid = "0054006500730074", mixed = WpaConfig(key = "password123")) },
        "getWlanWpsInfo" to { WpsInfo("0") },
        "getDeviceManagementInfo" to { DeviceManagementInfo(clientList = listOf(ClientDevice(mac = "02:00:00:00:00:01", name = "0054", status = "1"))) },
        "getWlanMacFiltersInfo" to { WlanMacFiltersInfo(enable = "0", mode = "2", currentDeviceMac = "02:00:00:00:00:01") },
        "getEngineeringInfo" to { EngineeringInfo(sysMode = "17", lte = LteInfo(rsrp = "73", rsrq = "20", sinr = "35")) },
        "getStatusInfo" to { StatusInfo(sysMode = "17") },
        "getWanPdpContextInfo" to { WanPdpContextInfo(pdpList = listOf(PdpContext(success = "1", isDefault = "1", ipv4 = "10.0.0.2", currentConnSeconds = "100", totalConnSeconds = "200"))) },
        "setWlan" to { ApiResult("success") },
        "setWlanSecurity" to { ApiResult("success") },
        "setAccountManagement" to { ApiResult("success") }
    )
    private val prefs = MemoryPreferences()
    private val context = object : ContextWrapper(null) {
        override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs.proxy
    }
    private val dataStore = DataStoreHelper(context)
    private val auth = DigestAuthInterceptor()
    private val api = Proxy.newProxyInstance(MiFiApi::class.java.classLoader, arrayOf(MiFiApi::class.java)) { _, method, args ->
        calls += method.name
        (args?.firstOrNull() as? RequestBody)?.let { body ->
            val buffer = Buffer()
            body.writeTo(buffer)
            bodies[method.name] = buffer.readUtf8()
        }
        try {
            replies[method.name]?.invoke() ?: throw IllegalStateException("Unexpected API: ${method.name}")
        } catch (error: Exception) {
            // Suspend APIs deliver checked failures through the continuation, not the Java proxy.
            @Suppress("UNCHECKED_CAST")
            val continuation = args!!.last() as Continuation<Any?>
            continuation.resumeWith(Result.failure(error))
            COROUTINE_SUSPENDED
        }
    } as MiFiApi
    private val repository = MiFiRepository(api, auth, OkHttpClient(), dataStore)

    @Before fun setUp() { Dispatchers.setMain(dispatcher) }
    @After fun tearDown() { store.clear(); repository.sessionScope.cancel(); Dispatchers.resetMain() }
    private fun <T : ViewModel> retain(vm: T): T { store.put(vm.javaClass.name, vm); return vm }
    private fun runViewModelTest(block: suspend TestScope.() -> Unit) = runTest(dispatcher) {
        try { block() } finally { store.clear() }
    }

    @Test fun dashboardConnectionDoesNotReuseOldSuccessAfterReadFailures() = runViewModelTest {
        replies["getHomepageInfo"] = { throw ConnectException("pending") }
        replies["getStatisticsInfo"] = { StatisticsInfo() }
        val vm = retain(DashboardViewModel(repository, dataStore, GlobalMessageBus()))
        vm.setActive(true)
        assertEquals(DashboardConnectionStatus.Waiting, vm.state.value.connectionStatus)
        runCurrent()
        assertEquals(DashboardConnectionStatus.Waiting, vm.state.value.connectionStatus)

        replies["getHomepageInfo"] = { HomepageInfo(connectDisconnect = "cellular") }
        advanceTimeBy(5000); runCurrent()
        assertEquals(DashboardConnectionStatus.Connected, vm.state.value.connectionStatus)

        replies["getHomepageInfo"] = { throw ConnectException("offline") }
        advanceTimeBy(5000); runCurrent()
        assertEquals("cellular", vm.state.value.homepageInfo.connectDisconnect)
        assertEquals(DashboardConnectionStatus.Unstable, vm.state.value.connectionStatus)

        replies["getStatusInfo"] = { throw ConnectException("offline") }
        advanceTimeBy(1000); runCurrent()
        assertEquals(DashboardConnectionStatus.Unreachable, vm.state.value.connectionStatus)
        replies["getStatusInfo"] = { StatusInfo(sysMode = "17") }
        advanceTimeBy(1000); runCurrent()
        assertEquals(DashboardConnectionStatus.Unstable, vm.state.value.connectionStatus)

        replies["getHomepageInfo"] = { HomepageInfo(connectDisconnect = "disabled") }
        advanceTimeBy(3000); runCurrent()
        assertEquals(DashboardConnectionStatus.Disconnected, vm.state.value.connectionStatus)
        replies["getHomepageInfo"] = { HomepageInfo(connectDisconnect = "") }
        advanceTimeBy(5000); runCurrent()
        assertEquals(DashboardConnectionStatus.Waiting, vm.state.value.connectionStatus)
    }

    @Test fun dashboardConnectionStaysPendingUntilCellularSwitchIsConfirmed() = runViewModelTest {
        replies["getHomepageInfo"] = { HomepageInfo(connectDisconnect = "disabled") }
        replies["getStatisticsInfo"] = { StatisticsInfo() }
        replies["setWan"] = { ApiResult("success") }
        val vm = retain(DashboardViewModel(repository, dataStore, GlobalMessageBus()))
        vm.setActive(true)
        runCurrent()
        assertEquals(DashboardConnectionStatus.Disconnected, vm.state.value.connectionStatus)
        vm.toggleCellular(true); runCurrent()
        assertEquals(DashboardConnectionStatus.Switching, vm.state.value.connectionStatus)
        replies["getHomepageInfo"] = { HomepageInfo(connectDisconnect = "cellular") }
        advanceTimeBy(2000); runCurrent()
        assertEquals(DashboardConnectionStatus.Switching, vm.state.value.connectionStatus)
        advanceTimeBy(2000); runCurrent()
        assertEquals(DashboardConnectionStatus.Connected, vm.state.value.connectionStatus)
    }

    @Test fun wifiReadFailurePreservesDataAndPreventsWritesUntilRecovery() = runViewModelTest {
        val vm = retain(WifiViewModel(repository))
        runCurrent()
        assertTrue(vm.state.value.canEditSecurity)
        assertEquals("Test", vm.state.value.securityInfo.decodedSsid())
        replies["getWlanSecurityInfo"] = { throw ConnectException("offline") }
        vm.refresh(); runCurrent()
        assertEquals("Test", vm.state.value.securityInfo.decodedSsid())
        assertFalse(vm.state.value.canEditSecurity)
        assertNotNull(vm.state.value.error)
        vm.saveSecurity("Test", "password123", "Mixed", true); runCurrent()
        assertFalse(calls.contains("setWlanSecurity"))
        replies["getWlanSecurityInfo"] = { WlanSecurityInfo(mode = "Mixed", mixed = WpaConfig(key = "password123")) }
        vm.refresh(); runCurrent()
        assertTrue(vm.state.value.canEditSecurity)
    }

    @Test fun clientLimitBlocksAnInvalidWrite() = runViewModelTest {
        val vm = retain(WifiViewModel(repository)); vm.setActive(true); runCurrent()
        vm.saveWlanSettings(false, true, "6", "2", "32"); runCurrent()
        assertFalse(calls.contains("setWlan"))
        assertTrue(vm.state.value.saveResult!!.contains("1–10"))
    }

    @Test fun wifiToggleUsesItsOwnRequestAndWaitsForReadback() = runViewModelTest {
        val vm = retain(WifiViewModel(repository)); vm.setActive(true); runCurrent()
        vm.setWifiEnabled(false); advanceTimeBy(90001); runCurrent()
        assertTrue(calls.contains("setWlan"))
        assertEquals("{\"wlan_enable\":\"0\"}", bodies["setWlan"])
        assertEquals("1", vm.state.value.wlanInfo.wlanEnable)
        assertTrue(vm.state.value.saveResult!!.contains("待确认"))
    }

    @Test fun wpsPollsToTerminalStateAndStops() = runViewModelTest {
        val vm = retain(WifiViewModel(repository)); vm.setActive(true); runCurrent()
        replies["getWlanWpsInfo"] = { WpsInfo("1") }
        vm.startWpsPushButton(); runCurrent()
        assertTrue(vm.state.value.wpsInfo.isMatching())
        replies["getWlanWpsInfo"] = { WpsInfo("2") }
        advanceTimeBy(4000); runCurrent()
        assertEquals("2", vm.state.value.wpsInfo.wpsStatus)
        val reads = calls.count { it == "getWlanWpsInfo" }
        advanceTimeBy(12000); runCurrent()
        assertEquals(reads, calls.count { it == "getWlanWpsInfo" })
    }

    @Test fun disconnectedPdpClearsOldAddressAndStopsCounters() = runViewModelTest {
        val vm = retain(SignalViewModel(repository)); vm.setActive(true); runCurrent()
        assertNotNull(vm.state.value.pdpContext)
        replies["getWanPdpContextInfo"] = { WanPdpContextInfo() }
        advanceTimeBy(15000); runCurrent()
        assertNull(vm.state.value.pdpContext)
        assertEquals(0L, vm.state.value.localCurrentConnSeconds)
        advanceTimeBy(2000); runCurrent()
        assertEquals(0L, vm.state.value.localCurrentConnSeconds)
    }

    @Test fun failedPdpReadRetainsStaleDataButStopsTimer() = runViewModelTest {
        val vm = retain(SignalViewModel(repository)); vm.setActive(true); runCurrent()
        replies["getWanPdpContextInfo"] = { throw ConnectException() }
        advanceTimeBy(15000); runCurrent()
        assertNotNull(vm.state.value.pdpContext)
        assertNotNull(vm.state.value.error)
        assertFalse(vm.state.value.connectionFresh)
        val before = vm.state.value.localCurrentConnSeconds
        advanceTimeBy(2000); runCurrent()
        assertEquals(before, vm.state.value.localCurrentConnSeconds)
    }

    @Test fun deviceListReadFailureDoesNotBecomeZeroClients() = runViewModelTest {
        val vm = retain(DevicesViewModel(repository, GlobalMessageBus())); vm.setActive(true); runCurrent()
        assertEquals(1, vm.state.value.deviceInfo.clientList.size)
        replies["getDeviceManagementInfo"] = { throw ConnectException() }
        replies["getWlanMacFiltersInfo"] = { throw ConnectException() }
        vm.refresh(); runCurrent()
        assertEquals(1, vm.state.value.deviceInfo.clientList.size)
        assertNotNull(vm.state.value.error)
        vm.blockDevice("02:00:00:00:00:02"); runCurrent()
        assertFalse(calls.contains("setDeviceManagement"))
    }

    @Test fun passwordChangeUsesCurrentSessionAndClearsSavedCredentials() = runViewModelTest {
        auth.updateCredentials("another user", "old")
        dataStore.saveCredentials("saved-user", "saved-password", "saved-recharge")
        assertTrue(repository.changePassword("new-password").getOrThrow().isSuccess)
        assertTrue(bodies["setAccountManagement"]!!.contains("another%20user"))
        assertFalse(bodies["setAccountManagement"]!!.contains("saved-user"))
        assertEquals("", auth.currentUsername())
        assertFalse(dataStore.hasSavedCredentials())
        assertEquals("saved-recharge", dataStore.getRechargeNo())
        assertTrue(repository.changePassword("again").isFailure)
    }

    @Test fun rejectedConnectionsNeverBecomeSuccessfulDeviceActions() = runViewModelTest {
        replies["restartDevice"] = { throw ConnectException() }
        replies["restoreFactory"] = { throw ConnectException() }
        assertTrue(repository.restartDevice().isFailure)
        assertTrue(repository.restoreFactory().isFailure)
    }

    @Test fun blacklistWritesDoNotSwitchWhitelistMode() = runViewModelTest {
        val whitelist = WlanMacFiltersInfo(enable = "1", mode = "1")
        assertTrue(repository.setMacBlacklistEnabled(whitelist, false).isFailure)
        assertTrue(repository.addMacToBlacklist(whitelist, "02:00:00:00:00:02").isFailure)
        assertFalse(calls.contains("setWlanMacFilters"))
    }

    @Test fun wpsReadFailureStopsPollingAndMarksStatusUnavailable() = runViewModelTest {
        val vm = retain(WifiViewModel(repository)); vm.setActive(true); runCurrent()
        replies["getWlanWpsInfo"] = { WpsInfo("1") }
        vm.startWpsPushButton(); runCurrent()
        replies["getWlanWpsInfo"] = { throw ConnectException() }
        advanceTimeBy(4000); runCurrent()
        assertFalse(vm.state.value.wpsReady)
        assertNotNull(vm.state.value.error)
        val reads = calls.count { it == "getWlanWpsInfo" }
        advanceTimeBy(12000); runCurrent()
        assertEquals(reads, calls.count { it == "getWlanWpsInfo" })
    }

    @Test fun wpsTimesOutInsteadOfPollingForever() = runViewModelTest {
        replies["getWlanWpsInfo"] = { WpsInfo("1") }
        val vm = retain(WifiViewModel(repository)); vm.setActive(true); runCurrent()
        advanceTimeBy(180001); runCurrent()
        assertFalse(vm.state.value.wpsReady)
        assertTrue(vm.state.value.error!!.contains("超时"))
        val reads = calls.count { it == "getWlanWpsInfo" }
        advanceTimeBy(8000); runCurrent()
        assertEquals(reads, calls.count { it == "getWlanWpsInfo" })
    }

    private fun readyDevice(): DeviceViewModel {
        replies["getHomepageInfo"] = { HomepageInfo(connectDisconnect = "cellular") }
        replies["getWanInfo"] = { WanInfo(nwModeDefault = "3", nwMode = "2") }
        replies["getDhcpInfo"] = { DhcpInfo(ip = "192.168.1.1", mask = "255.255.255.0", start = "192.168.1.100", end = "192.168.1.200") }
        replies["getApnProfileInfo"] = { ApnProfileInfo() }
        replies["getSimInfo"] = { SimInfo(currentSimId = "1", soleSimId = "1", simList = listOf(SimCard(simId = "1", simPresent = "1"), SimCard(simId = "2", simPresent = "1"))) }
        replies["getFirmwareInfo"] = { FirmwareInfo(versionNum = "test") }
        replies["setWlanMacFilters"] = { ApiResult("success") }
        replies["setSimConfig"] = { ApiResult("success") }
        return retain(DeviceViewModel(repository, dataStore, GlobalMessageBus()))
    }

    @Test fun partialReadFailureOnlyDisablesAffectedDeviceSettings() = runViewModelTest {
        val vm = readyDevice(); runCurrent()
        replies["getDhcpInfo"] = { throw ConnectException() }
        vm.refresh(); runCurrent()
        assertFalse(vm.state.value.dhcpReady)
        assertTrue(vm.state.value.simReady)
        assertEquals("192.168.1.1", vm.state.value.dhcpInfo.ip)
        vm.saveDns(true, "1.1.1.1", ""); runCurrent()
        assertFalse(calls.contains("setLan"))
    }

    @Test fun blacklistSuccessResponseWithoutChangedStateIsPending() = runViewModelTest {
        val vm = readyDevice(); runCurrent()
        vm.setMacBlacklistEnabled(true)
        advanceTimeBy(90001); runCurrent()
        assertEquals("0", vm.state.value.macFiltersInfo.enable)
        assertTrue(vm.state.value.actionResult!!.contains("待确认"))
        assertFalse(vm.state.value.operationInProgress)
    }

    @Test fun blacklistReadbackConfirmsActualChange() = runViewModelTest {
        val vm = readyDevice(); runCurrent()
        replies["setWlanMacFilters"] = {
            replies["getWlanMacFiltersInfo"] = { WlanMacFiltersInfo(enable = "1", mode = "2", currentDeviceMac = "02:00:00:00:00:01") }
            ApiResult("success")
        }
        vm.setMacBlacklistEnabled(true)
        advanceTimeBy(4001); runCurrent()
        assertTrue(vm.state.value.actionResult!!.endsWith("成功"))
        assertEquals("1", vm.state.value.macFiltersInfo.enable)
    }

    @Test fun selectingSimIsNotConfusedWithCompletingSimSwitch() = runViewModelTest {
        val vm = readyDevice(); runCurrent()
        replies["getSimInfo"] = { SimInfo(switchMode = "1", soleSimId = "2", currentSimId = "1") }
        vm.switchSim("2")
        advanceTimeBy(90001); runCurrent()
        assertTrue(vm.state.value.actionResult!!.contains("待确认"))
        assertEquals("1", vm.state.value.simInfo.currentSimId)
    }

    @Test fun authenticationFailureDoesNotPollForMutationSuccess() = runViewModelTest {
        val vm = readyDevice(); runCurrent()
        replies["setWlanMacFilters"] = { auth.invalidateSession(); throw RouterAuthenticationException() }
        val before = calls.count { it == "getWlanMacFiltersInfo" }
        vm.setMacBlacklistEnabled(true); runCurrent()
        assertTrue(vm.state.value.actionResult!!.contains("登录已失效"))
        assertEquals(before, calls.count { it == "getWlanMacFiltersInfo" })
        assertFalse(vm.state.value.operationInProgress)
    }
    @Test fun signalPollingOnlyRunsWhileVisibleAtFifteenSeconds() = runViewModelTest {
        val vm = retain(SignalViewModel(repository)); runCurrent()
        assertFalse(calls.contains("getEngineeringInfo"))
        vm.setActive(true); runCurrent()
        assertEquals(1, calls.count { it == "getEngineeringInfo" })
        advanceTimeBy(14999); runCurrent()
        assertEquals(1, calls.count { it == "getEngineeringInfo" })
        advanceTimeBy(1); runCurrent()
        assertEquals(2, calls.count { it == "getEngineeringInfo" })
        vm.setActive(false)
        advanceTimeBy(60000); runCurrent()
        assertEquals(2, calls.count { it == "getEngineeringInfo" })
        vm.setActive(true); runCurrent()
        assertEquals(3, calls.count { it == "getEngineeringInfo" })
    }

    @Test fun devicesPollingStopsOnNavigationAway() = runViewModelTest {
        val vm = retain(DevicesViewModel(repository, GlobalMessageBus())); runCurrent()
        assertFalse(calls.contains("getDeviceManagementInfo"))
        vm.setActive(true); runCurrent()
        advanceTimeBy(15000); runCurrent()
        assertEquals(2, calls.count { it == "getDeviceManagementInfo" })
        vm.setActive(false); advanceTimeBy(60000); runCurrent()
        assertEquals(2, calls.count { it == "getDeviceManagementInfo" })
    }

    @Test fun settingsAndWifiDoNotRefetchOnViewModelRecreation() = runViewModelTest {
        readyDevice(); runCurrent()
        val before = calls.count { it == "getWanInfo" }
        retain(DeviceViewModel(repository, dataStore, GlobalMessageBus())); runCurrent()
        assertEquals(before, calls.count { it == "getWanInfo" })
        retain(WifiViewModel(repository)); runCurrent()
        val wifiReads = calls.count { it == "getWlanInfo" }
        retain(WifiViewModel(repository)); runCurrent()
        assertEquals(wifiReads, calls.count { it == "getWlanInfo" })
    }

    @Test fun dashboardPollingStopsAndManualRefreshResetsTimer() = runViewModelTest {
        replies["getHomepageInfo"] = { HomepageInfo(connectDisconnect = "cellular") }
        replies["getStatisticsInfo"] = { StatisticsInfo() }
        val vm = retain(DashboardViewModel(repository, dataStore, GlobalMessageBus()))
        vm.setActive(true); runCurrent()
        val before = calls.count { it == "getStatusInfo" }
        vm.setActive(false); advanceTimeBy(60000); runCurrent()
        assertEquals(before, calls.count { it == "getStatusInfo" })
        vm.setActive(true); runCurrent()
        vm.refresh(); runCurrent()
        val refreshed = calls.count { it == "getStatusInfo" }
        advanceTimeBy(999); runCurrent()
        assertEquals(refreshed, calls.count { it == "getStatusInfo" })
        advanceTimeBy(1); runCurrent()
        assertEquals(refreshed + 1, calls.count { it == "getStatusInfo" })
    }

    @Test fun lateOperationReleaseCannotUnlockANewerOperation() = runViewModelTest {
        val first = repository.claimMutation()!!
        repository.releaseMutation(first)
        val second = repository.claimMutation()!!
        repository.releaseMutation(first)
        assertTrue(repository.mutationBusy)
        assertNull(repository.claimMutation())
        repository.releaseMutation(second)
        assertFalse(repository.mutationBusy)
    }

    @Test fun rejectedFactoryResetReleasesWriteLockAndShowsRed() = runViewModelTest {
        val vm = readyDevice(); runCurrent()
        replies["restoreFactory"] = { throw ConnectException() }
        vm.restoreFactory(); runCurrent()
        assertEquals(OperationPhase.Failed, vm.state.value.operationPhase)
        assertFalse(repository.mutationBusy)
        assertFalse(vm.state.value.isLoggedOut)
    }

    @Test fun acceptedFactoryResetClearsSessionWithoutLeakingPendingOperation() = runViewModelTest {
        val vm = readyDevice(); runCurrent()
        replies["restoreFactory"] = { Unit }
        vm.restoreFactory(); runCurrent()
        assertTrue(vm.state.value.isLoggedOut)
        assertFalse(repository.mutationBusy)
        assertEquals(OperationPhase.Idle, repository.operations.state.value.phase)
        assertNull(repository.snapshot<Any>("settings"))
        assertEquals(1, calls.count { it == "restoreFactory" })
    }

    @Test fun confirmationSurvivesSettingsViewModelRecreation() = runViewModelTest {
        val first = readyDevice(); runCurrent()
        first.setMacBlacklistEnabled(true); runCurrent()
        val replacement = retain(DeviceViewModel(repository, dataStore, GlobalMessageBus())); runCurrent()
        assertEquals(OperationPhase.Pending, replacement.state.value.operationPhase)
        replies["getWlanMacFiltersInfo"] = { WlanMacFiltersInfo(enable = "1", mode = "2") }
        advanceTimeBy(4_001); runCurrent()
        assertEquals(OperationPhase.Confirmed, replacement.state.value.operationPhase)
        assertEquals("1", replacement.state.value.macFiltersInfo.enable)
        assertEquals(1, calls.count { it == "setWlanMacFilters" })
    }

    @Test fun pullingAfterFailedBlacklistConfirmationClearsSyncIndicator() = runViewModelTest {
        val vm = readyDevice(); runCurrent()
        vm.setMacBlacklistEnabled(true)
        advanceTimeBy(90_001); runCurrent()
        assertEquals(OperationPhase.Failed, vm.state.value.operationPhase)
        vm.refresh(); runCurrent()
        assertEquals(OperationPhase.Failed, vm.state.value.operationPhase)
        assertFalse(vm.state.value.isRefreshing)
        assertFalse(vm.state.value.isMacFilterSyncing)
        replies["getWlanMacFiltersInfo"] = { WlanMacFiltersInfo(enable = "1", mode = "2") }
        vm.refresh(); advanceTimeBy(701); runCurrent()
        assertEquals(OperationPhase.Confirmed, vm.state.value.operationPhase)
        assertFalse(vm.state.value.isMacFilterSyncing)
        assertEquals(1, calls.count { it == "setWlanMacFilters" })
    }

    @Test fun firstPageLoadResumesAfterAnExistingConnectionOperation() = runViewModelTest {
        repository.operations.start("switch", 15_000, { true }, { true })
        val settings = readyDevice()
        val wifi = retain(WifiViewModel(repository))
        runCurrent()
        assertTrue(settings.state.value.isLoading)
        assertTrue(wifi.state.value.isLoading)
        advanceTimeBy(4_001); runCurrent()
        assertFalse(settings.state.value.isLoading)
        assertFalse(wifi.state.value.isLoading)
        assertEquals(1, calls.count { it == "getWanInfo" })
        assertEquals(1, calls.count { it == "getWlanInfo" })
    }

}

private class MemoryPreferences {
    private val values = mutableMapOf<String, Any>()
    val proxy: SharedPreferences = Proxy.newProxyInstance(SharedPreferences::class.java.classLoader, arrayOf(SharedPreferences::class.java)) { _, method, args ->
        when (method.name) {
            "edit" -> editor()
            "getString", "getBoolean" -> values[args!![0] as String] ?: args[1]
            "contains" -> values.containsKey(args!![0])
            "getAll" -> values.toMap()
            else -> null
        }
    } as SharedPreferences

    private fun editor(): SharedPreferences.Editor {
        lateinit var proxy: SharedPreferences.Editor
        proxy = Proxy.newProxyInstance(SharedPreferences.Editor::class.java.classLoader, arrayOf(SharedPreferences.Editor::class.java)) { _, method, args ->
            when (method.name) {
                "putString", "putBoolean" -> { values[args!![0] as String] = args[1]; proxy }
                "remove" -> { values.remove(args!![0]); proxy }
                "clear" -> { values.clear(); proxy }
                "apply" -> null
                "commit" -> true
                else -> proxy
            }
        } as SharedPreferences.Editor
        return proxy
    }
}
