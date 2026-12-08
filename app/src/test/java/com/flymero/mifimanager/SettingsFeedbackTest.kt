@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.flymero.mifimanager

import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.lifecycle.ViewModelStore
import com.flymero.mifimanager.data.api.DigestAuthInterceptor
import com.flymero.mifimanager.data.api.MiFiApi
import com.flymero.mifimanager.data.local.DataStoreHelper
import com.flymero.mifimanager.data.repository.MiFiRepository
import com.flymero.mifimanager.data.repository.OperationPhase
import com.flymero.mifimanager.ui.GlobalMessageBus
import com.flymero.mifimanager.ui.device.DeviceState
import com.flymero.mifimanager.ui.device.DeviceViewModel
import java.lang.reflect.Proxy
import java.net.ConnectException
import java.net.SocketTimeoutException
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

class SettingsFeedbackTest {
    private val dispatcher = StandardTestDispatcher()
    private val store = ViewModelStore()
    private val messages = GlobalMessageBus()
    private var restoreError: Exception? = null
    private var restoreCalls = 0
    private val preferenceValues = mutableMapOf<String, Any>()
    private val preferenceEditor = Proxy.newProxyInstance(SharedPreferences.Editor::class.java.classLoader,
        arrayOf(SharedPreferences.Editor::class.java)) { proxy, method, args ->
        when (method.name) {
            "putString", "putBoolean" -> { preferenceValues[args!![0] as String] = args[1]; proxy }
            "remove" -> { preferenceValues.remove(args!![0]); proxy }
            "clear" -> { preferenceValues.clear(); proxy }
            "commit" -> true
            "apply" -> null
            else -> proxy
        }
    } as SharedPreferences.Editor
    private val preferences = Proxy.newProxyInstance(SharedPreferences::class.java.classLoader,
        arrayOf(SharedPreferences::class.java)) { _, method, args ->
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
    private val api = Proxy.newProxyInstance(MiFiApi::class.java.classLoader,
        arrayOf(MiFiApi::class.java)) { _, method, args ->
        check(method.name == "restoreFactory") { "Unexpected API: ${method.name}" }
        restoreCalls++
        restoreError?.let { error ->
            @Suppress("UNCHECKED_CAST")
            val continuation = args!!.last() as Continuation<Any?>
            continuation.resumeWith(Result.failure(error))
            return@newProxyInstance COROUTINE_SUSPENDED
        }
        Unit
    } as MiFiApi
    private val repository = MiFiRepository(api, DigestAuthInterceptor(), OkHttpClient(), data)

    @Before fun setUp() { Dispatchers.setMain(dispatcher); repository.readClock = { dispatcher.scheduler.currentTime } }
    @After fun tearDown() { store.clear(); repository.sessionScope.cancel(); Dispatchers.resetMain() }

    private fun TestScope.readyViewModel(): DeviceViewModel {
        repository.saveSnapshot("settings", DeviceState(isLoading = false, routerReachable = true))
        val vm = DeviceViewModel(repository, data, messages)
        store.put("settings", vm)
        runCurrent()
        return vm
    }

    @Test fun rejectedFactoryResetPublishesOneGlobalMessageAndNoPageMessage() = runTest(dispatcher) {
        val notifications = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            messages.messages.collect { notifications += it }
        }
        val vm = readyViewModel()
        val pageNotifications = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.state.collect { it.actionResult?.let(pageNotifications::add) }
        }
        restoreError = ConnectException()

        vm.restoreFactory()
        runCurrent()

        assertEquals(1, restoreCalls)
        assertEquals(1, notifications.size)
        assertTrue(notifications.single().isNotBlank())
        assertTrue(pageNotifications.isEmpty())
        assertNull(vm.state.value.actionResult)
        assertFalse(vm.state.value.isLoggedOut)
        assertFalse(repository.mutationBusy)
        assertEquals(OperationPhase.Failed, repository.operations.state.value.phase)
    }

    @Test fun acceptedFactoryResetOnlyPromptsReconnectAndLogin() = runTest(dispatcher) {
        assertFactoryResetEndsSessionWithReconnectMessage()
    }

    @Test fun disconnectedFactoryResetDoesNotClaimCompletionOrPublishFailure() = runTest(dispatcher) {
        restoreError = SocketTimeoutException()
        assertFactoryResetEndsSessionWithReconnectMessage()
    }

    private fun TestScope.assertFactoryResetEndsSessionWithReconnectMessage() {
        val notifications = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            messages.messages.collect { notifications += it }
        }
        val vm = readyViewModel()

        vm.restoreFactory()
        runCurrent()

        assertEquals(1, restoreCalls)
        assertEquals(listOf("请重连 WiFi 后登录"), notifications)
        assertNull(vm.state.value.actionResult)
        assertTrue(vm.state.value.isLoggedOut)
        assertFalse(repository.mutationBusy)
        assertEquals(OperationPhase.Idle, repository.operations.state.value.phase)
    }
}
