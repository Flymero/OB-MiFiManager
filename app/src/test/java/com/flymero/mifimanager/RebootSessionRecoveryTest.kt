@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.flymero.mifimanager

import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.lifecycle.ViewModelStore
import com.flymero.mifimanager.data.api.*
import com.flymero.mifimanager.data.local.DataStoreHelper
import com.flymero.mifimanager.data.repository.MiFiRepository
import com.flymero.mifimanager.data.repository.OperationPhase
import com.flymero.mifimanager.ui.GlobalMessageBus
import com.flymero.mifimanager.ui.device.DeviceState
import com.flymero.mifimanager.ui.device.DeviceViewModel
import java.lang.reflect.Proxy
import java.net.ConnectException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory

/** Full Retrofit/Digest/response-interceptor path; synthetic transport never opens a socket. */
class RebootSessionRecoveryTest {
    private val dispatcher = StandardTestDispatcher()
    private val store = ViewModelStore()
    private val prefs = mutableMapOf<String, Any>()
    private val editor = Proxy.newProxyInstance(SharedPreferences.Editor::class.java.classLoader,
        arrayOf(SharedPreferences.Editor::class.java)) { proxy, method, args ->
        when (method.name) {
            "putString", "putBoolean" -> { prefs[args!![0] as String] = args[1]; proxy }
            "remove" -> { prefs.remove(args!![0]); proxy }
            "apply" -> null
            "commit" -> true
            else -> proxy
        }
    } as SharedPreferences.Editor
    private val preferences = Proxy.newProxyInstance(SharedPreferences::class.java.classLoader,
        arrayOf(SharedPreferences::class.java)) { _, method, args ->
        when (method.name) {
            "edit" -> editor
            "getString", "getBoolean" -> prefs[args!![0]] ?: args[1]
            "contains" -> prefs.containsKey(args!![0])
            "getAll" -> prefs.toMap()
            else -> null
        }
    } as SharedPreferences
    private val context = object : ContextWrapper(null) {
        override fun getSharedPreferences(name: String?, mode: Int) = preferences
    }
    private val data = DataStoreHelper(context, TestCredentialCipher())
    private val auth = DigestAuthInterceptor().apply {
        updateCredentials("synthetic user", "synthetic password")
        updateNonce("test-realm", "before-reboot")
    }
    private val requests = CopyOnWriteArrayList<Request>()
    @Volatile private var rebooted = false
    @Volatile private var routerLoggedIn = true
    @Volatile private var rejectLogin = false
    @Volatile private var offlineReads = 0
    @Volatile private var restartFailure: Exception? = null
    private var loginGate: CountDownLatch? = null
    private val loginStarted = CountDownLatch(1)
    private val client = OkHttpClient.Builder()
        .addInterceptor(RouterResponseInterceptor(auth))
        .addInterceptor(auth)
        .addInterceptor { chain ->
            val request = chain.request()
            requests += request
            transport(request)
        }.build()
    private val api = Retrofit.Builder().baseUrl("http://192.168.1.1/")
        .client(client).addConverterFactory(GsonConverterFactory.create()).build().create(MiFiApi::class.java)
    private val repository = MiFiRepository(api, auth, client, data)

    @Before fun setUp() { Dispatchers.setMain(dispatcher); repository.readClock = { dispatcher.scheduler.currentTime } }
    @After fun tearDown() {
        loginGate?.countDown()
        store.clear()
        repository.sessionScope.cancel()
        client.dispatcher.cancelAll()
        client.dispatcher.executorService.shutdownNow()
        Dispatchers.resetMain()
    }

    private fun response(request: Request, body: String, code: Int = 200, challenge: Boolean = false): Response =
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("synthetic")
            .body(body.toResponseBody()).apply {
                if (challenge) header("WWW-Authenticate", "Digest realm=\"test-realm\", nonce=\"after-reboot\", qop=\"auth\"")
            }.build()

