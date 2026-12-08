@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.flymero.mifimanager

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.lifecycle.ViewModelStore
import com.flymero.mifimanager.data.api.DigestAuthInterceptor
import com.flymero.mifimanager.data.api.MiFiApi
import com.flymero.mifimanager.data.local.DataStoreHelper
import com.flymero.mifimanager.data.model.SmsAuthResult
import com.flymero.mifimanager.data.model.SmsAuthTerminal
import com.flymero.mifimanager.data.model.SmsAuthTerminalList
import com.flymero.mifimanager.data.repository.MiFiRepository
import com.flymero.mifimanager.ui.auth.InternetAuthViewModel
import com.google.gson.JsonParser
import java.lang.reflect.Proxy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.*
import okhttp3.OkHttpClient
import okhttp3.RequestBody
import okio.Buffer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.COROUTINE_SUSPENDED

class SmsAuthRegressionTest {
    private val dispatcher = StandardTestDispatcher()
    private val store = ViewModelStore()
    private val auth = DigestAuthInterceptor()
    private val requests = mutableListOf<PendingSms>()
    private var terminalReads = 0
    private val preferenceFiles = mutableMapOf<String, MemoryPreferences>()
    private val context = object : ContextWrapper(null) {
        override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences =
            preferenceFiles.getOrPut(requireNotNull(name)) { MemoryPreferences() }.proxy
    }
    private val api = Proxy.newProxyInstance(MiFiApi::class.java.classLoader,
        arrayOf(MiFiApi::class.java)) { _, method, args ->
        when (method.name) {
            "getSmsAuthTerminalList" -> {
                terminalReads++
                SmsAuthTerminalList(listOf(SmsAuthTerminal(terminalMac = FIRST_MAC), SmsAuthTerminal(terminalMac = SECOND_MAC)))
            }
            "smsAuthSendSms", "smsAuthVerify" -> {
                val body = Buffer().also { (args!![0] as RequestBody).writeTo(it) }.readUtf8()
                @Suppress("UNCHECKED_CAST")
                requests += PendingSms(method.name, body, args!!.last() as Continuation<Any?>)
                // Deliberately cancellation-resistant, so a late response tests the workflow guard too.
                COROUTINE_SUSPENDED
            }
            else -> error("Unexpected API: ${method.name}")
        }
    } as MiFiApi
    private val repository = MiFiRepository(api, auth, OkHttpClient.Builder().addInterceptor {
        error("SMS regression tests must never access the network")
    }.build(), DataStoreHelper(context, TestCredentialCipher()))

    @Before fun setUp() { Dispatchers.setMain(dispatcher); repository.readClock = { dispatcher.scheduler.currentTime } }

    @After fun tearDown() {
        store.clear()
        requests.filterNot { it.completed }.forEach { it.complete(Result.failure(CancellationException("Test finished"))) }
        dispatcher.scheduler.runCurrent()
        repository.sessionScope.cancel()
        Dispatchers.resetMain()
    }

    private fun TestScope.readyViewModel(): InternetAuthViewModel {
        val vm = InternetAuthViewModel(repository)
        store.put("sms-auth", vm)
        vm.setActive(true)
        runCurrent()
        assertTrue(vm.state.value.ready)
        return vm
    }

    private fun TestScope.sentCode(vm: InternetAuthViewModel, mac: String = FIRST_MAC, phone: String = FIRST_PHONE) {
        vm.sendSms(phone, mac)
        runCurrent()
        requests.last().complete(Result.success(SmsAuthResult(code = 0)))
        runCurrent()
        assertTrue(vm.state.value.smsSent)
    }

    @Test fun repeatedSendIsBlockedBeforeCoroutineStartsAndWhileWaiting() = runTest(dispatcher) {
        val vm = readyViewModel()
        vm.sendSms(FIRST_PHONE, FIRST_MAC)
        assertTrue(vm.state.value.isSendingSms)
        vm.sendSms(FIRST_PHONE, FIRST_MAC)
        runCurrent()
        vm.sendSms(SECOND_PHONE, FIRST_MAC)
        runCurrent()
        assertEquals(1, requests.size)
        assertEquals(FIRST_PHONE, requests.single().field("phoneNum"))
        requests.single().complete(Result.success(SmsAuthResult(code = 0)))
        runCurrent()
        assertFalse(vm.state.value.isSendingSms)
        assertTrue(vm.state.value.smsSent)
        vm.sendSms(FIRST_PHONE, FIRST_MAC)
        runCurrent()
        assertEquals(1, requests.size)
    }

