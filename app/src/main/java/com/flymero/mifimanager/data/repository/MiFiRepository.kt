package com.flymero.mifimanager.data.repository

import com.flymero.mifimanager.data.api.DigestAuthInterceptor
import com.flymero.mifimanager.data.api.MiFiApi
import com.flymero.mifimanager.data.api.RouterAuthenticationException
import com.flymero.mifimanager.data.api.RouterProtocol
import com.flymero.mifimanager.data.api.routerCall
import com.flymero.mifimanager.data.local.DataStoreHelper
import com.flymero.mifimanager.data.model.*
import com.google.gson.Gson
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.RequestBody.Companion.toRequestBody
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MiFiRepository @Inject constructor(
    private val api: MiFiApi,
    private val digestAuthInterceptor: DigestAuthInterceptor,
    private val okHttpClient: OkHttpClient,
    private val dataStore: DataStoreHelper
) {
    private companion object {
        const val LOGIN_DIGEST_URI = "/cgi/protected.cgi"
        const val XML_ACTION_DIGEST_URI = "/cgi/xml_action.cgi"
    }

    private val gson = Gson()
    internal var readClock: () -> Long = android.os.SystemClock::elapsedRealtime
    private val readCoordinator by lazy {
        RouterReadCoordinator(sessionScope, foreground, { readClock() }, ::fetchRouterData, ::invalidateLocalData, ::reportReadFailure).also { coordinator ->
            sessionScope.launch {
                operations.state.collect { coordinator.pausePolling(mutationBusy || it.phase == OperationPhase.Pending) }
            }
        }
    }
    fun <T : Any> observeRead(key: String, interval: Long?, maxAge: Long = interval ?: 0) =
        readCoordinator.observe<T>(key, interval, maxAge)
    fun readAge(key: String) = readCoordinator.age(key)
    fun retryReadsNow() = readCoordinator.retryNow()
    fun invalidateReads(vararg keys: String) = readCoordinator.invalidate(*keys)

    private suspend fun fetchRouterData(key: String): Result<Any> {
        if (sessionExpired.value) return Result.failure(RouterAuthenticationException())
        val result = withTimeoutOrNull(8_000) {
            localRead(key) {
                when (key) {
                    "getHomepageInfo" -> api.getHomepageInfo()
                    "getStatusInfo" -> api.getStatusInfo()
                    "getEngineeringInfo" -> api.getEngineeringInfo()
                    "getWlanInfo" -> api.getWlanInfo()
                    "getWlanSecurityInfo" -> api.getWlanSecurityInfo()
                    "getWanInfo" -> api.getWanInfo()
                    "getWanPdpContextInfo" -> api.getWanPdpContextInfo()
                    "getApnProfileInfo" -> api.getApnProfileInfo()
                    "getDeviceManagementInfo" -> api.getDeviceManagementInfo()
                    "getDhcpInfo" -> api.getDhcpInfo()
                    "getLoginInfo" -> api.getLoginInfo()
                    "getFirmwareInfo" -> api.getFirmwareInfo()
                    "getCustomFwInfo" -> api.getCustomFwInfo()
                    "getWlanMacFiltersInfo" -> api.getWlanMacFiltersInfo()
                    "getWlanWpsInfo" -> api.getWlanWpsInfo()
                    "getAccountManagementInfo" -> api.getAccountManagementInfo()
                    "getStatisticsInfo" -> api.getStatisticsInfo()
                    "getSimInfo" -> api.getSimInfo()
                    "getSmsAuthTerminalList" -> api.getSmsAuthTerminalList()
                    else -> error("Unknown router data block: $key")
                }
            }
        } ?: Result.failure(java.net.SocketTimeoutException("设备读取超时"))
        return result
    }

    private suspend fun <T> routerWrite(vararg affected: String, block: suspend () -> T): Result<T> {
        val session = generation
        readCoordinator.invalidate(*affected)
        return try { routerCall { block() } }
        finally { if (session == generation) readCoordinator.invalidate(*affected) }
    }

    val sessionExpired get() = digestAuthInterceptor.sessionExpired
    val authenticated get() = digestAuthInterceptor.authenticated
    val sessionScope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }
    val foreground = MutableStateFlow(true)
    val operations by lazy { OperationTracker(sessionScope, foreground, { readClock() }) }
    private val snapshots = ConcurrentHashMap<String, Any>()
    private val readFailures = MutableStateFlow<Map<String, Long>>(emptyMap())
    @Volatile private var localDataEpoch = 0L
    val localDataVersion get() = localDataEpoch

    /** Clear cached and live data on read failures, including pages currently off screen. */
    fun observeReadFailures(scope: CoroutineScope, invalidate: (Set<String>) -> Unit) {
        var seen = readFailures.value
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            readFailures.collect { failures ->
                val changed = failures.keys.filterTo(mutableSetOf()) { failures[it] != seen[it] }
                seen = failures
                if (changed.isNotEmpty()) invalidate(changed)
            }
        }
    }

    private suspend fun <T> localRead(key: String, block: suspend () -> T): Result<T> {
        val session = sessionGeneration
        val epoch = localDataEpoch
        var result = routerCall { block() }
        currentCoroutineContext().ensureActive()
        // Retry only a read after bounded, reboot-scoped reauthentication. Never replay a write.
        if (result.exceptionOrNull() is RouterAuthenticationException && recoverRebootSession()) {
            result = routerCall { block() }
        }
        if (session != sessionGeneration) throw CancellationException("Session changed")
        if (epoch != localDataEpoch) return Result.failure(IllegalStateException("设备数据已失效"))

        return result
    }

    private fun reportReadFailure(key: String) {
        if (key in setOf("getWlanInfo", "getWlanSecurityInfo", "getWlanWpsInfo")) snapshots.remove("$generation:wifi")
        if (key in setOf("getHomepageInfo", "getWanInfo", "getDhcpInfo", "getApnProfileInfo",
                "getSimInfo", "getFirmwareInfo", "getWlanMacFiltersInfo")) snapshots.remove("$generation:settings")
        readFailures.update { it + (key to ((it[key] ?: 0) + 1)) }
    }

    fun invalidateLocalData() {
        localDataEpoch++
        readCoordinator.invalidateAll()
        snapshots.clear()
        readFailures.update { it + ("*" to ((it["*"] ?: 0) + 1)) }
    }
    @Suppress("UNCHECKED_CAST") fun <T> snapshot(key: String): T? = snapshots["$sessionGeneration:$key"] as? T
    fun saveSnapshot(key: String, value: Any, token: Long = sessionGeneration) { if (token == sessionGeneration) snapshots["$token:$key"] = value }
    fun setForeground(value: Boolean) { foreground.value = value }
    @Volatile private var sessionGeneration = 0L
    val generation get() = sessionGeneration
    private val mutation = java.util.concurrent.atomic.AtomicLong(0)
    private val nextMutation = java.util.concurrent.atomic.AtomicLong(0)
    val mutationBusy get() = mutation.get() != 0L
    fun claimMutation(): Long? {
        val token = nextMutation.incrementAndGet()
        return token.takeIf { mutation.compareAndSet(0, it) }?.also { readCoordinator.pausePolling(true) }
    }
    fun releaseMutation(token: Long?) {
        if (token != null && mutation.compareAndSet(token, 0)) readCoordinator.pausePolling(false)
    }
    private val authenticationMutex = Mutex()
    suspend fun invalidateSessionData() = authenticationMutex.withLock {
        // A late expiry collector must not reset a login that has already replaced it.
        if (sessionExpired.value) {
            dataStore.suppressAutoLogin()
            clearSessionState()
        }
    }
    suspend fun endSession() = authenticationMutex.withLock {
        dataStore.suppressAutoLogin()
        clearSessionState()
        digestAuthInterceptor.clearCredentials()
    }
    private val planStore by lazy { SharedPlanStore(sessionScope, { "$sessionGeneration:${dataStore.getRechargeNo()}".takeIf { dataStore.getRechargeNo().isNotBlank() }.orEmpty() }) { queryPlanInfo() } }
    val planState get() = planStore.state
    suspend fun ensurePlanInfo() = planStore.load()
    private suspend fun clearSessionState() = withContext(NonCancellable + Dispatchers.Main.immediate) {
        finishRebootRecovery()
        sessionGeneration++
        operations.reset()
        mutation.set(0)
        readCoordinator.reset()
        snapshots.clear()
        planStore.reset()
    }
    suspend fun login(username: String, password: String): LoginResult {
        // Do not queue another authentication behind a pending login or logout.
        if (!authenticationMutex.tryLock()) return LoginResult.Busy
        var attemptVersion: Long? = null
        try {
          return withContext(Dispatchers.IO) {
            digestAuthInterceptor.clearCredentials()
            val version = digestAuthInterceptor.sessionVersion()
            attemptVersion = version
            var challenge: Triple<String, String, String>? = null
            val result = authenticate(RouterProtocol.encodeCredential(username), RouterProtocol.encodeCredential(password)) {
                realm, nonce, qop -> challenge = Triple(realm, nonce, qop)
            }
            currentCoroutineContext().ensureActive()
            if (result == LoginResult.Success) withContext(Dispatchers.Main.immediate) {
                if (digestAuthInterceptor.sessionVersion() != version) throw CancellationException("Authentication changed")
                clearSessionState()
                currentCoroutineContext().ensureActive()
                val (realm, nonce, qop) = requireNotNull(challenge)
                if (!digestAuthInterceptor.completeLogin(username, password, realm, nonce, qop, version)) {
                    throw CancellationException("Authentication changed")
                }
                attemptVersion = digestAuthInterceptor.sessionVersion()
                dataStore.allowAutoLogin()
            }
            result
          }
        } catch (e: CancellationException) {
            attemptVersion?.let(digestAuthInterceptor::clearCredentialsIfCurrent)
            throw e
        } catch (_: java.net.SocketTimeoutException) {
            return LoginResult.Timeout
        } catch (_: java.io.InterruptedIOException) {
            return LoginResult.Timeout
        } catch (_: IOException) {
            return LoginResult.Unreachable
        } catch (e: Exception) {
            return LoginResult.InvalidResponse
        } finally {
            authenticationMutex.unlock()
        }
    }

    private suspend fun authenticate(encodedUsername: String, encodedPassword: String,
        onSuccess: (String, String, String) -> Unit): LoginResult {
        val challengeRequest = Request.Builder()
            .url("http://192.168.1.1/login.cgi")
            .build()
        val challengeResponse = okHttpClient.newBuilder()
            .followRedirects(false)
            .build()
            .newCall(challengeRequest).awaitResponse()

        val authHeader = challengeResponse.use { it.header("WWW-Authenticate") }
        currentCoroutineContext().ensureActive()
        if (authHeader == null || !authHeader.startsWith("Digest")) return LoginResult.InvalidResponse

        val params = parseDigestHeader(authHeader)
        val realm = params["realm"]?.takeIf { it.isNotBlank() } ?: return LoginResult.InvalidResponse
        val nonce = params["nonce"]?.takeIf { it.isNotBlank() } ?: return LoginResult.InvalidResponse
        val qop = params["qop"] ?: "auth"
        val nc = "00000001"
        val cnonce = generateCnonce()

        val ha1 = md5("$encodedUsername:$realm:$encodedPassword")
        val ha2 = md5("GET:$LOGIN_DIGEST_URI")
        val response = md5("$ha1:$nonce:$nc:$cnonce:$qop:$ha2")

        val loginUrl = "http://192.168.1.1/login.cgi".toHttpUrl().newBuilder()
            .addQueryParameter("Action", "Digest")
            .addEncodedQueryParameter("username", encodedUsername)
            .addQueryParameter("realm", realm).addQueryParameter("nonce", nonce)
            .addQueryParameter("response", response).addQueryParameter("qop", qop)
            .addQueryParameter("cnonce", cnonce).addQueryParameter("temp", "marvell")
            .addQueryParameter("_", System.currentTimeMillis().toString()).build()

        val authCnonce = generateCnonce()
        val authHa2 = md5("GET:$XML_ACTION_DIGEST_URI")
        val authResponse = md5("$ha1:$nonce:$nc:$authCnonce:$qop:$authHa2")
        val authValue = "Digest username=\"$encodedUsername\", realm=\"$realm\", " +
            "nonce=\"$nonce\", uri=\"$XML_ACTION_DIGEST_URI\", response=\"$authResponse\", " +
            "qop=$qop, nc=$nc, cnonce=\"$authCnonce\""

        val loginRequest = Request.Builder()
            .url(loginUrl)
            .header("Authorization", authValue)
            .build()
        val loginResponse = okHttpClient.newBuilder()
            .followRedirects(false)
            .build()
            .newCall(loginRequest).awaitResponse()
        return loginResponse.use {
            val body = it.body?.string().orEmpty()
            currentCoroutineContext().ensureActive()
            when {
                RouterProtocol.loginSucceeded(it.code, body) -> {
                    onSuccess(realm, nonce, qop)
                    LoginResult.Success
                }
                it.code == 401 || it.code == 403 || RouterProtocol.isAuthenticationFailure(body) -> LoginResult.InvalidCredentials
                else -> LoginResult.InvalidResponse
            }
        }
    }

    private var rebootRecoveryToken: Long? = null

    fun finishRebootRecovery() {
        digestAuthInterceptor.endRebootRecovery(rebootRecoveryToken)
        rebootRecoveryToken = null
    }

    /** Uses in-memory credentials only; no logout, preference changes or new repository session. */
    internal suspend fun recoverRebootSession(): Boolean {
        if (digestAuthInterceptor.rebootRecoveryCredentials() == null || !authenticationMutex.tryLock()) return false
        try {
            val credentials = digestAuthInterceptor.rebootRecoveryCredentials() ?: return false
            var recovered = false
            val result = withContext(Dispatchers.IO) {
                try {
                    authenticate(credentials.encodedUsername, credentials.encodedPassword) { realm, nonce, qop ->
                        recovered = digestAuthInterceptor.completeRebootRecovery(credentials, realm, nonce, qop)
                    }
                } catch (error: CancellationException) { throw error }
                catch (_: IOException) { LoginResult.Unreachable }
            }
            // A real bad-password rejection still ends the session; connection/startup errors do not.
            if (result == LoginResult.InvalidCredentials) digestAuthInterceptor.invalidateSession(credentials.version)
            return result == LoginResult.Success && recovered
        } finally {
            authenticationMutex.unlock()
        }
    }

    private fun parseDigestHeader(header: String): Map<String, String> {
        val params = mutableMapOf<String, String>()
        val regex = Regex("""(\w+)="?([^",]+)"?""")
        regex.findAll(header.removePrefix("Digest").trim()).forEach {
            params[it.groupValues[1]] = it.groupValues[2]
        }
        return params
    }

    private fun generateCnonce(): String {
        val bytes = ByteArray(16)
        java.security.SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }.take(16)
    }

    private fun md5(input: String): String {
        val digest = MessageDigest.getInstance("MD5")
        return digest.digest(input.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    suspend fun getHomepageInfo(fresh: Boolean = false, maxAge: Long = 0): Result<HomepageInfo> {
        if (fresh) readCoordinator.invalidate("getHomepageInfo")
        return readCoordinator.read("getHomepageInfo", maxAge)
    }
    suspend fun getStatusInfo(maxAge: Long = 0): Result<StatusInfo> = readCoordinator.read("getStatusInfo", maxAge)
    suspend fun getEngineeringInfo(maxAge: Long = 0): Result<EngineeringInfo> = readCoordinator.read("getEngineeringInfo", maxAge)
    suspend fun getWlanInfo(maxAge: Long = 0): Result<WlanInfo> = readCoordinator.read("getWlanInfo", maxAge)
    suspend fun getWlanSecurityInfo(maxAge: Long = 0): Result<WlanSecurityInfo> = readCoordinator.read("getWlanSecurityInfo", maxAge)
    suspend fun getWanInfo(maxAge: Long = 0): Result<WanInfo> = readCoordinator.read("getWanInfo", maxAge)
    suspend fun getWanPdpContextInfo(maxAge: Long = 0): Result<WanPdpContextInfo> = readCoordinator.read("getWanPdpContextInfo", maxAge)
    suspend fun getApnProfileInfo(maxAge: Long = 0): Result<ApnProfileInfo> = readCoordinator.read("getApnProfileInfo", maxAge)
    suspend fun getDeviceManagementInfo(maxAge: Long = 0): Result<DeviceManagementInfo> = readCoordinator.read("getDeviceManagementInfo", maxAge)
    suspend fun getDhcpInfo(maxAge: Long = 0): Result<DhcpInfo> = readCoordinator.read("getDhcpInfo", maxAge)
    suspend fun getLoginInfo(maxAge: Long = 0): Result<LoginInfo> = readCoordinator.read("getLoginInfo", maxAge)
    suspend fun getFirmwareInfo(maxAge: Long = 0): Result<FirmwareInfo> = readCoordinator.read("getFirmwareInfo", maxAge)
    suspend fun getCustomFwInfo(maxAge: Long = 0): Result<CustomFwInfo> = readCoordinator.read("getCustomFwInfo", maxAge)
    suspend fun getWlanMacFiltersInfo(maxAge: Long = 0): Result<WlanMacFiltersInfo> = readCoordinator.read("getWlanMacFiltersInfo", maxAge)
    suspend fun getWlanWpsInfo(maxAge: Long = 0): Result<WpsInfo> = readCoordinator.read("getWlanWpsInfo", maxAge)
    suspend fun getAccountManagementInfo(maxAge: Long = 0): Result<AccountManagementInfo> = readCoordinator.read("getAccountManagementInfo", maxAge)
    suspend fun getStatisticsInfo(maxAge: Long = 0): Result<StatisticsInfo> = readCoordinator.read("getStatisticsInfo", maxAge)
    suspend fun getSimInfo(maxAge: Long = 0): Result<SimInfo> = readCoordinator.read("getSimInfo", maxAge)
    suspend fun getSmsAuthTerminalList(maxAge: Long = 0): Result<SmsAuthTerminalList> = readCoordinator.read("getSmsAuthTerminalList", maxAge)
    suspend fun logout(): Result<Unit> = authenticationMutex.withLock {
        dataStore.suppressAutoLogin()
        routerCall {
            clearSessionState()
            try {
                api.logout()
            } finally {
                digestAuthInterceptor.clearCredentials()
            }
        }
    }

    private fun jsonBody(data: Any): okhttp3.RequestBody {
        return gson.toJson(data).toRequestBody("application/json".toMediaType())
    }

    suspend fun setWlanSecurity(data: Map<String, Any>): Result<ApiResult> =
        routerWrite("getWlanSecurityInfo", "getHomepageInfo", "getWlanWpsInfo") { api.setWlanSecurity(jsonBody(data)) }

    suspend fun setWlan(data: Map<String, Any>): Result<ApiResult> =
        routerWrite("getWlanInfo", "getHomepageInfo", "getWlanWpsInfo") { api.setWlan(jsonBody(data)) }

    suspend fun setWan(data: Map<String, Any>): Result<ApiResult> =
        routerWrite("getWanInfo", "getHomepageInfo", "getEngineeringInfo", "getWanPdpContextInfo", "getApnProfileInfo") { api.setWan(jsonBody(data)) }

    suspend fun setDeviceManagement(data: Map<String, Any>): Result<ApiResult> =
        routerWrite("getDeviceManagementInfo", "getWlanMacFiltersInfo") { api.setDeviceManagement(jsonBody(data)) }

    suspend fun setAccountManagement(data: Map<String, Any>): Result<ApiResult> =
        routerWrite("getAccountManagementInfo") { api.setAccountManagement(jsonBody(data)) }

    suspend fun setLan(data: Map<String, Any>): Result<ApiResult> =
        routerWrite("getDhcpInfo") { api.setLan(jsonBody(data)) }

    suspend fun setWlanMacFilters(data: Map<String, Any>): Result<ApiResult> =
        routerWrite("getWlanMacFiltersInfo", "getDeviceManagementInfo") { api.setWlanMacFilters(jsonBody(data)) }

    suspend fun setStatistics(data: Map<String, Any>): Result<ApiResult> =
        routerWrite("getStatisticsInfo", "getStatusInfo") { api.setStatistics(jsonBody(data)) }

    suspend fun setCustomFw(data: Map<String, Any>): Result<ApiResult> =
        routerWrite("getCustomFwInfo") { api.setCustomFw(jsonBody(data)) }

    suspend fun restartDevice(): Result<Boolean> {
        rebootRecoveryToken = digestAuthInterceptor.beginRebootRecovery()
        val result = try {
            routerCall { api.restartDevice(); true }
        } catch (error: CancellationException) {
            finishRebootRecovery()
            throw error
        }
        if (result.isFailure && !com.flymero.mifimanager.data.api.isUncertainWriteFailure(result.exceptionOrNull())) {
            finishRebootRecovery()
        }
        return result
    }

    suspend fun restoreFactory(): Result<Boolean> = routerCall { api.restoreFactory(); true }

    suspend fun blockDevice(mac: String): Result<ApiResult> =
        routerWrite("getDeviceManagementInfo", "getWlanMacFiltersInfo") { api.setDeviceManagement(jsonBody(mapOf("action" to "2", "mac" to mac))) }

    suspend fun unblockDevice(mac: String): Result<ApiResult> =
        routerWrite("getDeviceManagementInfo", "getWlanMacFiltersInfo") { api.setDeviceManagement(jsonBody(mapOf("action" to "3", "mac" to mac))) }

    suspend fun toggleCellular(connect: Boolean): Result<ApiResult> =
        routerWrite("getWanInfo", "getHomepageInfo", "getEngineeringInfo", "getWanPdpContextInfo", "getApnProfileInfo") {
            if (connect) {
                api.setWan(jsonBody(mapOf(
                    "connect_disconnect" to "cellular"
                )))
            } else {
                api.setWan(jsonBody(mapOf(
                    "connect_disconnect" to "disabled"
                )))
            }
        }

    suspend fun sendSmsAuth(phoneNum: String, mac: String): Result<SmsAuthResult> =
        routerCall { api.smsAuthSendSms(jsonBody(mapOf("phoneNum" to phoneNum, "mac" to mac))) }

    suspend fun verifySmsAuth(phoneNum: String, mac: String, code: String): Result<SmsAuthResult> =
        routerWrite("getSmsAuthTerminalList", "getDeviceManagementInfo") {
            api.smsAuthVerify(jsonBody(mapOf(
                "phoneNum" to phoneNum, "mac" to mac, "verifyCode" to code
            )))
        }

    suspend fun setSimConfig(switchMode: String, soleSimId: String? = null): Result<ApiResult> =
        routerWrite("getSimInfo", "getHomepageInfo", "getEngineeringInfo", "getWanPdpContextInfo", "getApnProfileInfo") {
            val data = mutableMapOf<String, Any>("switch_mode" to switchMode)
            if (soleSimId != null) data["sole_sim_id"] = soleSimId
            api.setSimConfig(jsonBody(data))
        }

    suspend fun clearTrafficStats(): Result<ApiResult> =
        routerWrite("getStatisticsInfo", "getStatusInfo") { api.setStatistics(jsonBody(mapOf("reset" to "1"))) }

    suspend fun setMacBlacklistEnabled(currentInfo: WlanMacFiltersInfo, enabled: Boolean): Result<ApiResult> {
        if (!currentInfo.isBlacklistMode()) return Result.failure(IllegalStateException("当前不是黑名单模式，请先在管理页确认过滤模式"))
        if (enabled && !RouterValidation.isMac(currentInfo.currentDeviceMac))
            return Result.failure(IllegalStateException("无法识别当前设备，请刷新后重试"))
        if (enabled && currentInfo.denyList.any { normalizeMacAddress(it.mac) == currentInfo.normalizedCurrentDeviceMac() })
            return Result.failure(IllegalArgumentException("黑名单包含当前设备，不能启用"))
        return setWlanMacFilters(
            linkedMapOf(
                "enable" to if (enabled) "1" else "0",
                "mode" to "2",
                "deny_list" to currentInfo.blacklistEntries().map { mapOf("mac" to it.mac) }
            )
        )
    }

    suspend fun addMacToBlacklist(currentInfo: WlanMacFiltersInfo, mac: String): Result<ApiResult> {
        if (!currentInfo.isBlacklistMode()) return Result.failure(IllegalStateException("当前不是黑名单模式"))
        if (!RouterValidation.isMac(mac)) return Result.failure(IllegalArgumentException("MAC 地址无效"))
        val normalizedMac = normalizeMacAddress(mac)
        if (normalizedMac == currentInfo.normalizedCurrentDeviceMac())
            return Result.failure(IllegalArgumentException("不能将当前设备加入黑名单"))
        val entries = currentInfo.blacklistEntries().map { it.mac.uppercase() }.toMutableList()
        if (entries.any { it.equals(normalizedMac, ignoreCase = true) }) {
            return Result.success(ApiResult(result = "success"))
        }
        entries += normalizedMac
        return setWlanMacFilters(
            linkedMapOf(
                "enable" to if (currentInfo.isEnabled()) "1" else "0",
                "mode" to "2",
                "deny_list" to entries.map { mapOf("mac" to it) }
            )
        )
    }

    suspend fun removeMacFromBlacklist(currentInfo: WlanMacFiltersInfo, index: Int): Result<ApiResult> {
        if (!currentInfo.isBlacklistMode()) return Result.failure(IllegalStateException("当前不是黑名单模式"))
        val entry = currentInfo.blacklistEntries().getOrNull(index)
            ?: return Result.failure(IllegalArgumentException("Invalid blacklist index"))
        val deleteIndex = entry.index.ifBlank { index.toString() }
        return setWlanMacFilters(
            linkedMapOf(
                "enable" to if (currentInfo.isEnabled()) "1" else "0",
                "mode" to "2",
                "deny_delete_index" to "$deleteIndex,"
            )
        )
    }

    suspend fun changePassword(newPassword: String): Result<ApiResult> =
        routerWrite("getAccountManagementInfo") {
            val username = digestAuthInterceptor.currentUsername()
            require(username.isNotBlank()) { "无法确定当前账号，请重新登录" }
            val result = api.setAccountManagement(jsonBody(mapOf(
                "account_action" to "1",
                "router_user_list" to listOf(mapOf(
                    "username" to encodeValue(username),
                    "password" to encodeValue(newPassword)
                ))
            )))
            if (result.isSuccess) {
                digestAuthInterceptor.clearCredentials()
                dataStore.clearLoginCredentials()
            }
            result
        }

    suspend fun saveWifiSecurity(
        currentSecurityInfo: WlanSecurityInfo,
        ssid: String,
        password: String,
        mode: String,
        ssidBroadcast: Boolean
    ): Result<ApiResult> = routerWrite("getWlanSecurityInfo", "getHomepageInfo", "getWlanWpsInfo") {
        RouterValidation.wifiSecurityError(currentSecurityInfo, ssid, password, mode)?.let { throw IllegalArgumentException(it) }
        val data = linkedMapOf<String, Any>(
            "ssid" to currentSecurityInfo.encodeSsid(ssid),
            "ssid_bcast" to if (ssidBroadcast) "1" else "0",
            "mode" to mode
        )
        if (mode != "None") {
            val modeKey = if (mode == "WEP") "$mode.key1" else "$mode.key"
            data[modeKey] = password
            currentSecurityModeValue(currentSecurityInfo, mode)?.let {
                data["$mode.mode"] = it
            }
            if (mode == "WAPI-PSK") {
                currentSecurityKeyType(currentSecurityInfo)?.let {
                    data["$mode.key_type"] = it
                }
            }
        }
        api.setWlanSecurity(jsonBody(data))
    }

    suspend fun startWpsPushButton(): Result<ApiResult> =
        setWlanSecurity(linkedMapOf("connect_method" to "1"))

    suspend fun startWpsPin(pin: String): Result<ApiResult> =
        setWlanSecurity(
            linkedMapOf(
                "connect_method" to "2",
                "wps_pin" to normalizeWpsPin(pin)
            )
        )

    suspend fun cancelWps(): Result<ApiResult> =
        setWlanSecurity(linkedMapOf("connect_method" to "3"))

    suspend fun saveWifiSettings(
        currentWlanInfo: WlanInfo,
        wlanEnable: Boolean,
        apIsolate: Boolean,
        bandwidthAcs: Boolean = true,
        channel: String = currentWlanInfo.channel,
        bandwidth: String = currentWlanInfo.bandwidth,
        maxClients: String = currentWlanInfo.maxClients
    ): Result<ApiResult> = routerWrite("getWlanInfo", "getHomepageInfo", "getWlanWpsInfo") {
        val data = linkedMapOf<String, Any>(
            "wlan_enable" to if (wlanEnable) "1" else "0",
            "rf_band" to currentWlanInfo.rfBand,
            "net_mode" to currentWlanInfo.netMode,
            "max_clients" to maxClients,
            "ap_isolate" to if (apIsolate) "1" else "0",
            "bandwidth_acs" to if (bandwidthAcs) "1" else "0"
        )
        if (!bandwidthAcs) {
            data["channel"] = channel
            data["bandwidth"] = bandwidth
        }
        api.setWlan(jsonBody(data))
    }

    suspend fun saveWifiAutoOff(sleepMinutes: String): Result<ApiResult> =
        setWlan(
            linkedMapOf(
                "wifi_sleep_time" to sleepMinutes,
                "wifi_sleep_action" to "1"
            )
        )

    suspend fun setNetworkMode(currentWanInfo: WanInfo, mode: String): Result<ApiResult> = routerWrite("getWanInfo", "getHomepageInfo", "getEngineeringInfo", "getWanPdpContextInfo", "getApnProfileInfo") {
        val data = linkedMapOf<String, Any>(
            "NW_mode" to mode,
            "NW_mode_action" to "1"
        )
        when (mode) {
            "1" -> {
                data["prefer_mode"] = "1"
                data["prefer_mode_action"] = "1"
            }
            "3" -> {
                data["prefer_mode"] = "3"
                data["prefer_mode_action"] = "1"
            }
            "4" -> {
                data["prefer_mode"] = "5"
                data["prefer_mode_action"] = "1"
            }
            "8" -> {
                data["prefer_mode"] = "8"
                data["prefer_mode_action"] = "1"
            }
        }
        if (currentWanInfo.mtu.isNotBlank()) {
            data["mtu"] = currentWanInfo.mtu
            data["mtu_action"] = "1"
        }
        api.setWan(jsonBody(data))
    }

    suspend fun saveApnProfile(
        currentInfo: ApnProfileInfo,
        profileName: String,
        apn: String,
        ipType: String,
        authType: String,
        username: String,
        password: String
    ): Result<ApiResult> = routerWrite("getWanInfo", "getHomepageInfo", "getEngineeringInfo", "getWanPdpContextInfo", "getApnProfileInfo") {
        val existing = currentInfo.profileList.firstOrNull { it.profileName == profileName }
        val profile = apnProfilePayload(
            profileName = profileName,
            apn = apn,
            ipType = ipType,
            authType = authType,
            username = username,
            password = password,
            enabled = existing?.isEnabled() == true,
            isDefault = existing?.isDefault() == true
        )
        api.setWan(jsonBody(linkedMapOf("profile_list" to listOf(profile))))
    }

    suspend fun setDefaultApn(currentInfo: ApnProfileInfo, profileName: String): Result<ApiResult> = routerWrite("getWanInfo", "getHomepageInfo", "getEngineeringInfo", "getWanPdpContextInfo", "getApnProfileInfo") {
        val selected = currentInfo.profileList.firstOrNull { it.profileName == profileName }
            ?: return@routerWrite ApiResult()
        val current = currentInfo.profileList.firstOrNull { it.isEnabled() }
        val profiles = mutableListOf<Map<String, Any>>()
        profiles += apnProfilePayload(
            profileName = selected.profileName,
            apn = selected.apn,
            ipType = selected.ipType,
            authType = selected.authType(),
            username = selected.username(),
            password = selected.password(),
            enabled = true,
            isDefault = selected.isDefault()
        )
        if (current != null && current.profileName != selected.profileName) {
            profiles += apnProfilePayload(
                profileName = current.profileName,
                apn = current.apn,
                ipType = current.ipType,
                authType = current.authType(),
                username = current.username(),
                password = current.password(),
                enabled = false,
                isDefault = current.isDefault()
            )
        }
        api.setWan(jsonBody(linkedMapOf(
            "auto_apn" to if (selected.profileName == "PDN1") "1" else "0",
            "auto_apn_action" to "1",
            "profile_list" to profiles
        )))
    }

    suspend fun deleteApnProfile(profileName: String): Result<ApiResult> =
        setWan(linkedMapOf("profile_list" to listOf(linkedMapOf("profile_name" to profileName, "delete" to "1"))))

    private fun apnProfilePayload(
        profileName: String,
        apn: String,
        ipType: String,
        authType: String,
        username: String,
        password: String,
        enabled: Boolean,
        isDefault: Boolean
    ): Map<String, Any> = linkedMapOf(
        "profile_name" to profileName,
        "enable" to if (enabled) "1" else "0",
        "default" to if (isDefault) "1" else "0",
        "apn" to apn,
        "lte_apn" to apn,
        "iptype" to ipType,
        "qci" to "0",
        "authtype2g3" to authType,
        "usr2g3" to username,
        "paswd2g3" to password,
        "authtype4g" to authType,
        "usr4g" to username,
        "paswd4g" to password
    )

    private fun encodeValue(value: String): String = RouterProtocol.encodeCredential(value)

    private fun normalizeMacAddress(value: String): String =
        value.trim().replace('-', ':').uppercase()

    private fun normalizeWpsPin(value: String): String =
        value.trim().replace("-", "")

    private fun currentSecurityModeValue(info: WlanSecurityInfo, mode: String): String? = when (mode) {
        "WPA2-PSK" -> info.wpa2Psk?.mode
        "WPA-PSK" -> info.wpaPsk?.mode
        "Mixed" -> info.mixed?.mode
        "WPA3-SAE" -> info.wpa3Sae?.mode
        "WPA2-WPA3" -> info.wpa2Wpa3?.mode
        else -> null
    }

    private fun currentSecurityKeyType(info: WlanSecurityInfo): String? = info.wapiPsk?.keyType

    private data class PlanProvider(
        val key: String,
        val name: String,
        val baseUrl: String
    ) {
        val loginCardUrl: String get() = "$baseUrl/api/card/loginCard"
        val orderListUrl: String get() = "$baseUrl/api/order/orderList"
    }

    private data class PlanProviderDiscovery(
        val provider: PlanProvider? = null,
        val response: PlanLoginResponse
    )

    private val planProviders = listOf(
        PlanProvider("xuanxiao", "喧嚣", "http://gdey.ruijiadashop.cn"),
        PlanProvider("shengtonglong", "盛通龙", "http://pddwifi.gzkpiot.com"),
        PlanProvider("jingle", "晶乐", "http://cxhy.hengheiot.com")
    )

    private fun getCachedPlanProvider(rechargeNo: String): PlanProvider? {
        val prefs = dataStore.context.getSharedPreferences("mifi_prefs", android.content.Context.MODE_PRIVATE)
        val savedRechargeNo = prefs.getString("plan_provider_recharge_no", null)
        val savedKey = prefs.getString("plan_provider_key", null)
        if (savedRechargeNo == rechargeNo && savedKey != null) {
            return planProviders.firstOrNull { it.key == savedKey }
        }

        // A legacy URL has no query-number binding and cannot identify this number's provider.
        return null
    }

    private fun requirePlanIdentity(rechargeNo: String, requestGeneration: Long) {
        if (requestGeneration != sessionGeneration || rechargeNo != dataStore.getRechargeNo()) {
            throw CancellationException("Plan identity changed")
        }
    }

    private fun savePlanProvider(rechargeNo: String, provider: PlanProvider, requestGeneration: Long) = synchronized(dataStore) {
        requirePlanIdentity(rechargeNo, requestGeneration)
        dataStore.context.getSharedPreferences("mifi_prefs", android.content.Context.MODE_PRIVATE)
            .edit()
            .putString("plan_provider_recharge_no", rechargeNo)
            .putString("plan_provider_key", provider.key)
            .remove("plan_api_url")
            .apply()
    }

    private fun candidatePlanProviders(rechargeNo: String): List<PlanProvider> {
        val cachedProvider = getCachedPlanProvider(rechargeNo)
        return if (cachedProvider == null) {
            planProviders
        } else {
            listOf(cachedProvider) + planProviders.filterNot { it.key == cachedProvider.key }
        }
    }

    private fun planLoginBody(rechargeNo: String): okhttp3.RequestBody =
        gson.toJson(mapOf("dev_no" to rechargeNo, "type" to 2))
            .toRequestBody("application/json".toMediaType())

    private fun orderListBody(rechargeNo: String): okhttp3.RequestBody =
        gson.toJson(PlanRequestSigning.orderParameters(rechargeNo))
            .toRequestBody("application/json".toMediaType())

    private suspend fun makePlanRequest(url: String, body: okhttp3.RequestBody): String {
        var requestUrl = url
        var redirectCount = 0

        while (true) {
            val request = Request.Builder()
                .url(requestUrl)
                .header("Accept", "application/json")
                .post(body)
                .build()
            val response = okHttpClient.newBuilder()
                .followRedirects(false)
                .build()
                .newCall(request)
                .awaitResponse()

            response.use {
                if (it.code in 301..308) {
                    val location = it.header("Location")
                        ?: throw java.io.IOException("Redirect without Location")
                    if (redirectCount++ >= 3) throw java.io.IOException("Too many redirects")
                    requestUrl = resolveRedirectUrl(requestUrl, location)
                    return@use
                }
                if (!it.isSuccessful) throw java.io.IOException("HTTP ${it.code}")
                return it.body?.string() ?: ""
            }
        }
    }

    private fun resolveRedirectUrl(baseUrl: String, location: String): String =
        runCatching { java.net.URI(baseUrl).resolve(location).toString() }
            .getOrElse { location }

    private suspend fun requestPlanInfo(provider: PlanProvider, rechargeNo: String): PlanLoginResponse {
        val json = makePlanRequest(provider.loginCardUrl, planLoginBody(rechargeNo))
        return PlanResponseParser.plan(json)
    }

    private suspend fun requestOrderList(provider: PlanProvider, rechargeNo: String): OrderListResponse {
        val json = makePlanRequest(provider.orderListUrl, orderListBody(rechargeNo))
        return PlanResponseParser.orders(json)
    }

    private suspend fun discoverPlanProvider(rechargeNo: String, requestGeneration: Long): PlanProviderDiscovery {
        var hasServiceResponse = false

        candidatePlanProviders(rechargeNo).forEach { provider ->
            currentCoroutineContext().ensureActive()
            requirePlanIdentity(rechargeNo, requestGeneration)
            val response = try { requestPlanInfo(provider, rechargeNo) }
                catch (e: CancellationException) { throw e } catch (e: Exception) { null }
                ?: return@forEach
            hasServiceResponse = true
            currentCoroutineContext().ensureActive()
            requirePlanIdentity(rechargeNo, requestGeneration)
            val echoedNumber = response.data?.equipment?.devNo?.trim().orEmpty()
            if (response.isSuccess && response.data != null &&
                (echoedNumber.isEmpty() || echoedNumber == rechargeNo)) {
                savePlanProvider(rechargeNo, provider, requestGeneration)
                return PlanProviderDiscovery(provider, response)
            }
        }

        val message = if (hasServiceResponse) {
            "未在${planProviders.joinToString("、") { it.name }}查询到该充值号"
        } else {
            "套餐服务暂不可用"
        }
        return PlanProviderDiscovery(response = PlanLoginResponse(code = 0, msg = message))
    }

    suspend fun getPlanInfo(): Result<PlanLoginResponse> = planStore.load(manual = true)

    private suspend fun queryPlanInfo(): Result<PlanLoginResponse> = withContext(Dispatchers.IO) {
        try {
            val requestGeneration = sessionGeneration
            val rechargeNo = dataStore.getRechargeNo()
            if (rechargeNo.isEmpty()) return@withContext Result.failure(Exception("未设置充值号"))
            Result.success(discoverPlanProvider(rechargeNo, requestGeneration).response)
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getOrderList(): Result<OrderListResponse> = withContext(Dispatchers.IO) {
        try {
            val requestGeneration = sessionGeneration
            val rechargeNo = dataStore.getRechargeNo()
            if (rechargeNo.isEmpty()) return@withContext Result.failure(Exception("未设置充值号"))
            val provider = getCachedPlanProvider(rechargeNo)
            if (provider == null) {
                return@withContext Result.success(
                    OrderListResponse(code = 0, msg = "请先刷新首页套餐")
                )
            }
            val response = requestOrderList(provider, rechargeNo)
            currentCoroutineContext().ensureActive()
            requirePlanIdentity(rechargeNo, requestGeneration)
            Result.success(response)
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            Result.failure(e)
        }
    }
}

private suspend fun Call.awaitResponse(): Response = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (!continuation.isCancelled) continuation.resumeWithException(e)
        }
        override fun onResponse(call: Call, response: Response) {
            continuation.resume(response) { _, value, _ -> value.close() }
        }
    })
}