    private fun transport(request: Request): Response {
        if (request.url.encodedPath == "/login.cgi") {
            if (request.url.queryParameter("Action") == null) {
                loginStarted.countDown()
                loginGate?.let { check(it.await(5, TimeUnit.SECONDS)) }
                return response(request, "", 401, challenge = true)
            }
            if (rejectLogin) return response(request, "UNAUTHORIZED", 401)
            routerLoggedIn = true
            return response(request, "HTTP/1.1 200 OK\r\nContent-Type: text/html\r\n")
        }
        val file = request.url.queryParameter("file")
        if (file == "json_device_restart") {
            restartFailure?.let { throw it }
            rebooted = true
            routerLoggedIn = false
            return response(request, "")
        }
        if (rebooted && offlineReads > 0) { offlineReads--; throw ConnectException("synthetic WiFi disconnected") }
        if (!routerLoggedIn) return response(request, "KICKOFF")
        val body = when (file) {
            "json_status_info" -> """{"sys_mode":"17","run_seconds":"${if (rebooted) 5 else 900}","login_status":"1"}"""
            "json_homepage_info" -> """{"wlan_enable":"1","connect_disconnect":"1","sim_status":"1"}"""
            "json_wan_info" -> """{"NW_mode_default":"0","NW_mode":"0"}"""
            "json_dhcp_info" -> """{"status":"1","ip":"10.0.0.1","mask":"255.255.255.0","start":"10.0.0.10","end":"10.0.0.200","dns_enable":"0","Fixed_IP_list":[]}"""
            "json_wan_apn_profile_info" -> """{"auto_apn":"1","profile_list":[]}"""
            "json_mss_support_info" -> """{"switch_mode":"1","current_sim_id":"1","sole_sim_id":"1","sim_list":[]}"""
            "json_firmware_info" -> """{"version_num":"synthetic"}"""
            "json_wlan_mac_filters_info" -> """{"enable":"0","mode":"2","allow_list":[],"deny_list":[],"currnet_device_mac":"02:00:00:00:00:01"}"""
            else -> error("Unexpected synthetic read $file")
        }
        return response(request, body)
    }

    private suspend fun TestScope.pumpUntil(condition: () -> Boolean) {
        repeat(500) {
            runCurrent()
            if (condition()) return
            Thread.sleep(10) // Keep virtual request deadlines frozen while the synthetic OkHttp thread runs.
        }
        error("Synthetic request did not complete")
    }

    private suspend fun <T> TestScope.complete(block: suspend () -> T): T {
        val pending = async { block() }
        pumpUntil { pending.isCompleted }
        return pending.await()
    }

    private fun count(file: String) = requests.count { it.url.queryParameter("file") == file }

    @Test fun rebootReadReauthenticatesWithoutLoggingOutOrChangingGeneration() = runTest(dispatcher) {
        val before = repository.generation
        repository.saveSnapshot("unrelated", "preserved")
        val loggedIn = mutableListOf<Boolean>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { auth.authenticated.collect { loggedIn += it } }
        assertTrue(complete { repository.restartDevice() }.getOrThrow())
        assertEquals("5", complete { repository.getStatusInfo() }.getOrThrow().runSeconds)
        assertEquals(before, repository.generation)
        assertEquals("preserved", repository.snapshot<String>("unrelated"))
        assertEquals(listOf(true), loggedIn)
        assertFalse(auth.sessionExpired.value)
        assertEquals(1, count("json_device_restart"))
        assertEquals(1, requests.count { it.url.queryParameter("Action") == "Digest" })
        assertNotEquals(true, prefs["auto_login_suppressed"])
        repository.finishRebootRecovery()
    }