    @Test fun repeatedVerificationUsesTheCapturedPhoneAndSendsOnce() = runTest(dispatcher) {
        val vm = readyViewModel()
        sentCode(vm)
        vm.verifyCode(FIRST_MAC, "123456")
        assertTrue(vm.state.value.isVerifyingCode)
        vm.verifyCode(FIRST_MAC, "654321")
        runCurrent()
        assertEquals(1, requests.count { it.method == "smsAuthVerify" })
        val verification = requests.last()
        assertEquals(FIRST_PHONE, verification.field("phoneNum"))
        assertEquals("123456", verification.field("verifyCode"))
        verification.complete(Result.success(SmsAuthResult(code = 0)))
        runCurrent()
        assertFalse(vm.state.value.isVerifyingCode)
        assertFalse(vm.state.value.smsSent)
        assertNull(vm.state.value.verifyingMac)
        assertEquals("", vm.state.value.verifyingPhone)
        advanceUntilIdle()
        assertEquals(3, terminalReads) // Immediate read plus one 2-second follow-up while state has not caught up.
    }

    @Test fun cancelledSendCannotReopenVerificationOrPublishItsFailure() = runTest(dispatcher) {
        val vm = readyViewModel()
        for (reply in listOf(SmsAuthResult(code = 0), SmsAuthResult(code = 1, message = "Old failure"))) {
            vm.sendSms(FIRST_PHONE, FIRST_MAC)
            runCurrent()
            val old = requests.last()
            vm.cancelVerify()
            old.complete(Result.success(reply))
            runCurrent()
            assertFalse(vm.state.value.smsSent)
            assertFalse(vm.state.value.isSendingSms)
            assertNull(vm.state.value.verifyingMac)
            assertNull(vm.state.value.actionResult)
        }
    }

    @Test fun cancelledVerificationCannotPublishSuccessOrRefresh() = runTest(dispatcher) {
        val vm = readyViewModel()
        sentCode(vm)
        vm.verifyCode(FIRST_MAC, "123456")
        runCurrent()
        val old = requests.last()
        vm.cancelVerify()
        old.complete(Result.success(SmsAuthResult(code = 0, message = "Old success")))
        advanceUntilIdle()
        assertFalse(vm.state.value.smsSent)
        assertFalse(vm.state.value.isVerifyingCode)
        assertNull(vm.state.value.verifyingMac)
        assertNull(vm.state.value.actionResult)
        assertEquals(1, terminalReads)
    }

    @Test fun lateSendFromPreviousTargetCannotReplaceNewTargetOrReleaseItsBusyState() = runTest(dispatcher) {
        val vm = readyViewModel()
        vm.sendSms(FIRST_PHONE, FIRST_MAC)
        runCurrent()
        val old = requests.last()
        vm.sendSms(SECOND_PHONE, SECOND_MAC)
        runCurrent()
        val current = requests.last()
        old.complete(Result.success(SmsAuthResult(code = 0)))
        runCurrent()
        assertEquals(SECOND_MAC, vm.state.value.verifyingMac)
        assertEquals(SECOND_PHONE, vm.state.value.verifyingPhone)
        assertTrue(vm.state.value.isSendingSms)
        assertFalse(vm.state.value.smsSent)
        assertNull(vm.state.value.actionResult)
        current.complete(Result.success(SmsAuthResult(code = 0)))
        runCurrent()
        assertTrue(vm.state.value.smsSent)
        assertEquals(SECOND_MAC, vm.state.value.verifyingMac)
    }

    @Test fun lateVerificationCannotCloseAReplacementFlow() = runTest(dispatcher) {
        val vm = readyViewModel()
        sentCode(vm)
        vm.verifyCode(FIRST_MAC, "123456")
        runCurrent()
        val old = requests.last()
        sentCode(vm, SECOND_MAC, SECOND_PHONE)
        vm.clearResult()
        old.complete(Result.success(SmsAuthResult(code = 0, message = "Old success")))
        advanceUntilIdle()
        assertTrue(vm.state.value.smsSent)
        assertEquals(SECOND_MAC, vm.state.value.verifyingMac)
        assertEquals(SECOND_PHONE, vm.state.value.verifyingPhone)
        assertNull(vm.state.value.actionResult)
        assertEquals(1, terminalReads)
    }

