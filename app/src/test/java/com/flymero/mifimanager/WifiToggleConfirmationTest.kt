package com.flymero.mifimanager

import com.flymero.mifimanager.data.model.WlanInfo
import com.flymero.mifimanager.data.model.WlanSecurityInfo
import com.flymero.mifimanager.data.model.WpaConfig
import com.flymero.mifimanager.ui.wifi.*
import org.junit.Assert.*
import org.junit.Test

class WifiToggleConfirmationTest {
    private val wifiOff = WifiToggleIntent(WifiToggleControl.WifiPower, checked = false)
    private val wifiOn = WifiToggleIntent(WifiToggleControl.WifiPower, checked = true)
    private val hideSsid = WifiToggleIntent(WifiToggleControl.HiddenSsid, checked = true)
    private val revealSsid = WifiToggleIntent(WifiToggleControl.HiddenSsid, checked = false)
    private val security = WlanSecurityInfo(
        ssid = "004d006900460069", ssidBcast = "1", mode = "Mixed",
        mixed = WpaConfig(key = "synthetic")
    )
    private val wlan = WlanInfo(wlanEnable = "1")
    private fun editor() = WifiEditorPresentation.from(security, wlan, true, true)

    @Test fun turningWifiOffRequiresConfirmation() {
        assertEquals(WifiToggleDecision.Confirm(wifiOff), decideWifiToggle(wifiOff, current = true, enabled = true))
    }

    @Test fun turningWifiOnAppliesImmediately() {
        assertEquals(WifiToggleDecision.Apply(wifiOn), decideWifiToggle(wifiOn, current = false, enabled = true))
    }

    @Test fun hidingSsidRequiresConfirmation() {
        assertEquals(WifiToggleDecision.Confirm(hideSsid), decideWifiToggle(hideSsid, current = false, enabled = true))
    }

    @Test fun revealingSsidAppliesImmediately() {
        assertEquals(WifiToggleDecision.Apply(revealSsid), decideWifiToggle(revealSsid, current = true, enabled = true))
    }

    @Test fun unchangedOrDisabledRequestsNeverOpenDialogsOrApplyChanges() {
        listOf(wifiOff, wifiOn, hideSsid, revealSsid).forEach { intent ->
            assertEquals(WifiToggleDecision.Ignore, decideWifiToggle(intent, current = intent.checked, enabled = true))
            listOf(false, true).forEach { current ->
                assertEquals(WifiToggleDecision.Ignore, decideWifiToggle(intent, current, enabled = false))
            }
        }
    }

    @Test fun requestingOrCancellingWifiOffDoesNotRecordSwitchMotionOrChangeCheckedState() {
        val initial = WifiSwitchPresentation(checked = true, ready = true)
        var presentation = initial
        val decision = decideWifiToggle(wifiOff, initial.checked, enabled = true)
        if (decision is WifiToggleDecision.Apply) presentation = presentation.request(decision.intent.checked)
        assertEquals(initial, presentation)
        resolveWifiToggleConfirmation(wifiOff, confirmed = false, current = presentation.checked, enabled = true)
            ?.let { presentation = presentation.request(it.checked) }
        assertEquals(initial, presentation)
        assertTrue(presentation.checked)
        assertNull(presentation.userTarget)
    }

    @Test fun acceptedWifiOffRetainsUserMotionUntilItsReadbackWithoutAnimatingOtherReads() {
        val initial = WifiSwitchPresentation(checked = true, ready = true)
        val accepted = resolveWifiToggleConfirmation(wifiOff, confirmed = true, current = true, enabled = true)!!
        val requested = initial.request(accepted.checked)
        assertTrue(requested.checked) // No optimistic disconnect before the router acknowledges it.
        assertEquals(false, requested.userTarget)
        val saving = requested.sync(checked = true, ready = true, saving = true)
        val readback = saving.sync(checked = false, ready = true, saving = false)
        assertFalse(readback.checked)
        assertEquals(initial.readRevision, readback.readRevision)
        assertNull(readback.userTarget)
        assertEquals(1, readback.sync(checked = true, ready = true, saving = false).readRevision)
    }

