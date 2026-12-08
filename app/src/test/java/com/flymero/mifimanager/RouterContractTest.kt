package com.flymero.mifimanager

import com.flymero.mifimanager.data.api.*
import com.flymero.mifimanager.data.model.*
import com.google.gson.Gson
import java.io.IOException
import java.net.ConnectException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class RouterContractTest {
    private val gson = Gson()

    @Test fun engineeringSnapshotUsesFirmwareOffsetsAndScore() {
        val info = gson.fromJson("""{"sys_mode":"17","lte":{"rsrp":"73","rsrq":"20","rssi":"71","sinr":"35","mnc":"0","lenOfMnc":"2"}}""", EngineeringInfo::class.java)
        val lte = info.lte!!
        assertEquals(-68.0, lte.rsrpDbm()!!, 0.0)
        assertEquals(-10.0, lte.rsrqDb()!!, 0.0)
        assertEquals(-57.0, lte.rssiDbm()!!, 0.0)
        assertEquals(95, lte.signalScore())
        assertEquals("00", lte.formattedMnc())
        assertEquals("-69", StatusInfo(rssi = "-69").rssi)
    }

    @Test fun halfDecibelsAndUnavailableMeasurementsArePreserved() {
        assertEquals("-9.5 dB", LteInfo(rsrq = "21").rsrqDb().withRouterUnit("dB"))
        for (missing in listOf("", "NA", "255", "-1", "not a number")) {
            assertNull(LteInfo(rsrp = missing, rsrq = "20", sinr = "35").signalScore())
        }
        assertEquals("--", LteInfo().rsrpDbm().withRouterUnit("dBm"))
    }

    @Test fun namesDecodeContiguousAndSeparatedUtf16WithoutDestroyingPlainText() {
        assertEquals("Test", ClientDevice(name = "0054006500730074").decodedName())
        assertEquals("测试", ClientDevice(name = "6d4b8bd5").decodedName())
        assertEquals("Test", ConnectedDevice(name = "0054  0065  0073  0074").decodedName())
        assertEquals("😀", decodeRouterText("d83dde00"))
        assertEquals("Laptop-1", decodeRouterText("Laptop-1"))
        assertEquals("0054x", decodeRouterText("0054x"))
        assertEquals("test-mac", ClientDevice(name = "", mac = "test-mac").decodedName())
    }

    @Test fun firmwareSpacePaddingPreservesEveryCharacterBoundary() {
        // Same representation as live client_list.n and known_devices_list.name.
        val wireName = "  54  65  73  74"
        assertEquals("Test", ClientDevice(name = wireName).decodedName())
        assertEquals("Test", ConnectedDevice(name = wireName).decodedName())
        assertEquals("T", decodeRouterText("  54"))
        assertEquals("A测B试", decodeRouterText("  416d4b  428bd5"))
        assertEquals("A B", decodeRouterText("  41  20  42"))
        assertEquals("Test", decodeRouterText("0054  0065  0073  0074"))
        assertEquals("not hex", decodeRouterText("not hex"))
        assertEquals("  54x".trim(), decodeRouterText("  54x"))
    }

    @Test fun smsSuccessContractDoesNotAffectPlanSuccessContract() {
        assertTrue(SmsAuthResult(code = 0).isSuccess)
        assertFalse(SmsAuthResult(code = 1).isSuccess)
        assertFalse(SmsAuthResult().isSuccess)
        assertTrue(PlanLoginResponse(code = 1).isSuccess)
    }

    @Test fun networkEnumsAndCapabilitiesMatchThisFirmware() {
        assertEquals("3G", StatusInfo(sysMode = "5").networkType())
        assertEquals("3G", StatusInfo(sysMode = "15").networkType())
        assertEquals("LTE", StatusInfo(sysMode = "17").networkType())
        assertEquals(setOf("2", "3", "5"), WanInfo(nwModeDefault = "3").supportedNetworkModes())
        assertEquals(8, WanInfo(nwModeDefault = "1").supportedNetworkModes().size)
        assertTrue(WanInfo().supportedNetworkModes().isEmpty())
    }

    @Test fun activePdpSelectionIgnoresInactiveFirstEntry() {
        val offline = PdpContext(success = "0", isDefault = "1", ipv4 = "NA")
        val secondary = PdpContext(success = "1", isDefault = "0", ruleName = "secondary")
        val active = PdpContext(success = "1", isDefault = "1", ruleName = "default")
        assertEquals(active, WanPdpContextInfo(pdpList = listOf(offline, secondary, active)).activeContext())
        assertNull(WanPdpContextInfo(pdpList = listOf(offline)).activeContext())
        assertNull(WanPdpContextInfo().activeContext())
    }

    @Test fun clientLimitComesFromDeviceAndRejectsMissingCapability() {
        val wlan = WlanInfo(initialMaxClients = "10")
        assertNull(RouterValidation.maxClientsError(wlan, "10"))
        for (value in listOf("", "0", "11", "99", "-1", "1.5")) assertNotNull(RouterValidation.maxClientsError(wlan, value))
        assertNotNull(RouterValidation.maxClientsError(WlanInfo(), "10"))
    }

    @Test fun staticBindingsValidatePoolSubnetGatewayAndDuplicates() {
        val dhcp = DhcpInfo(ip = "192.168.1.1", mask = "255.255.255.0", start = "192.168.1.100", end = "192.168.1.200")
        val mac = "02:00:00:00:00:01"
        assertNull(RouterValidation.staticIpError(dhcp, mac, "192.168.1.100"))
        for (ip in listOf("192.168.1.", "999.999.999.999", "192.168.2.100", "192.168.1.1", "192.168.1.99", "192.168.1.255"))
            assertNotNull(ip, RouterValidation.staticIpError(dhcp, mac, ip))
        assertNotNull(RouterValidation.staticIpError(dhcp.copy(fixedIpList = listOf(FixedIpEntry(mac, "192.168.1.101"))), mac, "192.168.1.100"))
        assertNotNull(RouterValidation.staticIpError(dhcp.copy(fixedIpList = listOf(FixedIpEntry("02:00:00:00:00:02", "192.168.1.100"))), mac, "192.168.1.100"))
        assertNotNull(RouterValidation.staticIpError(DhcpInfo(), mac, "192.168.1.100"))
    }

    @Test fun dnsValidationAcceptsOptionalSecondaryAndRejectsInvalidAddresses() {
        assertNull(RouterValidation.dnsError(true, "1.1.1.1", ""))
        assertNull(RouterValidation.dnsError(false, "", ""))
        for (ip in listOf("", "1.1.1.", "256.1.1.1", "0.0.0.0", "224.0.0.1")) assertNotNull(RouterValidation.dnsError(true, ip, ""))
        assertNotNull(RouterValidation.dnsError(true, "1.1.1.1", "bad"))
    }

    @Test fun wifiValidationPreservesExistingKeysAndRejectsInvalidChanges() {
        val security = WlanSecurityInfo(mode = "Mixed", mixed = WpaConfig(key = "existing-password"), wep = WepConfig(key1 = "abcde"))
        assertNull(RouterValidation.wifiSecurityError(security, "Test", "existing-password", "Mixed"))
        assertNull(RouterValidation.wifiSecurityError(security, "Test", "newpass123", "Mixed"))
        assertNotNull(RouterValidation.wifiSecurityError(security, "", "newpass123", "Mixed"))
        assertNotNull(RouterValidation.wifiSecurityError(security, "Test", "short", "Mixed"))
        assertNotNull(RouterValidation.wifiSecurityError(security, "Test", "newpass123", "WPA3-SAE"))
        assertEquals("abcde", security.copy(mode = "WEP").currentKey())
    }

    @Test fun loginRequiresBusinessSuccessAndSpecialCharactersMatchEncodeURIComponent() {
        assertTrue(RouterProtocol.loginSucceeded(200, "HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nServer: test\r\n"))
        assertFalse(RouterProtocol.loginSucceeded(200, "HTTP/1.1 401 Unauthorized"))
        assertFalse(RouterProtocol.loginSucceeded(200, "<html>Login</html>"))
        assertFalse(RouterProtocol.loginSucceeded(401, "200 OK"))
        assertEquals("a%20b%2B%26%23%3A!~*'()", RouterProtocol.encodeCredential("a b+&#:!~*'()"))
    }

    @Test fun authenticationErrorsAreRecognizedWithoutMatchingADeviceName() {
        assertTrue(RouterProtocol.isAuthenticationFailure("{\"result\":\"UNAUTHORIZED\"}"))
        assertTrue(RouterProtocol.isAuthenticationFailure("{\"error\":\"KICKOFF\"}"))
        assertFalse(RouterProtocol.isAuthenticationFailure("{\"name\":\"UNAUTHORIZED\"}"))
        assertFalse(RouterProtocol.isAuthenticationFailure("{}"))
    }

    @Test fun connectionErrorsDoNotClaimSuccess() {
        assertEquals("无法连接路由器", operationFailureMessage(ConnectException(), "重启"))
        assertEquals("重启结果未知，请刷新查看", operationFailureMessage(IOException(), "重启"))
    }

    @Test fun cancellationIsNotSwallowed() = runTest {
        try {
            routerCall<Unit> { throw CancellationException("cancelled") }
            fail("Cancellation must propagate")
        } catch (_: CancellationException) { }
    }
}
