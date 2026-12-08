package com.flymero.mifimanager

import com.flymero.mifimanager.data.api.*
import java.io.IOException
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class RouterResponseTest {
    private val auth = DigestAuthInterceptor().apply { updateCredentials("test-user", "test-password") }

    private fun request(body: String, code: Int = 200, file: String = "json_wlan_info",
        beforeResponse: () -> Unit = {}): Response {
        val client = OkHttpClient.Builder()
            .addInterceptor(RouterResponseInterceptor(auth))
            .addInterceptor { chain ->
                beforeResponse()
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(code).message("fixture").body(body.toResponseBody()).build()
            }.build()
        return client.newCall(Request.Builder()
            .url("http://192.168.1.1/xml_action.cgi?method=get&file=$file").build()).execute()
    }

    @Test fun businessAuthenticationFailureExpiresSessionEvenWithHttp200() {
        try {
            request("""{"result":"KICKOFF"}""")
            fail("Expected an authentication failure")
        } catch (_: RouterAuthenticationException) { }
        assertTrue(auth.sessionExpired.value)
        assertEquals("", auth.currentUsername())
    }

    @Test fun finalUnauthorizedHttpStatusExpiresSession() {
        try {
            request("unauthorized", 401)
            fail("Expected an authentication failure")
        } catch (_: RouterAuthenticationException) { }
        assertTrue(auth.sessionExpired.value)
    }

    @Test fun explicitLoggedOutStatusExpiresAnOtherwiseReadableSession() {
        assertTrue(auth.authenticated.value)
        try {
            request("""{"sys_mode":"17","run_seconds":"1","login_status":"0"}""", file = "json_status_info")
            fail("Expected the explicit logged-out status to expire the session")
        } catch (_: RouterAuthenticationException) { }
        assertFalse(auth.authenticated.value)
        assertTrue(auth.sessionExpired.value)
    }

    @Test fun lateLoggedOutStatusCannotInvalidateNewCredentials() {
        try {
            request("""{"login_status":"0"}""", file = "json_login_info", beforeResponse = {
                auth.updateCredentials("new-user", "new-password")
            })
            fail("The old read still fails")
        } catch (_: RouterAuthenticationException) { }
        assertTrue(auth.authenticated.value)
        assertEquals("new-user", auth.currentUsername())
    }

    @Test fun emptyConfigIsAReadFailureAndDoesNotExpireValidCredentials() {
        try {
            request("{}")
            fail("Expected a configuration failure")
        } catch (error: IOException) {
            assertFalse(error is RouterAuthenticationException)
        }
        assertFalse(auth.sessionExpired.value)
        assertEquals("test-user", auth.currentUsername())
    }

    @Test fun emptyListsAndEmptySmsTerminalResponseRemainValid() {
        request("""{"client_list":[],"known_devices_list":[]}""", file = "json_device_management_info").use {
            assertTrue(it.isSuccessful)
        }
        request("""{"pdp_context_list":[]}""", file = "json_wan_pdp_context_info").use {
            assertTrue(it.isSuccessful)
        }
        request("{}", file = "json_sms_auth_get_terminal_list").use { assertTrue(it.isSuccessful) }
    }

    @Test fun nullOrWrongTypeConfigurationDoesNotBecomeAnEmptyList() {
        assertFalse(RouterProtocol.hasExpectedReadFields("json_device_management_info", """{"client_list":null,"known_devices_list":[]}"""))
        assertFalse(RouterProtocol.hasExpectedReadFields("json_wan_pdp_context_info", """{"pdp_context_list":{}}"""))
        assertFalse(RouterProtocol.hasExpectedReadFields("json_wlan_info", "[]"))
        assertFalse(RouterProtocol.hasExpectedReadFields("json_device_management_info", """{"client_list":[null],"known_devices_list":[]}"""))
        assertFalse(RouterProtocol.hasExpectedReadFields("json_wan_pdp_context_info", """{"pdp_context_list":[42]}"""))
    }

    @Test fun lateFailureOfPreviousSessionCannotLogOutNewSession() {
        try {
            request("""{"error":"UNAUTHORIZED"}""", beforeResponse = { auth.updateCredentials("new-user", "new-password") })
            fail("The old request must still fail")
        } catch (_: RouterAuthenticationException) { }
        assertEquals("new-user", auth.currentUsername())
        assertFalse(auth.sessionExpired.value)
    }

    @Test fun authenticationFailureIsNeverClassifiedAsAnUncertainWrite() {
        assertFalse(isUncertainWriteFailure(RouterAuthenticationException()))
        assertTrue(isUncertainWriteFailure(java.net.SocketTimeoutException()))
        assertFalse(isUncertainWriteFailure(java.net.ConnectException()))
    }
    @Test fun rebootAuthRejectionRetainsSessionButStillFailsTheRead() {
        val token = auth.beginRebootRecovery()
        assertNotNull(token)
        try { request("KICKOFF"); fail("Read must not be accepted") }
        catch (_: RouterAuthenticationException) { }
        assertTrue(auth.authenticated.value)
        assertFalse(auth.sessionExpired.value)
        assertNotNull(auth.rebootRecoveryCredentials())
        auth.endRebootRecovery(token)
        assertNull(auth.rebootRecoveryCredentials())
    }

    @Test fun endingRebootGuardRestoresStrictExpiry() {
        val token = auth.beginRebootRecovery()
        auth.endRebootRecovery(token)
        try { request("KICKOFF"); fail("Must expire outside reboot") }
        catch (_: RouterAuthenticationException) { }
        assertTrue(auth.sessionExpired.value)
    }

    @Test fun repeatedRebootRecoveryCannotMaskPersistentAuthFailure() {
        auth.beginRebootRecovery()
        repeat(3) {
            auth.handleAuthenticationFailure(auth.sessionVersion())
            val credentials = requireNotNull(auth.rebootRecoveryCredentials())
            assertEquals("RecoveryCredentials(redacted)", credentials.toString())
            assertTrue(auth.completeRebootRecovery(credentials, "realm", "nonce-$it", "auth"))
        }
        auth.handleAuthenticationFailure(auth.sessionVersion())
        assertTrue(auth.sessionExpired.value)
        assertFalse(auth.authenticated.value)
    }

    @Test fun successfulRecoveryRejectsOldResponsesAndLogoutInvalidatesRecoveryToken() {
        val token = auth.beginRebootRecovery()
        val oldVersion = auth.sessionVersion()
        auth.handleAuthenticationFailure(oldVersion)
        val credentials = requireNotNull(auth.rebootRecoveryCredentials())
        assertTrue(auth.completeRebootRecovery(credentials, "realm", "fresh", "auth"))
        auth.handleAuthenticationFailure(oldVersion)
        assertTrue(auth.authenticated.value)
        auth.clearCredentials()
        assertFalse(auth.completeRebootRecovery(credentials, "realm", "late", "auth"))
        auth.endRebootRecovery(token)
        assertNull(auth.rebootRecoveryCredentials())
    }

    @Test fun rebootHttpUnauthorizedDoesNotLogOutBeforeRecovery() {
        auth.beginRebootRecovery()
        try { request("UNAUTHORIZED", 401); fail("Unauthorized read still fails") }
        catch (_: RouterAuthenticationException) { }
        assertTrue(auth.authenticated.value)
        assertFalse(auth.sessionExpired.value)
        assertNotNull(auth.rebootRecoveryCredentials())
    }

    @Test fun unauthenticatedSessionCannotOpenARebootRecoveryGuard() {
        auth.clearCredentials()
        assertNull(auth.beginRebootRecovery())
        assertNull(auth.rebootRecoveryCredentials())
    }

}