    @Test fun requestingOrCancellingHiddenSsidLeavesTheDraftAndServerBaselineUnchanged() {
        val initial = editor()
        var draft = initial
        val decision = decideWifiToggle(hideSsid, current = !draft.security.broadcast, enabled = true)
        if (decision is WifiToggleDecision.Apply) draft = draft.withHiddenSsid(decision.intent.checked)
        assertEquals(initial, draft)
        resolveWifiToggleConfirmation(hideSsid, confirmed = false, current = !draft.security.broadcast, enabled = true)
            ?.let { draft = draft.withHiddenSsid(it.checked) }
        assertEquals(initial, draft)
    }

    @Test fun acceptedHiddenSsidOnlyChangesDraftAndPreservesOtherEditsAndAnimationIdentity() {
        val initial = editor().copy(
            security = editor().security.copy(ssid = "Unsaved name", password = "unsaved password"),
            wlan = editor().wlan.copy(maxClients = "12")
        )
        val accepted = resolveWifiToggleConfirmation(hideSsid, confirmed = true, current = false, enabled = true)!!
        val draft = initial.withHiddenSsid(accepted.checked)
        assertFalse(draft.security.broadcast)
        assertEquals(initial.security.copy(broadcast = false), draft.security)
        assertEquals(initial.wlan, draft.wlan)
        assertEquals(initial.securityBaseline, draft.securityBaseline)
        assertTrue(draft.securityBaseline.broadcast) // Save has not written to the server.
        assertEquals(initial.wlanBaseline, draft.wlanBaseline)
        assertEquals(initial.securityReadRevision, draft.securityReadRevision)
        assertEquals(initial.wlanReadRevision, draft.wlanReadRevision)
        assertEquals(draft, draft.sync(security, wlan, true, true))
    }

    @Test fun revealingSsidRetainsDraftAnimationAndStillNeedsExplicitSave() {
        val initial = editor().withHiddenSsid(true)
        val decision = decideWifiToggle(revealSsid, current = true, enabled = true) as WifiToggleDecision.Apply
        val draft = initial.withHiddenSsid(decision.intent.checked)
        assertTrue(draft.security.broadcast)
        assertEquals(initial.securityBaseline, draft.securityBaseline)
        assertEquals(initial.securityReadRevision, draft.securityReadRevision)
    }

    @Test fun cancellingEitherConfirmationNeverReturnsAnAction() {
        listOf(wifiOff, hideSsid).forEach { intent ->
            assertNull(resolveWifiToggleConfirmation(intent, confirmed = false, current = !intent.checked, enabled = true))
        }
    }

    @Test fun confirmationIsDiscardedIfReadinessOrAnotherOperationChangesDuringExit() {
        val ready = WifiState(isLoading = false, wlanReady = true, securityReady = true)
        val unavailableStates = listOf(
            ready.copy(isSaving = true), ready.copy(isRefreshing = true),
            ready.copy(wlanReady = false, securityReady = false)
        )
        unavailableStates.forEach { state ->
            assertNull(resolveWifiToggleConfirmation(wifiOff, confirmed = true, current = true, enabled = state.canEditWlan))
            assertNull(resolveWifiToggleConfirmation(hideSsid, confirmed = true, current = false, enabled = state.canEditSecurity))
        }
    }

    @Test fun staleConfirmationCannotRepeatAnAlreadyAppliedChange() {
        listOf(wifiOff, hideSsid).forEach { intent ->
            assertNull(resolveWifiToggleConfirmation(intent, confirmed = true, current = intent.checked, enabled = true))
        }
    }

    @Test fun safeDirectionsCannotBeDispatchedThroughTheConfirmationResolver() {
        listOf(wifiOn, revealSsid).forEach { intent ->
            assertNull(resolveWifiToggleConfirmation(intent, confirmed = true, current = !intent.checked, enabled = true))
        }
    }

    @Test fun copyMentionsExtraRecoveryActionsWithoutPhoneSpecificOrDestructiveWarnings() {
        listOf(wifiOff, hideSsid).forEach { intent ->
            assertTrue(intent.explanation.contains("您可能需要额外的操作"))
            listOf("手机", "无法连接", "危险", "不可恢复", "销毁").forEach { term ->
                assertFalse(intent.explanation.contains(term))
            }
        }
        assertTrue(hideSsid.explanation.contains("点击“保存设置”后生效"))
        assertEquals("继续关闭", wifiOff.confirmLabel)
        assertEquals("继续隐藏", hideSsid.confirmLabel)
    }
}
