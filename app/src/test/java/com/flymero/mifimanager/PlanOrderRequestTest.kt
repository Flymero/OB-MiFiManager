@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
package com.flymero.mifimanager

import android.content.ContextWrapper
import android.content.SharedPreferences
import com.flymero.mifimanager.data.api.DigestAuthInterceptor
import com.flymero.mifimanager.data.api.MiFiApi
import com.flymero.mifimanager.data.api.RouterResponseInterceptor
import com.flymero.mifimanager.data.local.DataStoreHelper
import com.flymero.mifimanager.data.repository.MiFiRepository
import com.flymero.mifimanager.data.repository.PlanRequestSigning
import com.google.gson.JsonParser
import java.lang.reflect.Proxy
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.*
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class PlanOrderRequestTest {
    private val dispatcher = StandardTestDispatcher()
    private val repositories = mutableListOf<MiFiRepository>()
    private val clients = mutableListOf<OkHttpClient>()

    @Before fun setup() { Dispatchers.setMain(dispatcher) }
    @After fun cleanup() {
        repositories.forEach { it.sessionScope.cancel() }
        clients.forEach { it.dispatcher.executorService.shutdownNow() }
        Dispatchers.resetMain()
    }

    @Test fun signatureMatchesPublicWebClientVector() {
        val params = PlanRequestSigning.orderParameters("test-device-001", 1735689600123, "00112233445546778899aabbccddeeff")
        assertEquals("B0A5EF2D3154346AC965F5CA170A1EE3", params["sign"])
        assertEquals(1735689600123L, params["time"])
    }

    @Test fun eachQueryGetsANewNonceEvenWithinTheSameMillisecond() {
        val first = PlanRequestSigning.orderParameters("test-device-001", 1735689600123)
        val second = PlanRequestSigning.orderParameters("test-device-001", 1735689600123)
        assertNotEquals(first["nonce"], second["nonce"])
        assertNotEquals(first["sign"], second["sign"])
        assertTrue((first["nonce"] as String).matches(Regex("[a-f0-9]{32}")))
        assertTrue((first["sign"] as String).matches(Regex("[A-F0-9]{32}")))
    }

    @Test fun allProvidersUseTheirOwnOrderEndpointAndPreserveSignatureAcrossRedirects() = runTest(dispatcher) {
        val providers = listOf(
            Triple("xuanxiao", "gdey.ruijiadashop.cn", "dwtu.ruijiadashop.cn"),
            Triple("shengtonglong", "pddwifi.gzkpiot.com", "pddwifi.gzkpiot.com"),
            Triple("jingle", "cxhy.hengheiot.com", "wasqw.hengheiot.com")
        )
        for ((key, origin, destination) in providers) {
            val requests = CopyOnWriteArrayList<Request>()
            val bodies = CopyOnWriteArrayList<String>()
            val fixture = repository { request ->
                requests += request
                val body = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
                bodies += body
                assertEquals("POST", request.method)
                assertEquals("/api/order/orderList", request.url.encodedPath)
                assertEquals("application/json", request.header("Accept"))
                assertNull(request.header("Authorization")) // Router Digest credentials stay local.
                assertSigned(body, "test-device-001")
                if (request.url.host == origin && origin != destination) {
                    response(request, "", 301).newBuilder()
                        .header("Location", "http://$destination/api/order/orderList").build()
                } else {
                    assertEquals(destination, request.url.host)
                    response(request, """{"code":1,"data":[{"order_no":"test-order-1","show_name":"Test plan","amount":"12.00","state":"1"}]}""")
                }
            }
            fixture.saveProvider("test-device-001", key)
            val result = fixture.repo.getOrderList().getOrThrow()
            assertTrue(result.isSuccess)
            assertEquals("test-order-1", result.data!!.single().orderNo)
            assertEquals(listOf(origin, destination).distinct(), requests.map { it.url.host })
            assertEquals(1, bodies.distinct().size)
            fixture.repo.getOrderList().getOrThrow()
            assertEquals(2, bodies.distinct().size) // Each new query signs anew, but redirects retain its body.
        }
    }

    @Test fun discoveryCanSwitchProvidersAndOrdersFollowTheNewQueryIdentity() = runTest(dispatcher) {
        val requests = CopyOnWriteArrayList<Request>()
        val fixture = repository { request ->
            requests += request
            val body = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
            val lookup = JsonParser.parseString(body).asJsonObject["dev_no"].asString
            val expected = when (lookup) {
                "test-device-001" -> "pddwifi.gzkpiot.com"
                "test-device-002" -> "cxhy.hengheiot.com"
                else -> error("Unexpected synthetic identity")
            }
            if (request.url.encodedPath.endsWith("loginCard")) {
                response(request, if (request.url.host == expected) """{"code":1,"data":{"packageName":"Test plan"}}""" else """{"code":0,"msg":"not found"}""")
            } else {
                assertEquals(expected, request.url.host)
                assertSigned(body, lookup)
                response(request, """{"code":1,"data":[]}""")
            }
        }
        assertTrue(fixture.repo.getPlanInfo().getOrThrow().isSuccess)
        assertTrue(fixture.repo.getOrderList().getOrThrow().isSuccess)
        fixture.data.saveCredentials("test-user", "test-password", "test-device-002")
        assertTrue(fixture.repo.getPlanInfo().getOrThrow().isSuccess)
        assertTrue(fixture.repo.getOrderList().getOrThrow().isSuccess)
        assertEquals(listOf("pddwifi.gzkpiot.com", "cxhy.hengheiot.com"),
            requests.filter { it.url.encodedPath.endsWith("orderList") }.map { it.url.host })
    }

    @Test fun externalOrderRejectionDoesNotExpireRouterSessionOrTryAnotherProvider() = runTest(dispatcher) {
        val requests = CopyOnWriteArrayList<Request>()
        val fixture = repository { request ->
            requests += request
            response(request, """{"code":401,"msg":"retry","data":null}""", 401)
        }
        fixture.saveProvider("test-device-001", "jingle")
        assertTrue(fixture.repo.getOrderList().isFailure)
        assertFalse(fixture.repo.sessionExpired.value)
        assertTrue(fixture.repo.authenticated.value)
        assertEquals(listOf("cxhy.hengheiot.com"), requests.map { it.url.host })
    }

    @Test fun legacyUrlWithoutANumberBindingCannotRouteOrders() = runTest(dispatcher) {
        val fixture = repository { error("An unverified legacy URL must not trigger an order request") }
        fixture.prefs.edit().putString("plan_api_url", "http://gdey.ruijiadashop.cn/api/card/loginCard").apply()
        assertFalse(fixture.repo.getOrderList().getOrThrow().isSuccess)
    }

    @Test fun changedNumberCannotUsePreviousProvidersOrdersBeforeDiscovery() = runTest(dispatcher) {
        var requests = 0
        val fixture = repository { request ->
            requests++
            response(request, """{"code":1,"data":[]}""")
        }
        fixture.saveProvider("test-device-001", "jingle")
        assertTrue(fixture.repo.getOrderList().getOrThrow().isSuccess)
        fixture.data.saveRechargeNo("test-device-002")
        assertFalse(fixture.repo.getOrderList().getOrThrow().isSuccess)
        assertEquals(1, requests)
        assertNull(fixture.prefs.getString("plan_provider_key", null))
    }

    @Test fun discoveryRejectsEmptyDataAndMismatchedEchoedNumber() = runTest(dispatcher) {
        val hosts = CopyOnWriteArrayList<String>()
        val fixture = repository { request ->
            hosts += request.url.host
            if (request.url.encodedPath.endsWith("orderList")) {
                response(request, """{"code":1,"data":[]}""")
            } else response(request, when (request.url.host) {
                "gdey.ruijiadashop.cn" -> """{"code":1,"data":null}"""
                "pddwifi.gzkpiot.com" -> """{"code":1,"data":{"equipment":{"dev_no":"different-device"}}}"""
                else -> """{"code":1,"data":{"equipment":{"dev_no":"test-device-001"}}}"""
            })
        }
        assertTrue(fixture.repo.getPlanInfo().getOrThrow().isSuccess)
        assertEquals("jingle", fixture.prefs.getString("plan_provider_key", null))
        assertTrue(fixture.repo.getOrderList().getOrThrow().isSuccess)
        assertEquals(listOf("gdey.ruijiadashop.cn", "pddwifi.gzkpiot.com", "cxhy.hengheiot.com", "cxhy.hengheiot.com"), hosts)
    }

    @Test fun latePlanReplyCannotSaveProviderAfterNumberChanges() = runTest(dispatcher) {
        lateinit var fixture: Fixture
        fixture = repository { request ->
            fixture.data.saveRechargeNo("test-device-002")
            response(request, """{"code":1,"data":{"equipment":{"dev_no":"test-device-001"}}}""")
        }
        val failure = runCatching { fixture.repo.getPlanInfo() }.exceptionOrNull()
        assertTrue(failure is kotlinx.coroutines.CancellationException)
        assertNull(fixture.prefs.getString("plan_provider_key", null))
        assertNull(fixture.repo.planState.value.info)
        assertFalse(fixture.repo.planState.value.refreshing)
    }

    @Test fun lateOrderReplyIsDiscardedAfterNumberChanges() = runTest(dispatcher) {
        lateinit var fixture: Fixture
        fixture = repository { request ->
            fixture.data.saveRechargeNo("test-device-002")
            response(request, """{"code":1,"data":[{"order_no":"old-order"}]}""")
        }
        fixture.saveProvider("test-device-001", "jingle")
        assertTrue(runCatching { fixture.repo.getOrderList() }.exceptionOrNull() is kotlinx.coroutines.CancellationException)
    }

    private fun assertSigned(body: String, expectedLookup: String) {
        val json = JsonParser.parseString(body).asJsonObject
        assertEquals(expectedLookup, json["dev_no"].asString)
        val timestamp = json["time"].asLong
        assertTrue(kotlin.math.abs(System.currentTimeMillis() - timestamp) < 10_000)
        val nonce = json["nonce"].asString
        assertTrue(nonce.matches(Regex("[a-f0-9]{32}")))
        val expected = MessageDigest.getInstance("MD5")
            .digest((expectedLookup + timestamp + nonce + "ttu260915sslpJSk").toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02X".format(it) }
        assertEquals(expected, json["sign"].asString)
    }

    private data class Fixture(val repo: MiFiRepository, val data: DataStoreHelper, val prefs: SharedPreferences) {
        fun saveProvider(lookup: String, key: String) {
            prefs.edit().putString("plan_provider_recharge_no", lookup).putString("plan_provider_key", key).apply()
        }
    }

    private fun repository(transport: (Request) -> Response): Fixture {
        val values = mutableMapOf<String, Any>()
        val editor = Proxy.newProxyInstance(SharedPreferences.Editor::class.java.classLoader,
            arrayOf(SharedPreferences.Editor::class.java)) { proxy, method, args ->
            when (method.name) {
                "putString", "putBoolean" -> { values[args!![0] as String] = args[1]; proxy }
                "remove" -> { values.remove(args!![0]); proxy }
                "apply" -> null
                "commit" -> true
                else -> proxy
            }
        } as SharedPreferences.Editor
        val prefs = Proxy.newProxyInstance(SharedPreferences::class.java.classLoader,
            arrayOf(SharedPreferences::class.java)) { _, method, args ->
            when (method.name) {
                "edit" -> editor
                "getString", "getBoolean" -> values[args!![0]] ?: args[1]
                "contains" -> values.containsKey(args!![0])
                else -> null
            }
        } as SharedPreferences
        val context = object : ContextWrapper(null) {
            override fun getSharedPreferences(name: String?, mode: Int) = prefs
        }
        val data = DataStoreHelper(context, TestCredentialCipher())
        data.saveCredentials("test-user", "test-password", "test-device-001")
        val auth = DigestAuthInterceptor().apply { updateCredentials("router-user", "router-password"); updateNonce("realm", "nonce") }
        val client = OkHttpClient.Builder().addInterceptor(RouterResponseInterceptor(auth))
            .addInterceptor(auth).addInterceptor { transport(it.request()) }.build()
        clients += client
        val api = Proxy.newProxyInstance(MiFiApi::class.java.classLoader, arrayOf(MiFiApi::class.java)) { _, _, _ ->
            error("Order tests must not call router APIs")
        } as MiFiApi
        val repo = MiFiRepository(api, auth, client, data)
        repositories += repo
        return Fixture(repo, data, prefs)
    }

    private fun response(request: Request, body: String, code: Int = 200): Response =
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("synthetic")
            .body(body.toResponseBody()).build()
}
