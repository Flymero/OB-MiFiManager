package com.flymero.mifimanager

import com.flymero.mifimanager.data.model.DhcpInfo
import com.flymero.mifimanager.data.model.FixedIpEntry
import com.flymero.mifimanager.data.model.MacFilterEntry
import com.flymero.mifimanager.data.model.WlanMacFiltersInfo
import com.flymero.mifimanager.ui.device.*
import org.junit.Assert.*
import org.junit.Test

class NetworkSettingsPresentationTest {
    private val dhcp = DhcpInfo(status = "1", ip = "10.0.0.1", mask = "255.255.255.0", start = "10.0.0.10", end = "10.0.0.200", leaseTime = "5400")
    private val filters = WlanMacFiltersInfo(enable = "1", mode = "2", currentDeviceMac = "02:00:00:00:00:01",
        denyList = listOf(MacFilterEntry(mac = "02:00:00:00:00:02"), MacFilterEntry(mac = "02:00:00:00:00:03")))

    @Test fun localCardShowsCompactSummaryOnly() {
        val summary = localNetworkSummary(dhcp.copy(fixedIpList = listOf(FixedIpEntry("02:00:00:00:00:02", "10.0.0.20"))), true)
        assertEquals("10.0.0.1", summary.address)
        assertEquals("已启用", summary.dhcp)
        assertEquals("自动", summary.dns)
        assertEquals("1 条", summary.bindings)
    }
    @Test fun failedReadNeverLooksLikeAnEmptyListOrAutomaticDns() {
        val summary = localNetworkSummary(dhcp, false)
        assertEquals("--", summary.address)
        assertEquals("未读取", summary.dhcp)
        assertEquals("未读取", summary.dns)
        assertEquals("未读取", summary.bindings)
    }
    @Test fun emptyReadSuccessfulListCanShowZero() {
        assertEquals("0 条", localNetworkSummary(dhcp, true).bindings)
    }
    @Test fun customDnsAndDisabledDhcpAreExplicit() {
        val summary = localNetworkSummary(dhcp.copy(status = "0", dnsEnable = "1"), true)
        assertEquals("已关闭", summary.dhcp)
        assertEquals("自定义", summary.dns)
    }
    @Test fun unknownStatusesAreNotDisplayedAsDisabledOrAutomatic() {
        val summary = localNetworkSummary(dhcp.copy(status = "?", dnsEnable = "?"), true)
        assertEquals("未知", summary.dhcp)
        assertEquals("未知", summary.dns)
    }
    @Test fun leaseDurationsDoNotTruncateToZeroHours() {
        assertEquals("15 分钟", dhcpLeaseLabel("900"))
        assertEquals("1 小时 30 分钟", dhcpLeaseLabel("5400"))
        assertEquals("1 小时", dhcpLeaseLabel("3600"))
        assertEquals("1 分钟 1 秒", dhcpLeaseLabel("61"))
        assertEquals("1 秒", dhcpLeaseLabel("1"))
        for (value in listOf("", "bad", "0", "-10")) assertEquals("--", dhcpLeaseLabel(value))
    }
    @Test fun staticIpEditorUsesTheActualSubnetNotAHardcodedAddress() {
        assertEquals("10.0.0.", staticIpDraftPrefix(dhcp))
        assertEquals("", staticIpDraftPrefix(dhcp.copy(start = "invalid")))
    }
    @Test fun automaticDnsCanIgnoreStaleDnsAddressesWhenCheckingForChanges() {
        val draft = DnsDraft(false, "invalid", "invalid")
        assertNull(draft.validationError())
        assertTrue(draft.matches(dhcp))
        assertFalse(draft.matches(dhcp.copy(dnsEnable = "1")))
    }
    @Test fun customDnsRequiresFirstAddressButAllowsOptionalSecond() {
        assertNotNull(DnsDraft(true, "", "").validationError())
        assertNull(DnsDraft(true, "1.1.1.1", "").validationError())
        assertNotNull(DnsDraft(true, "1.1.1.1", "999.1.1.1").validationError())
        assertNotNull(DnsDraft(true, "0.0.0.0", "").validationError())
    }
    @Test fun dnsDraftMatchingUsesModeAndBothTrimmedAddresses() {
        val info = dhcp.copy(dnsEnable = "1", dns1 = "1.1.1.1", dns2 = "8.8.8.8")
        assertTrue(DnsDraft(true, " 1.1.1.1 ", "8.8.8.8").matches(info))
        assertFalse(DnsDraft(true, "1.1.1.1", "").matches(info))
        assertFalse(DnsDraft(false, "1.1.1.1", "8.8.8.8").matches(info))
    }
    @Test fun modifyingDraftDoesNotChangeRouterConfiguration() {
        val draft = DnsDraft.from(dhcp).copy(custom = true, first = "1.1.1.1")
        assertEquals("0", dhcp.dnsEnable)
        assertEquals("", dhcp.dns1)
        assertFalse(draft.matches(dhcp))
    }
    @Test fun blacklistEnabledSummaryUsesSavedCount() {
        val summary = blacklistSummary(filters, true, false)
        assertEquals("已启用 · 已保存 2 条", summary.status)
        assertTrue(summary.checked)
        assertTrue(summary.canToggle)
    }
    @Test fun disabledBlacklistRetainsListAndExplainsItIsInactive() {
        val summary = blacklistSummary(filters.copy(enable = "0"), true, false)
        assertEquals("已关闭 · 已保存 2 条，暂不生效", summary.status)
        assertFalse(summary.checked)
        assertTrue(summary.canToggle)
    }
    @Test fun whiteListIsNeverMisrepresentedAsAnOffBlacklist() {
        val summary = blacklistSummary(filters.copy(mode = "1"), true, false)
        assertEquals("设备当前为白名单模式", summary.status)
        assertFalse(summary.checked)
        assertFalse(summary.canToggle)
    }
    @Test fun failedBlacklistReadNeverShowsSavedZeroOrEnablesSwitch() {
        val summary = blacklistSummary(WlanMacFiltersInfo(), false, false)
        assertEquals("配置未读取，请刷新", summary.status)
        assertFalse(summary.checked)
        assertFalse(summary.canToggle)
    }
    @Test fun syncingKeepsConfirmedSwitchStateAndDisablesNewChanges() {
        val summary = blacklistSummary(filters, true, true)
        assertEquals("正在同步…", summary.status)
        assertTrue(summary.checked)
        assertFalse(summary.canToggle)
    }
    @Test fun unknownModeAndEnableCannotBeToggled() {
        assertEquals("过滤模式未知，请刷新", blacklistSummary(filters.copy(mode = "?"), true, false).status)
        assertFalse(blacklistSummary(filters.copy(mode = "?"), true, false).canToggle)
        assertEquals("启用状态未知，请刷新", blacklistSummary(filters.copy(enable = "?"), true, false).status)
        assertFalse(blacklistSummary(filters.copy(enable = "?"), true, false).canToggle)
    }
    @Test fun blacklistCannotAddCurrentDeviceUsingDifferentMacFormatting() {
        assertEquals("不能将当前管理设备加入黑名单", blacklistMacError(filters, "02-00-00-00-00-01"))
        assertEquals("该 MAC 已在黑名单中", blacklistMacError(filters, " 02-00-00-00-00-02 "))
    }
    @Test fun blacklistRejectsUnknownIdentityAndMalformedAddresses() {
        assertEquals("请输入有效的 MAC 地址", blacklistMacError(filters, "bad"))
        assertEquals("无法识别当前管理设备，请刷新后添加", blacklistMacError(filters.copy(currentDeviceMac = ""), "02:00:00:00:00:04"))
        assertEquals("无法识别当前管理设备，请刷新后添加", blacklistMacError(filters.copy(currentDeviceMac = "bad"), "02:00:00:00:00:04"))
        assertNull(blacklistMacError(filters, "02:00:00:00:00:04"))
    }
    @Test fun removalResolvesCurrentIndexByMacIdentityAfterReordering() {
        assertEquals(1, blacklistEntryIndex(filters, "02-00-00-00-00-03"))
        assertEquals(0, blacklistEntryIndex(filters.copy(denyList = filters.denyList.reversed()), "02:00:00:00:00:03"))
        assertEquals(-1, blacklistEntryIndex(filters, "02:00:00:00:00:FF"))
    }
}
