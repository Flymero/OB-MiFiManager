@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.flymero.mifimanager

import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import com.flymero.mifimanager.data.api.DigestAuthInterceptor
import com.flymero.mifimanager.data.api.MiFiApi
import com.flymero.mifimanager.data.local.DataStoreHelper
import com.flymero.mifimanager.data.model.*
import com.flymero.mifimanager.data.repository.MiFiRepository
import com.flymero.mifimanager.data.repository.OperationPhase
import com.flymero.mifimanager.ui.GlobalMessageBus
import com.flymero.mifimanager.ui.device.DeviceState
import com.flymero.mifimanager.ui.device.DeviceViewModel
import com.flymero.mifimanager.ui.device.DeviceConfirmationAction
import com.flymero.mifimanager.ui.device.resolveDeviceActionConfirmation
import com.flymero.mifimanager.ui.devices.DevicesViewModel
import com.flymero.mifimanager.ui.signal.SignalViewModel
import com.flymero.mifimanager.ui.wifi.*
import java.lang.reflect.Proxy
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.COROUTINE_SUSPENDED
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.*
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class StateRecoveryRegressionTest {
    private val dispatcher = StandardTestDispatcher()
    private val store = ViewModelStore()
    private val calls = mutableListOf<String>()
    private val pending = mutableMapOf<String, (Continuation<Any?>) -> Unit>()
    private val replies = mutableMapOf<String, () -> Any>(
        "getHomepageInfo" to { HomepageInfo(deviceName = "OLD", connectDisconnect = "cellular") },
        "getWanInfo" to { WanInfo() },
        "getDhcpInfo" to { DhcpInfo() },
        "getApnProfileInfo" to { ApnProfileInfo() },
        "getSimInfo" to { SimInfo() },
        "getFirmwareInfo" to { FirmwareInfo() },
        "getWlanInfo" to { WlanInfo(wlanEnable = "1") },
        "getWlanSecurityInfo" to { WlanSecurityInfo(mode = "Mixed", mixed = WpaConfig(key = "synthetic")) },
        "getWlanWpsInfo" to { WpsInfo("0") },
        "getDeviceManagementInfo" to { DeviceManagementInfo(clientList = listOf(ClientDevice(mac = OTHER_MAC, status = "1"))) },
        "getWlanMacFiltersInfo" to { WlanMacFiltersInfo(enable = "0", mode = "2", currentDeviceMac = SELF_MAC) },
        "getEngineeringInfo" to { EngineeringInfo(lte = LteInfo(rsrp = "73")) },
        "getStatusInfo" to { StatusInfo(runSeconds = "123") },
        "getWanPdpContextInfo" to { WanPdpContextInfo() },
        "setWlan" to { ApiResult("success") },
        "setDeviceManagement" to { ApiResult("success") }
    )
    private val preferenceValues = mutableMapOf<String, Any>()
    private val preferenceEditor: SharedPreferences.Editor = Proxy.newProxyInstance(SharedPreferences.Editor::class.java.classLoader, arrayOf(SharedPreferences.Editor::class.java)) { proxy, method, args ->
        when (method.name) {
            "putString", "putBoolean" -> { preferenceValues[args!![0] as String] = args[1]; proxy }
            "remove" -> { preferenceValues.remove(args!![0]); proxy }
            "clear" -> { preferenceValues.clear(); proxy }
            "commit" -> true
            "apply" -> null
            else -> proxy
        }
    } as SharedPreferences.Editor
    private val preferences = Proxy.newProxyInstance(SharedPreferences::class.java.classLoader, arrayOf(SharedPreferences::class.java)) { _, method, args ->
        when (method.name) {
            "edit" -> preferenceEditor
            "getString", "getBoolean" -> preferenceValues[args!![0]] ?: args[1]
            "contains" -> preferenceValues.containsKey(args!![0])
            "getAll" -> preferenceValues.toMap()
            else -> null
        }
    } as SharedPreferences
    private val context = object : ContextWrapper(null) {
        override fun getSharedPreferences(name: String?, mode: Int) = preferences
    }
    private val data = DataStoreHelper(context, TestCredentialCipher())
    private val api = Proxy.newProxyInstance(MiFiApi::class.java.classLoader, arrayOf(MiFiApi::class.java)) { _, method, args ->
        calls += method.name
        @Suppress("UNCHECKED_CAST") val continuation = args!!.last() as Continuation<Any?>
        pending[method.name]?.let { it(continuation); return@newProxyInstance COROUTINE_SUSPENDED }
        try { replies[method.name]?.invoke() ?: error("Unexpected API: ${method.name}") }
        catch (error: Exception) { continuation.resumeWith(Result.failure(error)); COROUTINE_SUSPENDED }
    } as MiFiApi
    private val repository = MiFiRepository(api, DigestAuthInterceptor(), OkHttpClient(), data)

    @Before fun setUp() { Dispatchers.setMain(dispatcher); repository.readClock = { dispatcher.scheduler.currentTime } }
    @After fun tearDown() { store.clear(); repository.sessionScope.cancel(); Dispatchers.resetMain() }
    private fun <T : ViewModel> retain(vm: T): T { store.put(vm.javaClass.name, vm); return vm }

    @Test fun settingsBatchCannotRestoreResultsCompletedBeforeInvalidation() = runTest(dispatcher) {
        var delayed: Continuation<Any?>? = null
        pending["getDhcpInfo"] = { delayed = it }
        val vm = retain(DeviceViewModel(repository, data, GlobalMessageBus())); vm.refresh()
        runCurrent()
        repository.invalidateLocalData(); runCurrent()
        delayed!!.resumeWith(Result.success(DhcpInfo())); runCurrent()
        assertEquals("", vm.state.value.homepageInfo.deviceName)
        assertFalse(vm.state.value.routerReachable)
        assertFalse(vm.state.value.wanReady)
        assertEquals("", repository.snapshot<DeviceState>("settings")?.homepageInfo?.deviceName)
    }

    @Test fun wifiBatchCannotRestoreResultsCompletedBeforeInvalidation() = runTest(dispatcher) {
        var delayed: Continuation<Any?>? = null
        pending["getWlanSecurityInfo"] = { delayed = it }
        val vm = retain(WifiViewModel(repository)); vm.refresh(); runCurrent()
        repository.invalidateLocalData(); runCurrent()
        delayed!!.resumeWith(Result.success(WlanSecurityInfo(mode = "Mixed"))); runCurrent()
        assertFalse(vm.state.value.wlanReady)
        assertFalse(vm.state.value.securityReady)
        assertFalse(repository.snapshot<WifiState>("wifi")!!.wlanReady)
        vm.setWifiEnabled(false); runCurrent()
        assertEquals(0, calls.count { it == "setWlan" })
    }

    @Test fun devicesBatchCannotRestoreResultsCompletedBeforeInvalidation() = runTest(dispatcher) {
        var delayed: Continuation<Any?>? = null
        pending["getWlanMacFiltersInfo"] = { delayed = it }
        val vm = retain(DevicesViewModel(repository, GlobalMessageBus()))
        vm.setActive(true); runCurrent()
        vm.setActive(false); repository.invalidateLocalData(); runCurrent()
        delayed!!.resumeWith(Result.success(WlanMacFiltersInfo())); runCurrent()
        assertTrue(vm.state.value.deviceInfo.clientList.isEmpty())
        assertFalse(vm.state.value.devicesReady)
        vm.setActive(false)
    }

    @Test fun signalBatchCannotRestoreResultsCompletedBeforeInvalidation() = runTest(dispatcher) {
        var delayed: Continuation<Any?>? = null
        pending["getWanPdpContextInfo"] = { delayed = it }
        val vm = retain(SignalViewModel(repository))
        vm.setActive(true); runCurrent()
        vm.setActive(false); repository.invalidateLocalData(); runCurrent()
        delayed!!.resumeWith(Result.success(WanPdpContextInfo())); runCurrent()
        assertNull(vm.state.value.engineeringInfo.lte)
        assertFalse(vm.state.value.connectionFresh)
        assertEquals(0L, vm.state.value.localCurrentConnSeconds)
        vm.setActive(false)
    }

    @Test fun settingsRebootConfirmationDefersTheWriteAndCannotSubmitTwice() = runTest(dispatcher) {
        verifySettingsConfirmation(DeviceConfirmationAction.Restart, "restartDevice")
    }

    @Test fun settingsFactoryResetConfirmationDefersTheWriteAndCannotSubmitTwice() = runTest(dispatcher) {
        verifySettingsConfirmation(DeviceConfirmationAction.FactoryReset, "restoreFactory")
    }

    private fun TestScope.verifySettingsConfirmation(action: DeviceConfirmationAction, apiName: String) {
        var write: Continuation<Any?>? = null
        pending[apiName] = { write = it }
        repository.saveSnapshot("settings", DeviceState(isLoading = false, routerReachable = true))
        val vm = retain(DeviceViewModel(repository, data, GlobalMessageBus())); runCurrent()
        val initial = vm.state.value
        fun confirm(confirmed: Boolean) {
            when (resolveDeviceActionConfirmation(action, confirmed, vm.state.value)) {
                DeviceConfirmationAction.Restart -> vm.restartDevice()
                DeviceConfirmationAction.FactoryReset -> vm.restoreFactory()
                null -> Unit
            }
        }

        confirm(false); runCurrent()
        assertEquals(initial, vm.state.value)
        assertEquals(0, calls.count { it == apiName })
        confirm(true); runCurrent()
        assertNotNull(write)
        assertTrue(vm.state.value.operationInProgress)
        assertEquals(1, calls.count { it == apiName })
        confirm(true); runCurrent()
        assertEquals(1, calls.count { it == apiName })
        // Synthetic rejected write: never reboot/reset hardware or change the test session.
        write!!.resumeWith(Result.failure(IllegalStateException("Synthetic action rejection"))); runCurrent()
        assertEquals(OperationPhase.Failed, repository.operations.state.value.phase)
        assertFalse(vm.state.value.isLoggedOut)
        assertFalse(repository.mutationBusy)
        assertEquals(1, calls.count { it == apiName })
    }

    @Test fun wifiOffConfirmationDefersTheRouterWriteAndCannotSubmitItTwice() = runTest(dispatcher) {
        var write: Continuation<Any?>? = null
        pending["setWlan"] = { write = it }
        val vm = retain(WifiViewModel(repository)).also { it.setActive(true) }; runCurrent()
        val intent = WifiToggleIntent(WifiToggleControl.WifiPower, checked = false)
        val initial = vm.state.value
        assertEquals(WifiToggleDecision.Confirm(intent), decideWifiToggle(intent, current = true, enabled = initial.canEditWlan))
        resolveWifiToggleConfirmation(intent, confirmed = false, current = true, enabled = initial.canEditWlan)
            ?.let { vm.setWifiEnabled(it.checked) }
        runCurrent()
        assertEquals(initial, vm.state.value)
        assertEquals(0, calls.count { it == "setWlan" })

        resolveWifiToggleConfirmation(intent, confirmed = true, current = true, enabled = vm.state.value.canEditWlan)
            ?.let { vm.setWifiEnabled(it.checked) }
        runCurrent()
        assertTrue(vm.state.value.isSaving)
        assertEquals(1, calls.count { it == "setWlan" })
        assertNull(resolveWifiToggleConfirmation(intent, confirmed = true, current = true, enabled = vm.state.value.canEditWlan))
        replies["getWlanInfo"] = { WlanInfo(wlanEnable = "0") }
        write!!.resumeWith(Result.success(ApiResult("success"))); runCurrent()
        advanceTimeBy(2_001); runCurrent()
        assertEquals(OperationPhase.Confirmed, repository.operations.state.value.phase)
        assertEquals("0", vm.state.value.wlanInfo.wlanEnable)
        assertEquals(1, calls.count { it == "setWlan" })
    }

    @Test fun hiddenSsidConfirmationDoesNotWriteUntilTheExplicitSecuritySave() = runTest(dispatcher) {
        val server = WlanSecurityInfo(
            ssid = "004d006900460069", ssidBcast = "1", mode = "Mixed", mixed = WpaConfig(key = "synthetic")
        )
        replies["getWlanSecurityInfo"] = { server }
        replies["setWlanSecurity"] = { ApiResult("success") }
        val vm = retain(WifiViewModel(repository)).also { it.setActive(true) }; runCurrent()
        val initial = vm.state.value
        val intent = WifiToggleIntent(WifiToggleControl.HiddenSsid, checked = true)
        val accepted = resolveWifiToggleConfirmation(intent, confirmed = true, current = false, enabled = initial.canEditSecurity)!!
        val draft = WifiEditorPresentation.from(initial.securityInfo, initial.wlanInfo, true, true)
            .withHiddenSsid(accepted.checked)
        runCurrent()
        assertFalse(draft.security.broadcast)
        assertEquals(initial, vm.state.value)
        assertEquals(0, calls.count { it == "setWlanSecurity" })
        assertEquals(0, calls.count { it == "setWlan" })

        replies["getWlanSecurityInfo"] = { server.copy(ssidBcast = "0") }
        vm.saveSecurity(draft.security.ssid, draft.security.password, draft.security.mode, draft.security.broadcast)
        runCurrent(); advanceTimeBy(2_001); runCurrent()
        assertEquals(OperationPhase.Confirmed, repository.operations.state.value.phase)
        assertEquals(1, calls.count { it == "setWlanSecurity" })
        assertEquals("0", vm.state.value.securityInfo.ssidBcast)
    }

    @Test fun wifiSubmissionAndConfirmationSurvivePageDisposalWithoutRepeatingWrite() = runTest(dispatcher) {
        var write: Continuation<Any?>? = null
        pending["setWlan"] = { write = it }
        val first = retain(WifiViewModel(repository)).also { it.setActive(true) }; runCurrent()
        first.setWifiEnabled(false); runCurrent()
        assertNotNull(write)
        store.clear()
        val replacement = retain(WifiViewModel(repository)).also { it.setActive(true) }; runCurrent()
        assertTrue(replacement.state.value.isSaving)
        assertFalse(replacement.state.value.canEditWlan)
        replies["getWlanInfo"] = { WlanInfo(wlanEnable = "0") }
        write!!.resumeWith(Result.success(ApiResult("success"))); runCurrent()
        advanceTimeBy(2_001); runCurrent()
        assertEquals(1, calls.count { it == "setWlan" })
        assertEquals(OperationPhase.Confirmed, repository.operations.state.value.phase)
        assertFalse(repository.mutationBusy)
        assertFalse(replacement.state.value.isSaving)
        assertEquals("WiFi已关闭", replacement.state.value.saveResult)
        assertEquals("0", replacement.state.value.wlanInfo.wlanEnable)
        assertEquals("0", repository.snapshot<WifiState>("wifi")?.wlanInfo?.wlanEnable)
    }

    @Test fun wifiUnconfirmedResultRemainsVisibleAfterPageDisposal() = runTest(dispatcher) {
        val first = retain(WifiViewModel(repository)).also { it.setActive(true) }; runCurrent()
        first.setWifiEnabled(false); runCurrent()
        store.clear()
        advanceTimeBy(90_001); runCurrent()
        val replacement = retain(WifiViewModel(repository)).also { it.setActive(true) }; runCurrent()
        assertEquals(OperationPhase.Failed, repository.operations.state.value.phase)
        assertEquals("结果未知，请刷新查看", replacement.state.value.saveResult)
        assertFalse(replacement.state.value.isSaving)
        assertFalse(repository.mutationBusy)
        assertEquals(1, calls.count { it == "setWlan" })
        replacement.clearResult()
        store.clear()
        val revisited = retain(WifiViewModel(repository)).also { it.setActive(true) }; runCurrent()
        assertNull(revisited.state.value.saveResult)
    }

    @Test fun wifiResultIsPublishedOnceWhenTheUiImmediatelyConsumesIt() = runTest(dispatcher) {
        val vm = retain(WifiViewModel(repository)).also { it.setActive(true) }; runCurrent()
        val shown = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.state.collect { state -> state.saveResult?.let { shown += it; vm.clearResult() } }
        }
        replies["getWlanInfo"] = { WlanInfo(wlanEnable = "0") }
        vm.setWifiEnabled(false); runCurrent()
        advanceTimeBy(2_001); runCurrent()
        assertEquals(listOf("WiFi已关闭"), shown)
        assertNull(vm.state.value.saveResult)
        store.clear()
        val replacement = retain(WifiViewModel(repository)).also { it.setActive(true) }; runCurrent()
        assertNull(replacement.state.value.saveResult)
        assertEquals(1, calls.count { it == "setWlan" })
    }

    @Test fun wifiResultCompletedOffPageIsShownOnReturnOnlyUntilConsumed() = runTest(dispatcher) {
        val first = retain(WifiViewModel(repository)).also { it.setActive(true) }; runCurrent()
        first.setWifiEnabled(false); runCurrent()
        store.clear()
        replies["getWlanInfo"] = { WlanInfo(wlanEnable = "0") }
        advanceTimeBy(4_001); runCurrent()
        val replacement = retain(WifiViewModel(repository)).also { it.setActive(true) }; runCurrent()
        assertEquals("WiFi已关闭", replacement.state.value.saveResult)
        replacement.clearResult()
        store.clear()
        val revisited = retain(WifiViewModel(repository)).also { it.setActive(true) }; runCurrent()
        assertNull(revisited.state.value.saveResult)
    }

    @Test fun wifiTimeoutDoesNotRepopulateAnInvalidatedSnapshotFromDisposedPage() = runTest(dispatcher) {
        val first = retain(WifiViewModel(repository)).also { it.setActive(true) }; runCurrent()
        first.setWifiEnabled(false); runCurrent()
        store.clear()
        advanceTimeBy(89_001); runCurrent()
        repository.invalidateLocalData(); runCurrent()
        advanceTimeBy(1_000); runCurrent()
        assertEquals(OperationPhase.Failed, repository.operations.state.value.phase)
        assertNull(repository.snapshot<WifiState>("wifi"))
        assertFalse(repository.mutationBusy)
    }

    @Test fun endingSessionDiscardsOldWifiOperationAndItsLateReply() = runTest(dispatcher) {
        var write: Continuation<Any?>? = null
        pending["setWlan"] = { write = it }
        val first = retain(WifiViewModel(repository)).also { it.setActive(true) }; runCurrent()
        first.setWifiEnabled(false); runCurrent()
        store.clear()
        repository.endSession(); runCurrent()
        replies["getWlanInfo"] = { WlanInfo(wlanEnable = "1") }
        val replacement = retain(WifiViewModel(repository)).also { it.setActive(true) }; runCurrent()
        write!!.resumeWith(Result.success(ApiResult("success"))); runCurrent()
        advanceTimeBy(2_001); runCurrent()
        assertEquals(OperationPhase.Idle, repository.operations.state.value.phase)
        assertFalse(replacement.state.value.isSaving)
        assertNull(replacement.state.value.saveResult)
        assertEquals("1", replacement.state.value.wlanInfo.wlanEnable)
        assertFalse(repository.mutationBusy)
    }

    @Test fun deviceBlockConfirmationSurvivesPageDisposalAndRestoresPolling() = runTest(dispatcher) {
        var write: Continuation<Any?>? = null
        pending["setDeviceManagement"] = { write = it }
        val first = retain(DevicesViewModel(repository, GlobalMessageBus()))
        first.setActive(true); runCurrent()
        first.blockDevice(OTHER_MAC); runCurrent()
        store.clear()
        val replacement = retain(DevicesViewModel(repository, GlobalMessageBus()))
        replacement.setActive(true); runCurrent()
        assertTrue(replacement.state.value.isActing)
        replies["getDeviceManagementInfo"] = { DeviceManagementInfo(clientList = listOf(ClientDevice(mac = OTHER_MAC, status = "2"))) }
        write!!.resumeWith(Result.success(ApiResult("success"))); runCurrent()
        advanceTimeBy(1_001); runCurrent()
        assertEquals(OperationPhase.Confirmed, repository.operations.state.value.phase)
        assertFalse(replacement.state.value.isActing)
        assertEquals("2", replacement.state.value.deviceInfo.clientList.single().status)
        assertEquals(1, calls.count { it == "setDeviceManagement" })
        val reads = calls.count { it == "getDeviceManagementInfo" }
        advanceTimeBy(15_001); runCurrent()
        assertTrue(calls.count { it == "getDeviceManagementInfo" } > reads)
        replacement.setActive(false)
    }

    private companion object {
        const val SELF_MAC = "02:00:00:00:00:01"
        const val OTHER_MAC = "02:00:00:00:00:02"
    }
}
