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
import com.flymero.mifimanager.ui.device.DeviceState
import com.flymero.mifimanager.ui.device.blacklistSummary
import com.flymero.mifimanager.ui.device.localNetworkSummary
import com.flymero.mifimanager.ui.dashboard.DashboardConnectionStatus
import com.flymero.mifimanager.ui.dashboard.DashboardViewModel
import com.flymero.mifimanager.ui.GlobalMessageBus
import java.lang.reflect.Proxy
import java.net.ConnectException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.test.*
import okhttp3.OkHttpClient
import okhttp3.RequestBody
import okhttp3.Response
import okhttp3.Protocol
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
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
    private val pendingReplies = mutableMapOf<String, (Continuation<Any?>) -> Unit>()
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
    private val preferences = mutableMapOf<String?, MemoryPreferences>()
    private val context = object : ContextWrapper(null) {
        override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences =
            preferences.getOrPut(name) { MemoryPreferences() }.proxy
    }
    private val dataStore = DataStoreHelper(context, TestCredentialCipher())
    private val auth = DigestAuthInterceptor()
    private val api = Proxy.newProxyInstance(MiFiApi::class.java.classLoader, arrayOf(MiFiApi::class.java)) { _, method, args ->
        calls += method.name
        (args?.firstOrNull() as? RequestBody)?.let { body ->
            val buffer = Buffer()
            body.writeTo(buffer)
            bodies[method.name] = buffer.readUtf8()
        }
        val pending = pendingReplies[method.name]
        if (pending != null) {
            @Suppress("UNCHECKED_CAST")
            pending(args!!.last() as Continuation<Any?>)
            COROUTINE_SUSPENDED
        } else try {
            replies[method.name]?.invoke() ?: throw IllegalStateException("Unexpected API: ${method.name}")
        } catch (error: Exception) {
            // Suspend APIs deliver checked failures through the continuation, not the Java proxy.
            @Suppress("UNCHECKED_CAST")
            val continuation = args!!.last() as Continuation<Any?>
            continuation.resumeWith(Result.failure(error))
            COROUTINE_SUSPENDED
        }
    } as MiFiApi
    private var externalReply: () -> String = { throw java.io.IOException("No external response configured") }
    private var externalRequestReply: ((okhttp3.Request) -> String)? = null
    private val repository = MiFiRepository(api, auth, OkHttpClient.Builder().addInterceptor { chain ->
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body((externalRequestReply?.invoke(chain.request()) ?: externalReply()).toResponseBody("application/json".toMediaType())).build()
    }.build(), dataStore)

    @Before fun setUp() { Dispatchers.setMain(dispatcher); repository.readClock = { dispatcher.scheduler.currentTime } }
    @After fun tearDown() { store.clear(); repository.sessionScope.cancel(); Dispatchers.resetMain() }
    private fun <T : ViewModel> retain(vm: T): T { store.put(vm.javaClass.name, vm); return vm }
    private fun runViewModelTest(block: suspend TestScope.() -> Unit) = runTest(dispatcher) {
        try { block() } finally { store.clear(); repository.sessionScope.cancel() }
    }

    @Test fun dashboardConnectionDoesNotReuseOldSuccessAfterReadFailures() = runViewModelTest {
        replies["getHomepageInfo"] = { throw IllegalStateException("invalid home response") }
        replies["getStatisticsInfo"] = { StatisticsInfo() }
        val vm = retain(DashboardViewModel(repository, dataStore, GlobalMessageBus()))
        vm.setActive(true)
        assertEquals(DashboardConnectionStatus.Waiting, vm.state.value.connectionStatus)
        runCurrent()
        assertEquals(DashboardConnectionStatus.Unstable, vm.state.value.connectionStatus)

        replies["getHomepageInfo"] = { HomepageInfo(connectDisconnect = "cellular") }
        advanceTimeBy(15_000); runCurrent()
        assertEquals(DashboardConnectionStatus.Connected, vm.state.value.connectionStatus)

        replies["getHomepageInfo"] = { throw IllegalStateException("invalid home response") }
        advanceTimeBy(15_000); runCurrent()
        assertEquals("", vm.state.value.homepageInfo.connectDisconnect)
        assertEquals(DashboardConnectionStatus.Unstable, vm.state.value.connectionStatus)

        replies["getStatusInfo"] = { throw ConnectException("offline") }
        advanceTimeBy(2_000); runCurrent()
        assertEquals(DashboardConnectionStatus.Unreachable, vm.state.value.connectionStatus)
        replies["getStatusInfo"] = { StatusInfo(sysMode = "17") }
        repository.retryReadsNow(); advanceTimeBy(5_000); runCurrent()
        assertEquals(DashboardConnectionStatus.Unstable, vm.state.value.connectionStatus)

        replies["getHomepageInfo"] = { HomepageInfo(connectDisconnect = "disabled") }
        vm.refresh(); runCurrent()
        assertEquals(DashboardConnectionStatus.Disconnected, vm.state.value.connectionStatus)
        replies["getHomepageInfo"] = { HomepageInfo(connectDisconnect = "") }
        advanceTimeBy(15_000); runCurrent()
        assertEquals(DashboardConnectionStatus.Unstable, vm.state.value.connectionStatus)
    }

    @Test fun dashboardOnlyAllowsDisablingAndCompletesOnReadback() = runViewModelTest {
        replies["getHomepageInfo"] = { HomepageInfo(connectDisconnect = "cellular") }
        replies["getStatisticsInfo"] = { StatisticsInfo() }
        replies["setWan"] = { ApiResult("success") }
        val vm = retain(DashboardViewModel(repository, dataStore, GlobalMessageBus()))
        vm.setActive(true)
        runCurrent()
        assertEquals(DashboardConnectionStatus.Connected, vm.state.value.connectionStatus)
        vm.toggleCellular(true); runCurrent()
        assertFalse(calls.contains("setWan"))
        vm.toggleCellular(false); runCurrent()
        assertEquals(DashboardConnectionStatus.Switching, vm.state.value.connectionStatus)
        replies["getHomepageInfo"] = { HomepageInfo(connectDisconnect = "disabled") }
        advanceTimeBy(2000); runCurrent()
        assertEquals(DashboardConnectionStatus.Disconnected, vm.state.value.connectionStatus)
        assertFalse(vm.state.value.canDisableCellular)
        vm.toggleCellular(true); vm.toggleCellular(false); runCurrent()
        assertEquals(1, calls.count { it == "setWan" })
    }

    @Test fun wifiReadFailureClearsDataAndPreventsWritesUntilRecovery() = runViewModelTest {
        val vm = retain(WifiViewModel(repository)).also { it.setActive(true) }
        runCurrent()
        assertTrue(vm.state.value.canEditSecurity)
        assertEquals("Test", vm.state.value.securityInfo.decodedSsid())
        replies["getWlanSecurityInfo"] = { throw ConnectException("offline") }
        vm.refresh(); runCurrent()
        assertEquals("", vm.state.value.securityInfo.decodedSsid())
        assertFalse(vm.state.value.canEditSecurity)
        assertNotNull(vm.state.value.error)
        vm.saveSecurity("Test", "password123", "Mixed", true); runCurrent()
        assertFalse(calls.contains("setWlanSecurity"))
        replies["getWlanSecurityInfo"] = { WlanSecurityInfo(mode = "Mixed", mixed = WpaConfig(key = "password123")) }
        vm.refresh(); runCurrent()
        assertTrue(vm.state.value.canEditSecurity)
    }

    @Test fun clientLimitBlocksAnInvalidWrite() = runViewModelTest {
        val vm = retain(WifiViewModel(repository)).also { it.setActive(true) }; vm.setActive(true); runCurrent()
        vm.saveWlanSettings(false, true, "6", "2", "32"); runCurrent()
        assertFalse(calls.contains("setWlan"))
        assertTrue(vm.state.value.saveResult!!.contains("1–10"))
    }

    @Test fun wifiToggleUsesItsOwnRequestAndWaitsForReadback() = runViewModelTest {
        val vm = retain(WifiViewModel(repository)).also { it.setActive(true) }; vm.setActive(true); runCurrent()
        vm.setWifiEnabled(false); advanceTimeBy(90001); runCurrent()
        assertTrue(calls.contains("setWlan"))
        assertEquals("{\"wlan_enable\":\"0\"}", bodies["setWlan"])
        assertEquals("1", vm.state.value.wlanInfo.wlanEnable)
        assertEquals("结果未知，请刷新查看", vm.state.value.saveResult)
    }

    @Test fun wpsPollsToTerminalStateAndStops() = runViewModelTest {
        val vm = retain(WifiViewModel(repository)).also { it.setActive(true) }; vm.setActive(true); runCurrent()
        replies["getWlanWpsInfo"] = { WpsInfo("1") }
        vm.startWpsPushButton(); runCurrent()
        assertTrue(vm.state.value.wpsInfo.isMatching())
        assertEquals("WPS请求已发送", vm.state.value.saveResult)
        vm.clearResult()
        replies["getWlanWpsInfo"] = { WpsInfo("2") }
        advanceTimeBy(4000); runCurrent()
        assertEquals("2", vm.state.value.wpsInfo.wpsStatus)
        assertEquals("WPS配对成功", vm.state.value.saveResult)
        assertNull(vm.state.value.error)
        vm.clearResult()
        val reads = calls.count { it == "getWlanWpsInfo" }
        advanceTimeBy(12000); runCurrent()
        assertEquals(reads, calls.count { it == "getWlanWpsInfo" })
        assertNull(vm.state.value.saveResult)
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

    @Test fun failedPdpReadClearsOldAddressAndStopsTimer() = runViewModelTest {
        val vm = retain(SignalViewModel(repository)); vm.setActive(true); runCurrent()
        replies["getWanPdpContextInfo"] = { throw ConnectException() }
        advanceTimeBy(15000); runCurrent()
        assertNull(vm.state.value.pdpContext)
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
        assertEquals(0, vm.state.value.deviceInfo.clientList.size)
        assertNotNull(vm.state.value.error)
        assertFalse(vm.state.value.devicesReady)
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
        val vm = retain(WifiViewModel(repository)).also { it.setActive(true) }; vm.setActive(true); runCurrent()
        replies["getWlanWpsInfo"] = { WpsInfo("1") }
        vm.startWpsPushButton(); runCurrent()
        vm.clearResult()
        replies["getWlanWpsInfo"] = { throw IllegalStateException("invalid WPS response") }
        advanceTimeBy(4000); runCurrent()
        assertFalse(vm.state.value.wpsReady)
        assertEquals("WPS状态读取失败，请刷新", vm.state.value.error)
        assertEquals(vm.state.value.error, vm.state.value.saveResult)
        vm.clearResult()
        val reads = calls.count { it == "getWlanWpsInfo" }
        advanceTimeBy(12000); runCurrent()
        assertEquals(reads, calls.count { it == "getWlanWpsInfo" })
        assertNull(vm.state.value.saveResult)
    }

    @Test fun wpsTimesOutInsteadOfPollingForever() = runViewModelTest {
        replies["getWlanWpsInfo"] = { WpsInfo("1") }
        val vm = retain(WifiViewModel(repository)).also { it.setActive(true) }; vm.setActive(true); runCurrent()
        advanceTimeBy(180001); runCurrent()
        assertFalse(vm.state.value.wpsReady)
        assertEquals("WPS等待超时，请重试", vm.state.value.error)
        assertEquals(vm.state.value.error, vm.state.value.saveResult)
        vm.clearResult()
        val reads = calls.count { it == "getWlanWpsInfo" }
        advanceTimeBy(8000); runCurrent()
        assertEquals(reads, calls.count { it == "getWlanWpsInfo" })
        assertNull(vm.state.value.saveResult)
    }

    @Test fun cancelledWpsPollDoesNotPublishALateReadFailure() = runViewModelTest {
        replies["getWlanWpsInfo"] = { WpsInfo("1") }
        val vm = retain(WifiViewModel(repository)).also { it.setActive(true) }; vm.setActive(true); runCurrent()
        var delayed: Continuation<Any?>? = null
        pendingReplies["getWlanWpsInfo"] = { delayed = it }
        advanceTimeBy(4_000); runCurrent()
        assertNotNull(delayed)
        pendingReplies.remove("getWlanWpsInfo")
        replies["getWlanWpsInfo"] = { WpsInfo("4") }
        vm.cancelWps(); runCurrent()
        delayed!!.resumeWith(Result.failure(ConnectException("Old poll failure"))); runCurrent()
        advanceTimeBy(2_001); runCurrent()
        assertEquals("WPS已取消", vm.state.value.saveResult)
        assertTrue(vm.state.value.wpsReady)
        assertNull(vm.state.value.error)
        vm.clearResult()
        val reads = calls.count { it == "getWlanWpsInfo" }
        advanceTimeBy(180_001); runCurrent()
        assertEquals(reads, calls.count { it == "getWlanWpsInfo" })
        assertNull(vm.state.value.saveResult)
    }

    @Test fun leavingWpsPageDoesNotPublishPendingPollFailureOrTimeout() = runViewModelTest {
        replies["getWlanWpsInfo"] = { WpsInfo("1") }
        val vm = retain(WifiViewModel(repository)).also { it.setActive(true) }; vm.setActive(true); runCurrent()
        var delayed: Continuation<Any?>? = null
        pendingReplies["getWlanWpsInfo"] = { delayed = it }
        advanceTimeBy(4_000); runCurrent()
        vm.setActive(false)
        delayed!!.resumeWith(Result.failure(ConnectException("Off-screen failure"))); runCurrent()
        val reads = calls.count { it == "getWlanWpsInfo" }
        advanceTimeBy(180_001); runCurrent()
        assertEquals(reads, calls.count { it == "getWlanWpsInfo" })
        assertNull(vm.state.value.saveResult)
        assertNull(vm.state.value.error)
    }

    @Test fun endingSessionDiscardsPendingWpsPollMessages() = runViewModelTest {
        replies["getWlanWpsInfo"] = { WpsInfo("1") }
        val vm = retain(WifiViewModel(repository)).also { it.setActive(true) }; vm.setActive(true); runCurrent()
        var delayed: Continuation<Any?>? = null
        pendingReplies["getWlanWpsInfo"] = { delayed = it }
        advanceTimeBy(4_000); runCurrent()
        repository.endSession()
        delayed!!.resumeWith(Result.success(WpsInfo("2"))); runCurrent()
        advanceTimeBy(180_001); runCurrent()
        assertNull(vm.state.value.saveResult)
        assertNull(vm.state.value.error)
    }

    @Test fun backgroundWpsTimeoutWaitsForForegroundBeforeShowingOneMessage() = runViewModelTest {
        replies["getWlanWpsInfo"] = { WpsInfo("1") }
        val vm = retain(WifiViewModel(repository)).also { it.setActive(true) }; vm.setActive(true); runCurrent()
        repository.setForeground(false)
        advanceTimeBy(180_001); runCurrent()
        assertNull(vm.state.value.saveResult)
        repository.setForeground(true); runCurrent()
        assertEquals("WPS等待超时，请重试", vm.state.value.saveResult)
        assertFalse(vm.state.value.wpsReady)
        vm.clearResult()
        advanceTimeBy(8_000); runCurrent()
        assertNull(vm.state.value.saveResult)
    }

    @Test fun uncertainWpsSubmissionNeedsPairingEvidenceBeforeReportingSuccess() = runViewModelTest {
        val vm = retain(WifiViewModel(repository)).also { it.setActive(true) }; vm.setActive(true); runCurrent()
        replies["setWlanSecurity"] = { throw java.net.SocketTimeoutException("Write outcome unknown") }
        vm.startWpsPushButton(); runCurrent()
        assertTrue(vm.state.value.isSaving)
        assertNull(vm.state.value.saveResult)
        advanceTimeBy(90_001); runCurrent()
        assertFalse(vm.state.value.isSaving)
        assertEquals("WPS结果未知，请刷新查看", vm.state.value.saveResult)
        assertEquals(1, calls.count { it == "setWlanSecurity" })
        vm.clearResult()
        replies["getWlanWpsInfo"] = { WpsInfo("1") }
        vm.refresh(); runCurrent()
        assertEquals("WPS请求已发送", vm.state.value.saveResult)
        assertEquals(1, calls.count { it == "setWlanSecurity" })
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
        return retain(DeviceViewModel(repository, dataStore, GlobalMessageBus())).also { it.setActive(true) }
    }

    @Test fun unrelatedReadFailureDoesNotPoisonOtherPageErrors() = runViewModelTest {
        val wifi = retain(WifiViewModel(repository)).also { it.setActive(true) }
        val devices = retain(DevicesViewModel(repository, GlobalMessageBus())).also { it.setActive(true) }
        val signal = retain(SignalViewModel(repository)).also { it.setActive(true) }
        runCurrent()
        replies["getDhcpInfo"] = { throw IllegalStateException("Synthetic DHCP response error") }
        repository.getDhcpInfo(); runCurrent()
        assertNull(wifi.state.value.error)
        assertNull(devices.state.value.error)
        assertNull(signal.state.value.error)
        assertTrue(wifi.state.value.canEditSecurity)
        assertTrue(devices.state.value.devicesReady)
    }

    @Test fun removedDashboardCardsStayRemovedAfterViewModelRecreation() = runViewModelTest {
        val first = retain(DashboardViewModel(repository, dataStore, GlobalMessageBus()))
        first.removeDashboardCard(com.flymero.mifimanager.ui.dashboard.DashboardCardType.TrafficStats)
        first.removeDashboardCard(com.flymero.mifimanager.ui.dashboard.DashboardCardType.NetworkConnection)
        val saved = first.state.value.dashboardCards
        val second = retain(DashboardViewModel(repository, dataStore, GlobalMessageBus()))
        assertEquals(saved, second.state.value.dashboardCards)
        second.resetDashboardCards()
        assertEquals(com.flymero.mifimanager.ui.dashboard.DashboardCardType.defaultOrder, second.state.value.dashboardCards)
    }

    @Test fun engineeringSuccessDoesNotHidePdpFailure() = runViewModelTest {
        replies["getWanPdpContextInfo"] = { throw IllegalStateException("Synthetic PDP failure") }
        val signal = retain(SignalViewModel(repository)).also { it.setActive(true) }
        runCurrent()
        assertNotNull(signal.state.value.error)
        advanceTimeBy(3_000); runCurrent()
        assertNotNull(signal.state.value.error)
        replies["getWanPdpContextInfo"] = { WanPdpContextInfo() }
        repository.getWanPdpContextInfo(); runCurrent()
        assertNull(signal.state.value.error)
    }

    @Test fun successfulSettingsBatchClearsOldErrorsBeforeOpeningAnotherSheet() = runViewModelTest {
        val vm = readyDevice()
        replies["getDhcpInfo"] = { throw IllegalStateException("Synthetic DHCP failure") }
        runCurrent()
        assertNotNull(vm.state.value.readError)
        vm.setActive(false)
        replies["getDhcpInfo"] = { DhcpInfo(ip = "192.168.1.1") }
        vm.refresh(); runCurrent()
        assertNull(vm.state.value.readError)
        vm.setActive(true, "SIM"); runCurrent()
        assertNull(vm.state.value.readError)
    }

    @Test fun switchingApnConfirmsEnableFlagInsteadOfFactoryDefaultFlag() = runViewModelTest {
        val vm = readyDevice()
        val factory = ApnProfile(profileName = "PDN1", enable = "1", default = "1")
        val custom = ApnProfile(profileName = "CUSTOM", enable = "0", default = "0")
        replies["getApnProfileInfo"] = { ApnProfileInfo(profileList = listOf(factory, custom)) }
        replies["setWan"] = {
            replies["getApnProfileInfo"] = {
                ApnProfileInfo(profileList = listOf(factory.copy(enable = "0"), custom.copy(enable = "1")))
            }
            ApiResult("success")
        }
        runCurrent()
        vm.setDefaultApn("CUSTOM"); runCurrent()
        assertEquals(com.flymero.mifimanager.data.repository.OperationPhase.Confirmed, vm.state.value.operationPhase)
        assertFalse(vm.state.value.operationInProgress)
        assertFalse(repository.mutationBusy)
        assertEquals(1, calls.count { it == "setWan" })
    }

    @Test fun factoryDefaultFlagDoesNotConfirmApnThatIsStillDisabled() = runViewModelTest {
        val vm = readyDevice()
        replies["getApnProfileInfo"] = {
            ApnProfileInfo(profileList = listOf(ApnProfile(profileName = "PDN1", enable = "0", default = "1")))
        }
        replies["setWan"] = { ApiResult("success") }
        runCurrent()
        vm.setDefaultApn("PDN1"); runCurrent()
        assertTrue(vm.state.value.operationInProgress)
        assertEquals(1, calls.count { it == "setWan" })
    }

    @Test fun partialReadFailureOnlyDisablesAffectedDeviceSettings() = runViewModelTest {
        val vm = readyDevice(); runCurrent()
        replies["getDhcpInfo"] = { throw IllegalStateException("invalid DHCP response") }
        vm.refresh(); runCurrent()
        assertFalse(vm.state.value.dhcpReady)
        assertTrue(vm.state.value.simReady)
        assertEquals("", vm.state.value.dhcpInfo.ip)
        vm.saveDns(true, "1.1.1.1", ""); runCurrent()
        assertFalse(calls.contains("setLan"))
    }

    @Test fun blacklistUnconfirmedWriteTimesOutAndReleasesLock() = runViewModelTest {
        val vm = readyDevice(); runCurrent()
        vm.setMacBlacklistEnabled(true)
        advanceTimeBy(15_001); runCurrent()
        assertEquals("0", vm.state.value.macFiltersInfo.enable)
        assertTrue(vm.state.value.actionResult!!.contains("结果未知"))
        assertFalse(vm.state.value.operationInProgress)
        assertFalse(repository.mutationBusy)
    }

    @Test fun blacklistReadbackConfirmsActualChange() = runViewModelTest {
        val vm = readyDevice(); runCurrent()
        replies["setWlanMacFilters"] = {
            replies["getWlanMacFiltersInfo"] = { WlanMacFiltersInfo(enable = "1", mode = "2", currentDeviceMac = "02:00:00:00:00:01") }
            ApiResult("success")
        }
        vm.setMacBlacklistEnabled(true)
        advanceTimeBy(4001); runCurrent()
        assertNull(vm.state.value.actionResult)
        assertFalse(vm.state.value.operationInProgress)
        assertEquals("1", vm.state.value.macFiltersInfo.enable)
    }

    @Test fun selectingSimIsNotConfusedWithCompletingSimSwitch() = runViewModelTest {
        val vm = readyDevice(); runCurrent()
        replies["getSimInfo"] = { SimInfo(switchMode = "1", soleSimId = "2", currentSimId = "1") }
        vm.switchSim("2")
        advanceTimeBy(90001); runCurrent()
        assertTrue(vm.state.value.actionResult!!.contains("结果未知"))
        assertFalse(vm.state.value.operationInProgress)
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
    @Test fun signalEngineeringUsesThreeSecondsWithoutUnusedStatusReads() = runViewModelTest {
        val vm = retain(SignalViewModel(repository)); runCurrent()
        assertFalse(calls.contains("getEngineeringInfo"))
        vm.setActive(true); runCurrent()
        assertEquals(1, calls.count { it == "getEngineeringInfo" })
        advanceTimeBy(2999); runCurrent()
        assertEquals(1, calls.count { it == "getEngineeringInfo" })
        advanceTimeBy(1); runCurrent()
        assertEquals(2, calls.count { it == "getEngineeringInfo" })
        vm.setActive(false)
        advanceTimeBy(60000); runCurrent()
        assertEquals(2, calls.count { it == "getEngineeringInfo" })
        vm.setActive(true); runCurrent()
        assertEquals(3, calls.count { it == "getEngineeringInfo" })
        assertFalse(calls.contains("getStatusInfo"))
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
        val initial = readyDevice(); runCurrent()
        repository.saveSnapshot("settings", initial.state.value.copy(isLoggingOut = true))
        val before = calls.count { it == "getWanInfo" }
        val restored = retain(DeviceViewModel(repository, dataStore, GlobalMessageBus())).also { it.setActive(true) }
        assertFalse(restored.state.value.isLoggingOut)
        runCurrent()
        assertFalse(repository.snapshot<DeviceState>("settings")!!.isLoggingOut)
        assertEquals(before, calls.count { it == "getWanInfo" })
        retain(WifiViewModel(repository)).also { it.setActive(true) }; runCurrent()
        val wifiReads = calls.count { it == "getWlanInfo" }
        retain(WifiViewModel(repository)).also { it.setActive(true) }; runCurrent()
        assertEquals(wifiReads, calls.count { it == "getWlanInfo" })
    }

    @Test fun pendingLogoutRejectsDuplicateClicksRefreshAndSettingsWrites() = runViewModelTest {
        val vm = readyDevice(); runCurrent()
        assertTrue(dataStore.saveCredentials("synthetic-user", "synthetic-password", "synthetic-card"))
        var delayedLogout: Continuation<Any?>? = null
        pendingReplies["logout"] = { delayedLogout = it }
        val reads = calls.count { it == "getHomepageInfo" }
        vm.logout()
        assertTrue(vm.state.value.isLoggingOut)
        vm.logout()
        vm.refresh()
        vm.switchSim("2")
        runCurrent()
        assertNotNull(delayedLogout)
        assertTrue(vm.state.value.isLoggingOut)
        assertFalse(vm.state.value.isLoggedOut)
        vm.logout()
        vm.refresh()
        vm.switchSim("2")
        runCurrent()
        assertEquals(1, calls.count { it == "logout" })
        assertEquals(reads, calls.count { it == "getHomepageInfo" })
        assertEquals(0, calls.count { it == "setSimConfig" })
        delayedLogout!!.resumeWith(Result.success(Unit))
        runCurrent()
        assertFalse(vm.state.value.isLoggingOut)
        assertTrue(vm.state.value.isLoggedOut)
        assertTrue(dataStore.hasSavedCredentials())
        assertFalse(dataStore.canAutoLogin())
        vm.logout()
        runCurrent()
        assertEquals(1, calls.count { it == "logout" })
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
        advanceTimeBy(1999); runCurrent()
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

    @Test fun rejectedFactoryResetReleasesWriteLock() = runViewModelTest {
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
        vm.restoreFactory()
        assertTrue(vm.state.value.operationBlocksPage)
        assertTrue(repository.operations.state.value.blocksPage)
        assertEquals("settings", repository.operations.state.value.owner)
        assertTrue(repository.operations.state.value.reconnecting)
        runCurrent()
        assertTrue(vm.state.value.isLoggedOut)
        assertFalse(repository.mutationBusy)
        assertEquals(OperationPhase.Idle, repository.operations.state.value.phase)
        assertFalse(vm.state.value.operationBlocksPage)
        assertNull(repository.snapshot<Any>("settings"))
        assertEquals(1, calls.count { it == "restoreFactory" })
    }

    @Test fun confirmationSurvivesSettingsViewModelRecreation() = runViewModelTest {
        val first = readyDevice(); runCurrent()
        first.setMacBlacklistEnabled(true); runCurrent()
        val replacement = retain(DeviceViewModel(repository, dataStore, GlobalMessageBus())).also { it.setActive(true) }; runCurrent()
        assertEquals(OperationPhase.Pending, replacement.state.value.operationPhase)
        replies["getWlanMacFiltersInfo"] = { WlanMacFiltersInfo(enable = "1", mode = "2") }
        advanceTimeBy(4_001); runCurrent()
        assertEquals(OperationPhase.Confirmed, replacement.state.value.operationPhase)
        assertEquals("1", replacement.state.value.macFiltersInfo.enable)
        assertEquals(1, calls.count { it == "setWlanMacFilters" })
    }

    @Test fun pendingBlacklistIgnoresPullsAndCompletesWhenTargetChanges() = runViewModelTest {
        val vm = readyDevice(); runCurrent()
        vm.setMacBlacklistEnabled(true)
        vm.logout()
        assertFalse(vm.state.value.isLoggingOut)
        advanceTimeBy(10_001); runCurrent()
        assertEquals(0, calls.count { it == "logout" })
        assertEquals(OperationPhase.Pending, vm.state.value.operationPhase)
        vm.refresh(); runCurrent()
        assertEquals(OperationPhase.Pending, vm.state.value.operationPhase)
        assertFalse(vm.state.value.isRefreshing)
        assertFalse(vm.state.value.isMacFilterSyncing)
        replies["getWlanMacFiltersInfo"] = { WlanMacFiltersInfo(enable = "1", mode = "2") }
        vm.refresh(); advanceTimeBy(5_001); runCurrent()
        assertEquals(OperationPhase.Confirmed, vm.state.value.operationPhase)
        assertFalse(vm.state.value.isMacFilterSyncing)
        assertEquals(1, calls.count { it == "setWlanMacFilters" })
    }

    @Test fun firstPageLoadResumesAfterAnExistingConnectionOperation() = runViewModelTest {
        repository.operations.start("switch", 15_000, { true }, { true })
        val settings = readyDevice()
        val wifi = retain(WifiViewModel(repository)).also { it.setActive(true) }
        runCurrent()
        assertTrue(settings.state.value.isLoading)
        assertTrue(wifi.state.value.isLoading)
        advanceTimeBy(4_001); runCurrent()
        assertFalse(settings.state.value.isLoading)
        assertFalse(wifi.state.value.isLoading)
        assertEquals(1, calls.count { it == "getWanInfo" })
        assertEquals(1, calls.count { it == "getWlanInfo" })
    }

    @Test fun esimSwitchCompletesWithOneTargetReadAndNoCellularConnection() = runViewModelTest {
        val vm = readyDevice(); runCurrent()
        replies["getWanPdpContextInfo"] = { throw IllegalStateException("Must not wait for PDP") }
        replies["getSimInfo"] = { SimInfo(switchMode = "1", soleSimId = "2", currentSimId = "2") }
        val before = calls.count { it == "getSimInfo" }
        vm.switchSim("2"); runCurrent()
        // The first target read happens immediately after submission.
        assertFalse(vm.state.value.operationInProgress)
        assertEquals(before + 1, calls.count { it == "getSimInfo" })
        assertFalse(calls.contains("getWanPdpContextInfo"))
        assertNull(vm.state.value.actionResult)
        assertEquals(1, calls.count { it == "setSimConfig" })
    }

    @Test fun invalidSimReadIsNotAConfirmation() = runViewModelTest {
        val vm = readyDevice(); runCurrent()
        replies["getSimInfo"] = { SimInfo() }
        vm.switchSim("2"); advanceTimeBy(2_001); runCurrent()
        assertTrue(vm.state.value.operationInProgress)
        assertTrue(vm.state.value.isReconnecting)
        replies["getSimInfo"] = { SimInfo(switchMode = "1", soleSimId = "2", currentSimId = "2", currentSimBanned = "1") }
        advanceTimeBy(2_001); runCurrent()
        assertTrue(vm.state.value.operationInProgress)
    }

    @Test fun automaticSimSelectionDoesNotWaitForCellular() = runViewModelTest {
        val vm = readyDevice(); runCurrent()
        replies["getSimInfo"] = { SimInfo(switchMode = "0") }
        vm.switchSim("4"); advanceTimeBy(2_001); runCurrent()
        assertFalse(vm.state.value.operationInProgress)
        assertFalse(calls.contains("getWanPdpContextInfo"))
    }

    @Test fun settingsSwitchTimeoutReleasesLockAndManualReadRecoversWithoutRewriting() = runViewModelTest {
        val vm = readyDevice(); runCurrent()
        replies["getSimInfo"] = { throw ConnectException("temporarily offline") }
        vm.switchSim("2"); advanceTimeBy(2_001); runCurrent()
        assertTrue(vm.state.value.isReconnecting)
        assertFalse(vm.state.value.operationBlocksPage)
        assertFalse(repository.operations.state.value.blocksPage)
        assertEquals("", vm.state.value.simInfo.currentSimId)
        advanceTimeBy(90_000); runCurrent()
        assertFalse(vm.state.value.isReconnecting)
        assertFalse(repository.mutationBusy)
        assertFalse(vm.state.value.operationBlocksPage)
        val replacement = retain(DeviceViewModel(repository, dataStore, GlobalMessageBus())).also { it.setActive(true) }
        assertFalse(replacement.state.value.operationBlocksPage)
        runCurrent()
        assertFalse(replacement.state.value.isReconnecting)
        replies["getHomepageInfo"] = { HomepageInfo(connectDisconnect = "disabled") }
        replies["getSimInfo"] = { SimInfo(switchMode = "1", soleSimId = "2", currentSimId = "2") }
        replacement.refresh(); runCurrent()
        assertFalse(replacement.state.value.isReconnecting)
        assertFalse(replacement.state.value.operationInProgress)
        assertFalse(replacement.state.value.operationBlocksPage)
        assertEquals("2", replacement.state.value.simInfo.currentSimId)
        assertEquals("disabled", replacement.state.value.homepageInfo.connectDisconnect)
        assertEquals(1, calls.count { it == "setSimConfig" })
    }

    @Test fun restartConfirmsUptimeWithoutWaitingForUnrelatedDhcp() = runViewModelTest {
        val vm = readyDevice(); runCurrent()
        replies["getStatusInfo"] = { StatusInfo(runSeconds = "1000") }
        replies["restartDevice"] = { Unit }
        vm.restartDevice()
        assertTrue(vm.state.value.operationBlocksPage)
        assertTrue(repository.operations.state.value.blocksPage)
        advanceTimeBy(2_001); runCurrent()
        assertTrue(vm.state.value.isReconnecting)
        assertTrue(vm.state.value.operationBlocksPage)
        val restored = DeviceViewModel(repository, dataStore, GlobalMessageBus())
        store.put("restart-restored", restored)
        assertTrue(restored.state.value.operationBlocksPage)
        replies["getStatusInfo"] = { StatusInfo(runSeconds = "5") }
        replies["getDhcpInfo"] = { throw IllegalStateException("invalid DHCP response") }
        advanceTimeBy(3_001); runCurrent()
        assertFalse(vm.state.value.isReconnecting)
        assertFalse(vm.state.value.operationBlocksPage)
        replies["getDhcpInfo"] = { DhcpInfo(ip = "192.168.1.1") }
        replies["getHomepageInfo"] = { HomepageInfo(connectDisconnect = "disabled") }
        advanceTimeBy(2_001); runCurrent()
        assertFalse(vm.state.value.isReconnecting)
        assertFalse(vm.state.value.operationInProgress)
        assertFalse(vm.state.value.operationBlocksPage)
        assertFalse(restored.state.value.operationBlocksPage)
        assertFalse(repository.operations.state.value.blocksPage)
        assertNull(vm.state.value.actionResult)
        assertEquals(1, calls.count { it == "restartDevice" })
    }

    @Test fun heartbeatFailureClearsInactivePagesAndTheirSnapshots() = runViewModelTest {
        val settings = readyDevice()
        val wifi = retain(WifiViewModel(repository)).also { it.setActive(true) }; runCurrent()
        assertTrue(settings.state.value.simReady)
        assertTrue(wifi.state.value.securityReady)
        replies["getStatusInfo"] = { throw ConnectException() }
        repository.getStatusInfo(); runCurrent()
        assertFalse(settings.state.value.simReady)
        assertEquals("", settings.state.value.homepageInfo.connectDisconnect)
        assertEquals("", wifi.state.value.securityInfo.decodedSsid())
        val replacement = retain(WifiViewModel(repository)).also { it.setActive(true) }; runCurrent()
        assertEquals("", replacement.state.value.securityInfo.decodedSsid())
        assertFalse(replacement.state.value.canEditSecurity)
    }

    @Test fun pullIndicatorWaitsForLocalReadsAndRepeatedPullsJoinRequests() = runViewModelTest {
        replies["getHomepageInfo"] = { HomepageInfo(connectDisconnect = "cellular") }
        replies["getStatisticsInfo"] = { StatisticsInfo() }
        val vm = retain(DashboardViewModel(repository, dataStore, GlobalMessageBus()))
        vm.setActive(true); runCurrent()
        pendingReplies["getStatusInfo"] = { reply ->
            backgroundScope.launch { delay(5_000); reply.resumeWith(Result.success(StatusInfo(batteryPercent = "73"))) }
        }
        val before = calls.count { it == "getStatusInfo" }
        vm.refresh(); runCurrent()
        assertTrue(vm.state.value.isRefreshing)
        vm.refresh(); vm.refresh(); runCurrent()
        assertEquals(before + 1, calls.count { it == "getStatusInfo" })
        assertTrue(vm.state.value.isRefreshing)
        assertFalse(calls.contains("getWanPdpContextInfo"))
        advanceTimeBy(5_000); runCurrent()
        assertFalse(vm.state.value.isRefreshing)
        assertEquals("73", vm.state.value.statusInfo.batteryPercent)
    }

    @Test fun lateReadCannotRestoreDataInvalidatedByLostHeartbeat() = runViewModelTest {
        replies["getHomepageInfo"] = { HomepageInfo(connectDisconnect = "cellular") }
        replies["getStatisticsInfo"] = { StatisticsInfo() }
        val vm = retain(DashboardViewModel(repository, dataStore, GlobalMessageBus()))
        vm.setActive(true); runCurrent()
        pendingReplies["getHomepageInfo"] = { reply ->
            backgroundScope.launch { delay(5_000); reply.resumeWith(Result.success(HomepageInfo(wanIp = "stale"))) }
        }
        vm.refresh(); runCurrent()
        replies["getStatusInfo"] = { throw ConnectException() }
        repository.getStatusInfo(); runCurrent()
        advanceTimeBy(5_000); runCurrent()
        assertEquals("", vm.state.value.homepageInfo.wanIp)
    }

    @Test fun clearingModelsFormatsUnknownNumbersAsPlaceholders() {
        assertEquals("--", StatusInfo().formattedSpeed(""))
        assertEquals("--", StatusInfo().formattedUptime())
        assertEquals("--", StatisticsInfo().formattedCurrentTraffic().first)
        assertEquals("0 B/s", StatusInfo().formattedSpeed("0"))
    }

    @Test fun coldStartPlanFailureIsRecordedWithoutPublishingAGlobalToastMessage() = runViewModelTest {
        val messages = GlobalMessageBus()
        val notifications = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            messages.messages.collect { notifications += it }
        }
        externalReply = { throw java.io.IOException("Synthetic plan service offline") }
        dataStore.saveCredentials("user", "password", "test-only")
        replies["getHomepageInfo"] = { HomepageInfo(connectDisconnect = "cellular") }
        replies["getStatisticsInfo"] = { StatisticsInfo() }
        val vm = retain(DashboardViewModel(repository, dataStore, messages))
        vm.setActive(true); runCurrent()
        repository.ensurePlanInfo(); runCurrent()

        assertEquals("套餐服务暂不可用", repository.planState.value.error)
        assertNull(vm.state.value.planInfo)
        assertFalse(vm.state.value.isPlanRefreshing)
        assertNull(vm.state.value.error) // This field only receives local status-read errors.
        assertEquals(DashboardConnectionStatus.Connected, vm.state.value.connectionStatus)
        assertTrue(notifications.isEmpty())
    }

    @Test fun manualPlanFailureAlsoClearsTheCardWithoutPublishingAGlobalToastMessage() = runViewModelTest {
        val messages = GlobalMessageBus()
        val notifications = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            messages.messages.collect { notifications += it }
        }
        externalReply = { """{"code":1,"data":{"packageName":"Synthetic plan"}}""" }
        dataStore.saveCredentials("user", "password", "test-only")
        replies["getHomepageInfo"] = { HomepageInfo(connectDisconnect = "cellular") }
        replies["getStatisticsInfo"] = { StatisticsInfo() }
        val vm = retain(DashboardViewModel(repository, dataStore, messages))
        vm.setActive(true); runCurrent()
        repository.ensurePlanInfo(); runCurrent()
        assertEquals("Synthetic plan", vm.state.value.planInfo?.packageName)

        externalReply = { throw java.io.IOException("Synthetic plan service offline") }
        vm.refresh(); runCurrent()
        repository.ensurePlanInfo(); runCurrent()
        assertEquals("套餐服务暂不可用", repository.planState.value.error)
        assertNull(vm.state.value.planInfo)
        assertFalse(vm.state.value.isPlanRefreshing)
        assertFalse(vm.state.value.isRefreshing)
        assertEquals(DashboardConnectionStatus.Connected, vm.state.value.connectionStatus)
        assertTrue(notifications.isEmpty())
    }

    @Test fun slowAndFailedExternalPlanCannotHoldPullAnimationOrLocalPolling() = runViewModelTest {
        val requested = CountDownLatch(1)
        val release = CountDownLatch(1)
        val externalCalls = java.util.concurrent.atomic.AtomicInteger()
        externalReply = {
            externalCalls.incrementAndGet()
            requested.countDown()
            check(release.await(5, TimeUnit.SECONDS))
            """{"code":1,"data":{"packageName":"Fresh plan"}}"""
        }
        dataStore.saveCredentials("user", "password", "test-only")
        replies["getHomepageInfo"] = { HomepageInfo(connectDisconnect = "cellular") }
        replies["getStatisticsInfo"] = { StatisticsInfo() }
        val vm = retain(DashboardViewModel(repository, dataStore, GlobalMessageBus()))
        try {
            vm.setActive(true); runCurrent()
            assertTrue(withContext(Dispatchers.IO) { requested.await(5, TimeUnit.SECONDS) })
            runCurrent()
            val ordersRevision = repository.planState.value.ordersRevision
            vm.refresh(); runCurrent()
            assertEquals(ordersRevision + 1, repository.planState.value.ordersRevision)
            assertEquals(1, externalCalls.get())
            assertFalse(vm.state.value.isRefreshing)
            assertTrue(vm.state.value.isPlanRefreshing)
            assertEquals(DashboardConnectionStatus.Connected, vm.state.value.connectionStatus)
            val before = calls.count { it == "getStatusInfo" }
            advanceTimeBy(5_000); runCurrent()
            assertTrue(calls.count { it == "getStatusInfo" } > before)
            assertTrue(vm.state.value.isPlanRefreshing)
        } finally { release.countDown() }
        repository.ensurePlanInfo(); runCurrent()
        assertEquals("Fresh plan", vm.state.value.planInfo?.packageName)
        assertNotNull(vm.state.value.planUpdatedAtMillis)
        externalReply = { throw java.io.IOException("external provider offline") }
        repository.getPlanInfo(); runCurrent()
        assertNull(vm.state.value.planInfo)
        assertNull(vm.state.value.planUpdatedAtMillis)
        assertEquals(DashboardConnectionStatus.Connected, vm.state.value.connectionStatus)
        assertEquals("cellular", vm.state.value.homepageInfo.connectDisconnect)
    }

    @Test fun pageCadencesReadOnlyVisibleBlocksAndRespectEntryTtl() = runViewModelTest {
        replies["getHomepageInfo"] = { HomepageInfo() }
        replies["getStatisticsInfo"] = { StatisticsInfo() }
        val home = retain(DashboardViewModel(repository, dataStore, GlobalMessageBus()))
        runCurrent(); assertTrue(calls.isEmpty())
        home.setActive(true); runCurrent()
        advanceTimeBy(60_000); runCurrent()
        assertEquals(31, calls.count { it == "getStatusInfo" })
        assertEquals(5, calls.count { it == "getHomepageInfo" })
        assertEquals(7, calls.count { it == "getStatisticsInfo" })
        assertEquals(3, calls.count { it == "getEngineeringInfo" })
        home.removeDashboardCard(com.flymero.mifimanager.ui.dashboard.DashboardCardType.NetworkConnection)
        home.removeDashboardCard(com.flymero.mifimanager.ui.dashboard.DashboardCardType.TrafficStats)
        runCurrent(); advanceTimeBy(60_000); runCurrent()
        assertEquals(7, calls.count { it == "getStatisticsInfo" })
        assertEquals(3, calls.count { it == "getEngineeringInfo" })
        home.setActive(false); runCurrent()
        val wifi = retain(WifiViewModel(repository))
        wifi.setActive(true); runCurrent()
        assertEquals(1, calls.count { it == "getWlanInfo" })
        advanceTimeBy(60_000); runCurrent()
        assertEquals(1, calls.count { it == "getWlanInfo" })
        wifi.setActive(false); wifi.setActive(true); runCurrent()
        assertEquals(2, calls.count { it == "getWlanInfo" })
        wifi.setActive(false); wifi.setActive(true); runCurrent()
        assertEquals(2, calls.count { it == "getWlanInfo" })
        wifi.setActive(false); runCurrent()
        val devices = retain(DevicesViewModel(repository, GlobalMessageBus()))
        devices.setActive(true); runCurrent()
        advanceTimeBy(60_000); runCurrent()
        assertEquals(5, calls.count { it == "getDeviceManagementInfo" })
        assertEquals(2, calls.count { it == "getWlanMacFiltersInfo" })
    }

    @Test fun wifiWriteConfirmationReadsOnlyItsTarget() = runViewModelTest {
        val vm = retain(WifiViewModel(repository))
        vm.setActive(true); runCurrent(); vm.setActive(false); runCurrent()
        val beforeSecurity = calls.count { it == "getWlanSecurityInfo" }
        val beforeWps = calls.count { it == "getWlanWpsInfo" }
        replies["getWlanInfo"] = { WlanInfo(wlanEnable = "0") }
        vm.setWifiEnabled(false); runCurrent()
        advanceTimeBy(2_001); runCurrent()
        assertEquals(OperationPhase.Confirmed, repository.operations.state.value.phase)
        assertEquals(beforeSecurity, calls.count { it == "getWlanSecurityInfo" })
        assertEquals(beforeWps, calls.count { it == "getWlanWpsInfo" })
        assertEquals(1, calls.count { it == "setWlan" })
    }

    @Test fun openingNetworkSheetsDoesNotClearCardsEvenBeforeCacheDelivery() = runViewModelTest {
        val vm = readyDevice()
        replies["getWlanMacFiltersInfo"] = { WlanMacFiltersInfo(enable = "1", mode = "2") }
        runCurrent()
        val initial = vm.state.value
        val lan = localNetworkSummary(initial.dhcpInfo, initial.dhcpReady)
        val blacklist = blacklistSummary(initial.macFiltersInfo, initial.macFiltersReady, false)
        assertTrue(blacklist.checked)
        for (sheet in listOf("DHCP", "DNS", "STATIC_IP", "BLACKLIST")) {
            vm.setActive(false)
            vm.setActive(true, sheet)
            val opening = vm.state.value
            assertEquals(sheet, lan, localNetworkSummary(opening.dhcpInfo, opening.dhcpReady))
            assertEquals(sheet, blacklist, blacklistSummary(opening.macFiltersInfo, opening.macFiltersReady, opening.isMacFilterSyncing))
            runCurrent()
            assertTrue(vm.state.value.canEditDhcp)
            assertTrue(vm.state.value.canEditMacFilters)
            vm.setActive(true); runCurrent()
        }
        assertEquals(1, calls.count { it == "getDhcpInfo" })
        assertEquals(1, calls.count { it == "getWlanMacFiltersInfo" })
    }

    @Test fun slowLanSheetReadKeepsSummaryButBlocksWritesUntilNewDataArrives() = runViewModelTest {
        val vm = readyDevice(); runCurrent()
        val original = vm.state.value.dhcpInfo
        advanceTimeBy(5_001)
        pendingReplies["getDhcpInfo"] = { reply ->
            backgroundScope.launch {
                delay(500)
                reply.resumeWith(Result.success(original.copy(dnsEnable = "1")))
            }
        }
        vm.setActive(true, "DNS"); runCurrent()
        val waiting = vm.state.value
        assertEquals("自动", localNetworkSummary(waiting.dhcpInfo, waiting.dhcpReady).dns)
        assertFalse(waiting.canEditDhcp)
        assertTrue(waiting.canEditMacFilters)
        vm.saveDns(false, "", ""); runCurrent()
        assertFalse(calls.contains("setLan"))
        advanceTimeBy(500); runCurrent()
        val updated = vm.state.value
        assertEquals("自定义", localNetworkSummary(updated.dhcpInfo, updated.dhcpReady).dns)
        assertTrue(updated.canEditDhcp)
        assertEquals(2, calls.count { it == "getDhcpInfo" })
    }

    @Test fun slowBlacklistReadKeepsSwitchCheckedUntilActualFailure() = runViewModelTest {
        val vm = readyDevice()
        replies["getWlanMacFiltersInfo"] = { WlanMacFiltersInfo(enable = "1", mode = "2") }
        runCurrent()
        advanceTimeBy(5_001)
        pendingReplies["getWlanMacFiltersInfo"] = { reply ->
            backgroundScope.launch {
                delay(500)
                reply.resumeWith(Result.failure(IllegalStateException("synthetic filter failure")))
            }
        }
        vm.setActive(true, "BLACKLIST"); runCurrent()
        val waiting = vm.state.value
        val summary = blacklistSummary(waiting.macFiltersInfo, waiting.macFiltersReady, waiting.isMacFilterSyncing)
        assertTrue(summary.checked)
        assertEquals("已启用 · 已保存 0 条", summary.status)
        assertFalse(waiting.canEditMacFilters)
        assertTrue(waiting.canEditDhcp)
        vm.setMacBlacklistEnabled(false); runCurrent()
        assertFalse(calls.contains("setWlanMacFilters"))
        advanceTimeBy(500); runCurrent()
        val failed = vm.state.value
        assertFalse(failed.macFiltersReady)
        assertFalse(failed.canEditMacFilters)
        assertEquals(WlanMacFiltersInfo(), failed.macFiltersInfo)
        assertTrue(failed.dhcpReady)
    }

    @Test fun dismissingBlacklistDuringReadRestoresPageEditingAndIgnoresLateReply() = runViewModelTest {
        val vm = readyDevice()
        val original = WlanMacFiltersInfo(enable = "1", mode = "2")
        replies["getWlanMacFiltersInfo"] = { original }
        runCurrent()
        advanceTimeBy(5_001)
        lateinit var delayed: Continuation<Any?>
        pendingReplies["getWlanMacFiltersInfo"] = { delayed = it }
        vm.setActive(true, "BLACKLIST"); runCurrent()
        assertFalse(vm.state.value.canEditMacFilters)
        vm.setActive(false, "BLACKLIST")
        vm.setActive(true); runCurrent()
        assertTrue(vm.state.value.canEditMacFilters)
        assertEquals(original, vm.state.value.macFiltersInfo)
        delayed.resumeWith(Result.success(original.copy(enable = "0"))); runCurrent()
        assertEquals(original, vm.state.value.macFiltersInfo)
        assertTrue(vm.state.value.canEditMacFilters)
        assertEquals(2, calls.count { it == "getWlanMacFiltersInfo" })
    }

    @Test fun settingsSheetOnlyReadsItsOwnDataAndFirmwareIsSessionCached() = runViewModelTest {
        val vm = readyDevice(); runCurrent()
        advanceTimeBy(60_000); runCurrent()
        assertEquals(5, calls.count { it == "getSimInfo" })
        assertEquals(1, calls.count { it == "getDhcpInfo" })
        assertEquals(1, calls.count { it == "getFirmwareInfo" })
        vm.setActive(true, "BLACKLIST"); runCurrent()
        val simReads = calls.count { it == "getSimInfo" }
        advanceTimeBy(30_000); runCurrent()
        assertEquals(simReads, calls.count { it == "getSimInfo" })
        assertEquals(4, calls.count { it == "getWlanMacFiltersInfo" })
        vm.setActive(true, "DNS"); runCurrent()
        advanceTimeBy(60_000); runCurrent()
        assertEquals(2, calls.count { it == "getDhcpInfo" })
        assertEquals(4, calls.count { it == "getWlanMacFiltersInfo" })
        vm.setActive(true); runCurrent()
        assertEquals(1, calls.count { it == "getFirmwareInfo" })
    }

    @Test fun packagesDoNotRefreshOnVisibilityOrAgeAndOrdersOnlyRefreshWhileOpen() = runViewModelTest {
        val externalCalls = java.util.concurrent.atomic.AtomicInteger()
        externalReply = { externalCalls.incrementAndGet(); """{"code":1,"data":{"packageName":"Test plan"}}""" }
        dataStore.saveCredentials("test", "test", "synthetic")
        replies["getHomepageInfo"] = { HomepageInfo() }
        replies["getStatisticsInfo"] = { StatisticsInfo() }
        val vm = retain(DashboardViewModel(repository, dataStore, GlobalMessageBus()))
        repository.ensurePlanInfo(); runCurrent()
        assertEquals(1, externalCalls.get())
        vm.setActive(true); runCurrent(); vm.setActive(false)
        advanceTimeBy(600_000); runCurrent(); vm.setActive(true); runCurrent()
        assertEquals(1, externalCalls.get())
        vm.setActive(false)
        externalReply = { externalCalls.incrementAndGet(); """{"code":1,"data":[]}""" }
        fun awaitOrders() {
            repeat(500) {
                runCurrent()
                if (!vm.state.value.isOrderLoading) return
                Thread.sleep(10) // Freeze virtual TTL while the synthetic HTTP callback completes.
            }
            error("Synthetic order read did not complete")
        }
        vm.setOrdersVisible(true); awaitOrders()
        assertEquals(2, externalCalls.get())
        vm.setOrdersVisible(false); runCurrent()
        advanceTimeBy(30_000); vm.setOrdersVisible(true); awaitOrders()
        assertEquals(2, externalCalls.get())
        advanceTimeBy(30_000); awaitOrders()
        assertEquals(3, externalCalls.get())
        vm.setOrdersVisible(false); advanceTimeBy(120_000); runCurrent()
        assertEquals(3, externalCalls.get())
        vm.setOrdersVisible(true); awaitOrders()
        assertEquals(4, externalCalls.get())
        externalReply = { externalCalls.incrementAndGet(); throw java.io.IOException("synthetic orders failure") }
        advanceTimeBy(60_000); awaitOrders()
        assertNotNull(vm.state.value.orderError)
        advanceTimeBy(10_000); runCurrent()
        assertEquals(5, externalCalls.get()) // No retry loop from an already-expired successful cache.
        vm.setOrdersVisible(false)
        externalReply = { externalCalls.incrementAndGet(); """{"code":1,"data":{"packageName":"New plan"}}""" }
        vm.refresh(); runCurrent(); repository.ensurePlanInfo(); runCurrent()
        assertEquals(6, externalCalls.get())
        assertEquals("New plan", vm.state.value.planInfo?.packageName)
    }

    private fun TestScope.awaitOrderRead(vm: DashboardViewModel) {
        repeat(500) {
            runCurrent()
            if (!vm.state.value.isOrderLoading) return
            Thread.sleep(10)
        }
        error("Synthetic order read did not complete")
    }

    @Test fun homePullInvalidatesUnexpiredOrdersButWaitsUntilTheyAreOpened() = runViewModelTest {
        val plans = java.util.concurrent.atomic.AtomicInteger()
        val orders = java.util.concurrent.atomic.AtomicInteger()
        externalRequestReply = { request ->
            if (request.url.encodedPath.endsWith("loginCard")) {
                plans.incrementAndGet()
                """{"code":1,"data":{"packageName":"Test plan"}}"""
            } else {
                orders.incrementAndGet()
                """{"code":1,"data":[{"order_no":"synthetic-order"}]}"""
            }
        }
        dataStore.saveRechargeNo("synthetic")
        replies["getHomepageInfo"] = { HomepageInfo() }
        replies["getStatisticsInfo"] = { StatisticsInfo() }
        val vm = retain(DashboardViewModel(repository, dataStore, GlobalMessageBus()))
        repository.ensurePlanInfo(); runCurrent()
        vm.setOrdersVisible(true); awaitOrderRead(vm)
        vm.setOrdersVisible(false)
        assertEquals(1, orders.get())
        vm.refresh(); runCurrent(); repository.ensurePlanInfo(); runCurrent()
        assertEquals(2, plans.get())
        assertEquals(1, orders.get())
        assertTrue(vm.state.value.orderList.isEmpty())
        vm.setOrdersVisible(true); awaitOrderRead(vm)
        assertEquals(2, orders.get())
    }

    @Test fun numberChangeCannotReuseUnexpiredOrdersInTheSameViewModel() = runViewModelTest {
        externalRequestReply = { request ->
            if (request.url.encodedPath.endsWith("loginCard")) {
                """{"code":1,"data":{"packageName":"Test plan"}}"""
            } else """{"code":1,"data":[{"order_no":"synthetic-old-order"}]}"""
        }
        dataStore.saveRechargeNo("test-device-001")
        val vm = retain(DashboardViewModel(repository, dataStore, GlobalMessageBus()))
        repository.ensurePlanInfo(); runCurrent()
        vm.setOrdersVisible(true); awaitOrderRead(vm)
        assertEquals("synthetic-old-order", vm.state.value.orderList.single().orderNo)
        vm.setOrdersVisible(false)
        dataStore.saveRechargeNo("test-device-002")
        vm.setOrdersVisible(true); awaitOrderRead(vm)
        assertTrue(vm.state.value.orderList.isEmpty())
        assertNotNull(vm.state.value.orderError)
    }

    @Test fun ordersWaitForInFlightProviderDiscoveryAndUseItsResult() = runViewModelTest {
        val requested = CountDownLatch(1)
        val release = CountDownLatch(1)
        val orderHosts = java.util.concurrent.CopyOnWriteArrayList<String>()
        externalRequestReply = { request ->
            if (request.url.encodedPath.endsWith("loginCard")) {
                if (request.url.host == "gdey.ruijiadashop.cn") {
                    requested.countDown()
                    check(release.await(5, TimeUnit.SECONDS))
                    """{"code":0,"msg":"not found"}"""
                } else """{"code":1,"data":{"packageName":"Test plan"}}"""
            } else {
                orderHosts += request.url.host
                """{"code":1,"data":[]}"""
            }
        }
        dataStore.saveRechargeNo("synthetic")
        context.getSharedPreferences("mifi_prefs", Context.MODE_PRIVATE).edit()
            .putString("plan_provider_recharge_no", "synthetic").putString("plan_provider_key", "xuanxiao").apply()
        val vm = retain(DashboardViewModel(repository, dataStore, GlobalMessageBus()))
        try {
            runCurrent()
            assertTrue(withContext(Dispatchers.IO) { requested.await(5, TimeUnit.SECONDS) })
            vm.setOrdersVisible(true); runCurrent()
            assertTrue(vm.state.value.isOrderLoading)
            assertTrue(orderHosts.isEmpty())
        } finally { release.countDown() }
        repository.ensurePlanInfo(); runCurrent(); awaitOrderRead(vm)
        assertEquals(listOf("pddwifi.gzkpiot.com"), orderHosts)
    }

    @Test fun carrierEnrichmentWaitsForFreshIdentityButDoesNotDelaySimCompletion() = runViewModelTest {
        val vm = readyDevice(); runCurrent()
        replies["getSimInfo"] = {
            SimInfo(switchMode = "1", soleSimId = "2", currentSimId = "2",
                simList = listOf(SimCard(simId = "2", simPresent = "1", simIccid = "new-card")))
        }
        pendingReplies["getHomepageInfo"] = { reply ->
            backgroundScope.launch {
                delay(5_000)
                reply.resumeWith(Result.success(HomepageInfo(networkName = "Old carrier", iccid = "old-card")))
            }
        }
        vm.switchSim("2"); advanceTimeBy(2_000); runCurrent()
        assertFalse(vm.state.value.operationInProgress)
        assertEquals("", vm.state.value.homepageInfo.networkName)
        advanceTimeBy(5_000); runCurrent()
        assertEquals("", vm.state.value.homepageInfo.networkName)
        assertNull(vm.state.value.actionResult)
        assertEquals(1, calls.count { it == "setSimConfig" })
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