    @Test fun settingsRebootSurvivesWifiLossAndConfirmsWithoutLoginNavigation() = runTest(dispatcher) {
        repository.saveSnapshot("settings", DeviceState(isLoading = false, routerReachable = true))
        val vm = DeviceViewModel(repository, data, GlobalMessageBus()).also { store.put("settings", it) }
        runCurrent()
        val generation = repository.generation
        offlineReads = 1
        vm.restartDevice()
        pumpUntil { count("json_device_restart") == 1 }
        repeat(400) {
            if (repository.operations.state.value.phase == OperationPhase.Pending) {
                advanceTimeBy(100)
                Thread.sleep(10)
                runCurrent()
            }
        }
        pumpUntil { repository.operations.state.value.phase == OperationPhase.Confirmed }
        assertTrue(auth.authenticated.value)
        assertFalse(auth.sessionExpired.value)
        assertFalse(vm.state.value.isLoggedOut)
        assertTrue(vm.state.value.routerReachable)
        assertFalse(vm.state.value.operationInProgress)
        assertEquals(generation, repository.generation)
        assertEquals(1, count("json_device_restart"))
        routerLoggedIn = false
        assertTrue(complete { repository.getStatusInfo() }.isFailure)
        assertTrue(auth.sessionExpired.value) // Guard is closed after confirmation.
    }

    @Test fun ordinaryExpiryDoesNotAutomaticallyReauthenticate() = runTest(dispatcher) {
        routerLoggedIn = false
        assertTrue(complete { repository.getStatusInfo() }.isFailure)
        assertTrue(auth.sessionExpired.value)
        assertEquals(0, requests.count { it.url.encodedPath == "/login.cgi" })
    }

    @Test fun incorrectCredentialsDuringRebootStillExpireSession() = runTest(dispatcher) {
        assertTrue(complete { repository.restartDevice() }.isSuccess)
        rejectLogin = true
        assertTrue(complete { repository.getStatusInfo() }.isFailure)
        assertTrue(auth.sessionExpired.value)
        assertFalse(auth.authenticated.value)
        assertEquals(1, count("json_device_restart"))
    }

    @Test fun unreachableRecoveryKeepsSessionForTheNextRead() = runTest(dispatcher) {
        assertTrue(complete { repository.restartDevice() }.isSuccess)
        offlineReads = 1
        assertTrue(complete { repository.getStatusInfo() }.isFailure)
        assertTrue(auth.authenticated.value)
        assertFalse(auth.sessionExpired.value)
        repository.retryReadsNow()
        assertTrue(complete { repository.getStatusInfo() }.isSuccess)
    }

    @Test fun newSessionCannotBeOverwrittenByLateRecovery() = runTest(dispatcher) {
        assertTrue(complete { repository.restartDevice() }.isSuccess)
        loginGate = CountDownLatch(1)
        val read = async { repository.getStatusInfo() }
        pumpUntil { loginStarted.count == 0L }
        auth.updateCredentials("new user", "new password")
        loginGate!!.countDown()
        pumpUntil { read.isCompleted }
        assertTrue(read.await().isFailure)
        assertEquals("new user", auth.currentUsername())
        assertTrue(auth.authenticated.value)
        assertFalse(auth.sessionExpired.value)
    }

    @Test fun rejectedRebootClosesRecoveryAndNeverReplaysTheWrite() = runTest(dispatcher) {
        restartFailure = ConnectException("synthetic refused write")
        assertTrue(complete { repository.restartDevice() }.isFailure)
        routerLoggedIn = false
        assertTrue(complete { repository.getStatusInfo() }.isFailure)
        assertTrue(auth.sessionExpired.value)
        assertEquals(1, count("json_device_restart"))
        assertEquals(0, requests.count { it.url.encodedPath == "/login.cgi" })
    }
    @Test fun concurrentAuthFailuresCannotQueueMultipleRebootLogins() = runTest(dispatcher) {
        assertTrue(complete { repository.restartDevice() }.isSuccess)
        loginGate = CountDownLatch(1)
        val status = async { repository.getStatusInfo() }
        pumpUntil { loginStarted.count == 0L }
        assertTrue(complete { repository.getDhcpInfo() }.isFailure)
        assertTrue(auth.authenticated.value)
        assertFalse(auth.sessionExpired.value)
        loginGate!!.countDown()
        pumpUntil { status.isCompleted }
        assertTrue(status.await().isSuccess)
        assertTrue(complete { repository.getDhcpInfo() }.isSuccess)
        assertEquals(1, requests.count { it.url.queryParameter("Action") == "Digest" })
    }

}
