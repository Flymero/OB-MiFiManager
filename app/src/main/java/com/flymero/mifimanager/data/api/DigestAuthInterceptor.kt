package com.flymero.mifimanager.data.api

import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class DigestAuthInterceptor(
    private var username: String = "",
    private var password: String = ""
) : Interceptor {

    private companion object {
        const val XML_ACTION_DIGEST_URI = "/cgi/xml_action.cgi"
    }

    private var realm: String = "Highwmg"
    private var nonce: String = ""
    private var qop: String = "auth"
    private var nonceCount: Int = 1
    private var sessionUsername: String = ""
    private var sessionVersion: Long = 0
    private var nextRecoveryId = 0L
    private var rebootRecoveryId: Long? = null
    private var rebootRecoveryRequested = false
    private var rebootRecoveries = 0
    private val _sessionExpired = MutableStateFlow(false)
    val sessionExpired: StateFlow<Boolean> = _sessionExpired
    private val _authenticated = MutableStateFlow(false)
    val authenticated: StateFlow<Boolean> = _authenticated

    @Synchronized
    fun updateCredentials(username: String, password: String) {
        resetRebootRecovery()
        sessionVersion++
        this.sessionUsername = username
        this.username = RouterProtocol.encodeCredential(username)
        this.password = RouterProtocol.encodeCredential(password)
        _sessionExpired.value = false
        _authenticated.value = true
    }

    @Synchronized
    fun clearCredentials() {
        resetRebootRecovery()
        sessionVersion++
        this.username = ""
        this.password = ""
        this.nonce = ""
        this.nonceCount = 1
        this.sessionUsername = ""
        _sessionExpired.value = false
        _authenticated.value = false
    }

    @Synchronized
    fun currentUsername(): String = sessionUsername

    @Synchronized
    fun sessionVersion(): Long = sessionVersion

    @Synchronized
    fun completeLogin(username: String, password: String, realm: String, nonce: String,
        qop: String, expectedVersion: Long): Boolean {
        if (sessionVersion != expectedVersion) return false
        updateCredentials(username, password)
        updateNonce(realm, nonce, qop, nextNonceCount = 2)
        return true
    }

    @Synchronized
    fun clearCredentialsIfCurrent(expectedVersion: Long) {
        if (sessionVersion == expectedVersion) clearCredentials()
    }

    @Synchronized
    fun invalidateSession(expectedVersion: Long = sessionVersion) {
        if (expectedVersion != sessionVersion) return
        clearCredentials()
        _sessionExpired.value = true
    }

    /** Only a user-requested reboot may temporarily retain credentials after an auth rejection. */
    @Synchronized
    fun beginRebootRecovery(): Long? {
        if (!_authenticated.value || username.isEmpty() || rebootRecoveryId != null) return null
        return (++nextRecoveryId).also {
            rebootRecoveryId = it
            rebootRecoveryRequested = false
            rebootRecoveries = 0
        }
    }

    @Synchronized
    fun endRebootRecovery(token: Long?) {
        if (token != null && rebootRecoveryId == token) resetRebootRecovery()
    }

    private fun resetRebootRecovery() {
        rebootRecoveryId = null
        rebootRecoveryRequested = false
        rebootRecoveries = 0
    }

    @Synchronized
    fun handleAuthenticationFailure(expectedVersion: Long) {
        if (expectedVersion != sessionVersion) return
        if (rebootRecoveryId != null && rebootRecoveries < 3) {
            rebootRecoveryRequested = true
            nonce = "" // The router's pre-reboot nonce/session is no longer reusable.
        } else invalidateSession(expectedVersion)
    }

    internal class RecoveryCredentials(
        val token: Long, val version: Long, val encodedUsername: String, val encodedPassword: String
    ) {
        override fun toString() = "RecoveryCredentials(redacted)"
    }

    @Synchronized
    internal fun rebootRecoveryCredentials(): RecoveryCredentials? {
        val token = rebootRecoveryId ?: return null
        if (!rebootRecoveryRequested || !_authenticated.value) return null
        return RecoveryCredentials(token, sessionVersion, username, password)
    }

    @Synchronized
    internal fun completeRebootRecovery(credentials: RecoveryCredentials, realm: String,
        nonce: String, qop: String): Boolean {
        if (rebootRecoveryId != credentials.token || sessionVersion != credentials.version) return false
        sessionVersion++ // Late responses from before recovery cannot invalidate the recovered session.
        updateNonce(realm, nonce, qop, nextNonceCount = 2)
        rebootRecoveryRequested = false
        rebootRecoveries++
        return true // authenticated stays true; navigation and repository generation stay unchanged.
    }

    @Synchronized
    fun updateNonce(realm: String, nonce: String, qop: String = "auth", nextNonceCount: Int = 1) {
        this.realm = realm
        this.nonce = nonce
        this.qop = qop
        this.nonceCount = nextNonceCount
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()

        if (!isRouterRequest(request.url.host)) return chain.proceed(request)
        // Login supplies its own two Digest URIs and must not reuse an old session.
        if (request.url.encodedPath.endsWith("/login.cgi")) return chain.proceed(request)
        val (version, hasCredentials, hasNonce) = synchronized(this) {
            Triple(sessionVersion, username.isNotEmpty(), nonce.isNotEmpty())
        }
        if (!hasCredentials) return chain.proceed(request)

        if (hasNonce) {
            val authHeader = buildAuthHeader(request.method, digestUriFor(request.url.encodedPath), version)
            val authRequest = request.newBuilder()
                .header("Authorization", authHeader)
                .build()
            val response = chain.proceed(authRequest)
            if (response.code != 401) return response
            response.close()
        }

        // Try without auth first
        ensureCurrentSession(version)
        val initialResponse = chain.proceed(request)
        if (initialResponse.code != 401) return initialResponse

        val authHeaderStr = initialResponse.header("WWW-Authenticate")
        if (authHeaderStr == null || !authHeaderStr.startsWith("Digest")) return initialResponse

        val params = parseDigestHeader(authHeaderStr)
        val challengeNonce = params["nonce"] ?: return initialResponse
        try {
            synchronized(this) {
                ensureCurrentSession(version)
                updateNonce(params["realm"] ?: realm, challengeNonce, params["qop"] ?: "auth")
            }
        } catch (error: IOException) {
            initialResponse.close()
            throw error
        }
        initialResponse.close()

        val authValue = buildAuthHeader(request.method, digestUriFor(request.url.encodedPath), version)
        val authenticatedRequest = request.newBuilder()
            .header("Authorization", authValue)
            .build()

        return chain.proceed(authenticatedRequest)
    }

    private fun isRouterRequest(host: String): Boolean =
        host == "192.168.1.1"

    private fun digestUriFor(path: String): String =
        if (path.endsWith("/xml_action.cgi")) XML_ACTION_DIGEST_URI else path

    @Synchronized
    private fun ensureCurrentSession(expectedVersion: Long) {
        if (sessionVersion != expectedVersion) throw IOException("登录状态已变化，请重新操作")
    }

    private fun buildAuthHeader(method: String, uri: String, expectedVersion: Long): String {
        return synchronized(this) {
            ensureCurrentSession(expectedVersion)
            val nc = nonceCount.toString(16).uppercase().padStart(8, '0')
            nonceCount += 1
            val cnonce = generateCnonce()
            val ha1 = md5("$username:$realm:$password")
            val ha2 = md5("$method:$uri")
            val response = md5("$ha1:$nonce:$nc:$cnonce:$qop:$ha2")
            "Digest username=\"$username\", realm=\"$realm\", " +
                "nonce=\"$nonce\", uri=\"$uri\", response=\"$response\", " +
                "qop=$qop, nc=$nc, cnonce=\"$cnonce\""
        }
    }

    private fun parseDigestHeader(header: String): Map<String, String> {
        val params = mutableMapOf<String, String>()
        val content = header.removePrefix("Digest").trim()
        val regex = Regex("""(\w+)="?([^",]+)"?""")
        regex.findAll(content).forEach { match ->
            params[match.groupValues[1]] = match.groupValues[2]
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
        val bytes = digest.digest(input.toByteArray())
        return bytes.joinToString("") { "%02x".format(it) }
    }
}
