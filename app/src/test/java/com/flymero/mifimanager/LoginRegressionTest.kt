@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.flymero.mifimanager

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.lifecycle.ViewModelStore
import com.flymero.mifimanager.data.api.DigestAuthInterceptor
import com.flymero.mifimanager.data.api.MiFiApi
import com.flymero.mifimanager.data.local.DataStoreHelper
import com.flymero.mifimanager.data.repository.LoginResult
import com.flymero.mifimanager.data.repository.MiFiRepository
import com.flymero.mifimanager.ui.GlobalMessageBus
import com.flymero.mifimanager.ui.login.LoginViewModel
import java.lang.reflect.Proxy
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.COROUTINE_SUSPENDED

/** No request reaches a socket: the final interceptor supplies every HTTP response. */
class LoginRegressionTest {
    private val dispatcher = StandardTestDispatcher()
    private val viewModels = ViewModelStore()
    private val preferenceFiles = mutableMapOf<String, MemoryPreferences>()
    private val context = object : ContextWrapper(null) {
        override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences =
            preferenceFiles.getOrPut(requireNotNull(name)) { MemoryPreferences() }.proxy
    }
    private val cipher = TestCredentialCipher()
    private val data = DataStoreHelper(context, cipher)
    private val auth = DigestAuthInterceptor()
    private val messages = GlobalMessageBus()
    private val requests = CopyOnWriteArrayList<Request>()
    private val gates = mutableListOf<CountDownLatch>()
    private var suspendLogout = false
    private var logoutReply: Continuation<Any?>? = null
    private val api = Proxy.newProxyInstance(MiFiApi::class.java.classLoader, arrayOf(MiFiApi::class.java)) { _, method, args ->
        check(method.name == "logout") { "Unexpected API: ${method.name}" }
        if (suspendLogout) {
            @Suppress("UNCHECKED_CAST")
            logoutReply = args!!.last() as Continuation<Any?>
            COROUTINE_SUSPENDED
        } else Unit
    } as MiFiApi
    @Volatile private var transport: (Request) -> Response = ::successfulLogin
    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        requests += chain.request()
        transport(chain.request())
    }.build()
    private val repository = MiFiRepository(api, auth, client, data)

    @Before fun setUp() { Dispatchers.setMain(dispatcher); repository.readClock = { dispatcher.scheduler.currentTime } }

    @After fun tearDown() {
        viewModels.clear()
        gates.forEach { it.countDown() }
        logoutReply?.also { logoutReply = null }?.resumeWith(Result.failure(CancellationException("Test finished")))
        dispatcher.scheduler.runCurrent()
        repository.sessionScope.cancel()
        client.dispatcher.cancelAll()
        client.dispatcher.executorService.shutdownNow()
        Dispatchers.resetMain()
    }

    private fun newViewModel(): LoginViewModel = LoginViewModel(repository, data, messages).also {
        viewModels.put("login", it)
    }

    private fun response(request: Request, body: String = "", code: Int = 200, challenge: Boolean = false): Response =
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("Synthetic response")
            .body(body.toResponseBody()).apply {
                if (challenge) header("WWW-Authenticate", "Digest realm=\"test-realm\", nonce=\"test-nonce\", qop=\"auth\"")
            }.build()

    private fun successfulLogin(request: Request): Response =
        if (request.url.queryParameter("Action") == null) response(request, code = 401, challenge = true)
        else response(request, "HTTP/1.1 200 OK\r\nContent-Type: text/html\r\n")

    private fun blockChallenge(): Pair<CountDownLatch, CountDownLatch> {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1).also { gates += it }
        transport = { request ->
            if (request.url.queryParameter("Action") == null) {
                started.countDown()
                check(release.await(10, TimeUnit.SECONDS)) { "Synthetic challenge was not released" }
            }
            successfulLogin(request)
        }
        return started to release
    }

    private suspend fun TestScope.pumpUntil(condition: () -> Boolean) {
        repeat(500) {
            runCurrent()
            if (condition()) return
            withContext(Dispatchers.IO) { Thread.sleep(10) }
        }
        error("Timed out waiting for the isolated HTTP fixture")
    }

    private suspend fun TestScope.loginResult(): LoginResult {
        val login = async { repository.login(USERNAME, PASSWORD) }
        pumpUntil { login.isCompleted }
        return login.await()
    }

    @Test fun connectionFailureIsClassifiedAsUnreachable() = runTest(dispatcher) {
        transport = { throw ConnectException("Synthetic offline router") }
        assertEquals(LoginResult.Unreachable, loginResult())
        assertFalse(auth.authenticated.value)
    }

    @Test fun socketTimeoutIsClassifiedSeparatelyFromWrongPassword() = runTest(dispatcher) {
        transport = { throw SocketTimeoutException("Synthetic timeout") }
        assertEquals(LoginResult.Timeout, loginResult())
        assertFalse(auth.authenticated.value)
    }

    @Test fun rejectedCredentialsNeverCreateAnAuthenticatedSession() = runTest(dispatcher) {
        transport = { request ->
            if (request.url.queryParameter("Action") == null) successfulLogin(request)
            else response(request, "HTTP/1.1 401 Unauthorized", code = 200)
        }
        assertEquals(LoginResult.InvalidCredentials, loginResult())
        assertEquals(2, requests.size)
        assertFalse(auth.authenticated.value)
        assertEquals("", auth.currentUsername())
    }

    @Test fun unexpectedChallengeOrLoginBodyIsNotAcceptedAsSuccess() = runTest(dispatcher) {
        transport = { response(it, "<html>Unrelated device</html>") }
        assertEquals(LoginResult.InvalidResponse, loginResult())
        assertEquals(1, requests.size)
        transport = { request ->
            if (request.url.queryParameter("Action") == null) successfulLogin(request)
            else response(request, "{}")
        }
        assertEquals(LoginResult.InvalidResponse, loginResult())
        assertFalse(auth.authenticated.value)
    }

    @Test fun viewModelDisplaysDistinctFailureMessagesAndKeepsTheDraft() = runTest(dispatcher) {
        val cases = listOf<Pair<(Request) -> Response, String>>(
            ({ _: Request -> throw ConnectException("offline") }) to "无法连接，请检查 WiFi",
            ({ _: Request -> throw SocketTimeoutException("timeout") }) to "连接超时，请重试",
            ({ request: Request -> if (request.url.queryParameter("Action") == null) successfulLogin(request)
                else response(request, "UNAUTHORIZED", code = 403) }) to "账号或密码错误",
            ({ request: Request -> response(request, "Unexpected page") }) to "登录异常，请重试"
        )
        cases.forEach { (reply, expectedMessage) ->
            transport = reply
            val vm = newViewModel()
            vm.login(USERNAME, PASSWORD, "synthetic-card", remember = true)
            pumpUntil { !vm.state.value.isLoading }
            assertFalse(vm.state.value.isSuccess)
            assertEquals(expectedMessage, vm.state.value.error)
            assertEquals(USERNAME, vm.state.value.username)
            assertEquals(PASSWORD, vm.state.value.password)
            assertEquals("synthetic-card", vm.state.value.rechargeNo)
            assertTrue(vm.state.value.rememberMe)
        }
    }

    @Test fun repeatedViewModelSubmissionStartsOnlyOneAuthentication() = runTest(dispatcher) {
        val (started, release) = blockChallenge()
        val vm = newViewModel()
        vm.login(USERNAME, PASSWORD)
        assertTrue(vm.state.value.isLoading)
        vm.login("other-user", "other-password")
        vm.submitLogin()
        pumpUntil { started.count == 0L }
        vm.submitLogin()
        vm.updateUsername("edited-during-request")
        assertEquals(1, requests.size)
        release.countDown()
        pumpUntil { !vm.state.value.isLoading }
        assertTrue(vm.state.value.isSuccess)
        assertEquals(USERNAME, auth.currentUsername())
        assertEquals(2, requests.size)
        vm.submitLogin()
        runCurrent()
        assertEquals(2, requests.size)
    }

    @Test fun repositoryRejectsConcurrentLoginWithoutTouchingTheFirstAttempt() = runTest(dispatcher) {
        val (started, release) = blockChallenge()
        val first = async { repository.login(USERNAME, PASSWORD) }
        pumpUntil { started.count == 0L }
        assertEquals(LoginResult.Busy, repository.login("second-user", "second-password"))
        assertEquals(1, requests.size)
        release.countDown()
        pumpUntil { first.isCompleted }
        assertEquals(LoginResult.Success, first.await())
        assertTrue(auth.authenticated.value)
        assertEquals(USERNAME, auth.currentUsername())
    }

    @Test fun cancellationDuringChallengePreventsTheSecondRequestAndReleasesAuthentication() = runTest(dispatcher) {
        val (started, release) = blockChallenge()
        val login = async { repository.login(USERNAME, PASSWORD) }
        pumpUntil { started.count == 0L }
        login.cancel()
        pumpUntil { login.isCompleted }
        release.countDown()
        pumpUntil { client.dispatcher.runningCallsCount() == 0 }
        assertTrue(login.isCancelled)
        assertEquals(1, requests.size)
        assertFalse(auth.authenticated.value)
        assertEquals("", auth.currentUsername())
        transport = ::successfulLogin
        assertEquals(LoginResult.Success, loginResult())
        assertTrue(auth.authenticated.value)
    }

    @Test fun destroyingLoginViewModelCancelsItsPendingAuthentication() = runTest(dispatcher) {
        val (started, release) = blockChallenge()
        val vm = newViewModel()
        vm.login(USERNAME, PASSWORD)
        pumpUntil { started.count == 0L }
        viewModels.clear()
        runCurrent()
        release.countDown()
        pumpUntil { client.dispatcher.runningCallsCount() == 0 && !vm.state.value.isLoading }
        assertEquals(1, requests.size)
        assertFalse(vm.state.value.isSuccess)
        assertNull(vm.state.value.error)
        assertFalse(auth.authenticated.value)
    }

    @Test fun pendingLogoutBlocksNewLoginUntilCleanupCompletes() = runTest(dispatcher) {
        auth.updateCredentials("old-user", "old-password")
        suspendLogout = true
        val logout = async { repository.logout() }
        pumpUntil { logoutReply != null }
        assertEquals(LoginResult.Busy, repository.login(USERNAME, PASSWORD))
        assertTrue(requests.isEmpty())
        logoutReply!!.also { logoutReply = null }.resumeWith(Result.success(Unit))
        pumpUntil { logout.isCompleted }
        assertTrue(logout.await().isSuccess)
        assertFalse(auth.authenticated.value)
        assertEquals(LoginResult.Success, loginResult())
        assertEquals(USERNAME, auth.currentUsername())
        assertTrue(auth.authenticated.value)
    }

    @Test fun rememberedCredentialsRequireRealAuthenticationOnColdStart() = runTest(dispatcher) {
        assertTrue(data.saveCredentials(USERNAME, PASSWORD, "synthetic-card"))
        val (started, release) = blockChallenge()
        val vm = newViewModel()
        assertFalse(auth.authenticated.value)
        assertFalse(vm.state.value.isSuccess)
        assertTrue(requests.isEmpty())
        vm.autoLogin()
        vm.autoLogin()
        pumpUntil { started.count == 0L }
        assertTrue(vm.state.value.isLoading)
        assertFalse(auth.authenticated.value)
        release.countDown()
        pumpUntil { !vm.state.value.isLoading }
        assertTrue(vm.state.value.isSuccess)
        assertTrue(auth.authenticated.value)
        assertEquals(2, requests.size)
        assertEquals(USERNAME, requests.last().url.queryParameter("username"))
    }

    @Test fun explicitLogoutSurvivesStoreRecreationAndKeepsTheRememberedDraft() = runTest(dispatcher) {
        assertTrue(data.saveCredentials(USERNAME, PASSWORD, "synthetic-card"))
        auth.updateCredentials(USERNAME, PASSWORD)
        assertTrue(repository.logout().isSuccess)
        val recreatedData = DataStoreHelper(context, cipher)
        assertTrue(recreatedData.hasSavedCredentials())
        assertFalse(recreatedData.canAutoLogin())
        val vm = LoginViewModel(repository, recreatedData, messages).also { viewModels.put("login", it) }
        vm.autoLogin()
        advanceUntilIdle()
        assertTrue(requests.isEmpty())
        assertFalse(vm.state.value.isSuccess)
        assertEquals(USERNAME, vm.state.value.username)
        assertEquals(PASSWORD, vm.state.value.password)
    }

    @Test fun successfulManualLoginReenablesAutomaticLoginAfterLogout() = runTest(dispatcher) {
        assertTrue(data.saveCredentials(USERNAME, PASSWORD, "synthetic-card"))
        data.suppressAutoLogin()
        val vm = newViewModel()
        vm.autoLogin()
        runCurrent()
        assertTrue(requests.isEmpty())
        vm.submitLogin()
        pumpUntil { !vm.state.value.isLoading }
        assertTrue(vm.state.value.isSuccess)
        assertTrue(data.canAutoLogin())
        assertTrue(DataStoreHelper(context, cipher).canAutoLogin())
    }

    @Test fun viewModelDraftSurvivesConsumerRecreationAndAutoLoginDoesNotReloadSavedFields() = runTest(dispatcher) {
        assertTrue(data.saveCredentials(USERNAME, PASSWORD, "saved-card"))
        data.suppressAutoLogin()
        val vm = newViewModel()
        vm.updateUsername("edited-user")
        vm.updatePassword("edited-password")
        vm.updateRechargeNo("edited-card")
        vm.updateRememberMe(false)
        // A recreated composable retrieves this same retained ViewModel, rather than a Bundle password.
        val restored = viewModels.get("login") as LoginViewModel
        assertSame(vm, restored)
        restored.autoLogin()
        restored.autoLogin()
        runCurrent()
        assertEquals("edited-user", restored.state.value.username)
        assertEquals("edited-password", restored.state.value.password)
        assertEquals("edited-card", restored.state.value.rechargeNo)
        assertFalse(restored.state.value.rememberMe)
        assertTrue(requests.isEmpty())
    }

    @Test fun unavailableCredentialEncryptionDoesNotTurnSuccessfulAuthenticationIntoFailure() = runTest(dispatcher) {
        cipher.rejectEncryption = true
        val notifications = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            messages.messages.collect { notifications += it }
        }
        val vm = newViewModel()
        vm.login(USERNAME, PASSWORD, "synthetic-card", remember = true)
        pumpUntil { !vm.state.value.isLoading }
        assertTrue(vm.state.value.isSuccess)
        assertNull(vm.state.value.error)
        assertTrue(auth.authenticated.value)
        assertFalse(data.hasSavedCredentials())
        assertFalse(data.canAutoLogin())
        assertEquals("synthetic-card", data.getSavedRechargeNo())
        assertEquals(listOf("密码未保存，下次请手动登录"), notifications)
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
            fun applyChanges() { changes.forEach { (key, value) -> if (value == null) values.remove(key) else values[key] = value } }
            lateinit var editor: SharedPreferences.Editor
            editor = Proxy.newProxyInstance(SharedPreferences.Editor::class.java.classLoader,
                arrayOf(SharedPreferences.Editor::class.java)) { _, method, args ->
                when (method.name) {
                    "putString", "putBoolean" -> { changes[args!![0] as String] = args[1]; editor }
                    "remove" -> { changes[args!![0] as String] = null; editor }
                    "apply" -> { applyChanges(); null }
                    "commit" -> { applyChanges(); true }
                    else -> editor
                }
            } as SharedPreferences.Editor
            return editor
        }
    }

    private companion object {
        const val USERNAME = "synthetic-user"
        const val PASSWORD = "synthetic-password"
    }
}