    @Test fun failuresReleaseBusyStateAndAllowExplicitRetry() = runTest(dispatcher) {
        val vm = readyViewModel()
        vm.sendSms(FIRST_PHONE, FIRST_MAC)
        runCurrent()
        requests.last().complete(Result.success(SmsAuthResult(code = 1, message = "Send rejected")))
        runCurrent()
        assertFalse(vm.state.value.isSendingSms)
        assertEquals("发送失败", vm.state.value.actionResult)
        sentCode(vm)
        vm.verifyCode(FIRST_MAC, "123456")
        runCurrent()
        requests.last().complete(Result.success(SmsAuthResult(code = 1, message = "Code rejected")))
        runCurrent()
        assertFalse(vm.state.value.isVerifyingCode)
        assertTrue(vm.state.value.smsSent)
        assertEquals("验证失败", vm.state.value.actionResult)
        vm.verifyCode(FIRST_MAC, "654321")
        runCurrent()
        assertEquals(2, requests.count { it.method == "smsAuthVerify" })
        requests.last().complete(Result.success(SmsAuthResult(code = 0)))
        advanceUntilIdle()
    }

    @Test fun expiredSessionClearsFlowAndIgnoresItsLateResponse() = runTest(dispatcher) {
        val vm = readyViewModel()
        vm.sendSms(FIRST_PHONE, FIRST_MAC)
        runCurrent()
        auth.invalidateSession()
        runCurrent()
        assertFalse(vm.state.value.ready)
        assertFalse(vm.state.value.isSendingSms)
        assertNull(vm.state.value.verifyingMac)
        requests.single().complete(Result.success(SmsAuthResult(code = 0)))
        runCurrent()
        vm.sendSms(SECOND_PHONE, SECOND_MAC)
        runCurrent()
        assertEquals(1, requests.size)
        assertFalse(vm.state.value.smsSent)
        assertNull(vm.state.value.actionResult)
    }

    @Test fun changedSessionCannotApplyVerificationFromOldSession() = runTest(dispatcher) {
        val vm = readyViewModel()
        sentCode(vm)
        vm.verifyCode(FIRST_MAC, "123456")
        runCurrent()
        val old = requests.last()
        repository.endSession()
        old.complete(Result.success(SmsAuthResult(code = 0)))
        advanceUntilIdle()
        assertFalse(vm.state.value.ready)
        assertFalse(vm.state.value.smsSent)
        assertFalse(vm.state.value.isVerifyingCode)
        assertNull(vm.state.value.verifyingMac)
        assertNull(vm.state.value.actionResult)
        assertEquals(1, terminalReads)
    }

    @Test fun localDataInvalidationCancelsTheActiveFlow() = runTest(dispatcher) {
        val vm = readyViewModel()
        vm.sendSms(FIRST_PHONE, FIRST_MAC)
        runCurrent()
        repository.invalidateLocalData()
        runCurrent()
        requests.single().complete(Result.success(SmsAuthResult(code = 0)))
        runCurrent()
        assertFalse(vm.state.value.ready)
        assertFalse(vm.state.value.smsSent)
        assertFalse(vm.state.value.isSendingSms)
        assertNull(vm.state.value.verifyingMac)
    }

    private class PendingSms(val method: String, val body: String, val continuation: Continuation<Any?>) {
        var completed = false
        fun complete(result: Result<Any?>) { check(!completed); completed = true; continuation.resumeWith(result) }
        fun field(name: String): String = JsonParser.parseString(body).asJsonObject.get(name).asString
    }

    private class MemoryPreferences {
        private val values = mutableMapOf<String, Any?>()
        val proxy = Proxy.newProxyInstance(SharedPreferences::class.java.classLoader,
            arrayOf(SharedPreferences::class.java)) { _, method, args ->
            when (method.name) {
                "edit" -> editor()
                "getString", "getBoolean" -> values[args!![0]] ?: args[1]
                "contains" -> values.containsKey(args!![0])
                "getAll" -> values.toMap()
                else -> null
            }
        } as SharedPreferences

        private fun editor(): SharedPreferences.Editor {
            val changes = mutableMapOf<String, Any?>()
            var clearRequested = false
            fun applyChanges() {
                if (clearRequested) values.clear()
                changes.forEach { (key, value) -> if (value == null) values.remove(key) else values[key] = value }
            }
            lateinit var editor: SharedPreferences.Editor
            editor = Proxy.newProxyInstance(SharedPreferences.Editor::class.java.classLoader,
                arrayOf(SharedPreferences.Editor::class.java)) { _, method, args ->
                when (method.name) {
                    "putString", "putBoolean" -> { changes[args!![0] as String] = args[1]; editor }
                    "remove" -> { changes[args!![0] as String] = null; editor }
                    "clear" -> { clearRequested = true; editor }
                    "apply" -> { applyChanges(); null }
                    "commit" -> { applyChanges(); true }
                    else -> editor
                }
            } as SharedPreferences.Editor
            return editor
        }
    }

    private companion object {
        const val FIRST_MAC = "02:00:00:00:00:01"
        const val SECOND_MAC = "02:00:00:00:00:02"
        const val FIRST_PHONE = "13000000001"
        const val SECOND_PHONE = "13000000002"
    }
}
