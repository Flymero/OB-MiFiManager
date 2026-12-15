package com.flymero.mifimanager

import com.flymero.mifimanager.data.model.WlanInfo
import com.flymero.mifimanager.data.model.WlanSecurityInfo
import com.flymero.mifimanager.data.model.WpaConfig
import com.flymero.mifimanager.ui.wifi.*
import org.junit.Assert.*
import org.junit.Test

class WifiDraftPresentationTest {
    private val security = WlanSecurityInfo(ssid = "004d006900460069", ssidBcast = "1", mode = "Mixed", mixed = WpaConfig(key = "synthetic"))
    private val wlan = WlanInfo(wlanEnable = "0", apIsolate = "0", wifiSleepTime = "0", bandwidthAcs = "1", channel = "6", bandwidth = "0", maxClients = "10")
    private fun loaded() = WifiEditorPresentation.from(security, wlan, true, true)

    @Test fun undoOnlyResetsTheChosenSection() {
        val original = loaded()
        val editing = original.withHiddenSsid(true).copy(wlan = original.wlan.copy(
            maxClients = "4", autoOff = true, autoOffMinutes = "30"))
        val undoAdvanced = editing.undoAdvanced()
        assertFalse(undoAdvanced.advancedChanged)
        assertEquals("10", undoAdvanced.wlan.maxClients)
        assertTrue(undoAdvanced.timerChanged)
        assertTrue(undoAdvanced.securityChanged)
        val undoTimer = editing.undoTimer()
        assertFalse(undoTimer.timerChanged)
        assertTrue(undoTimer.advancedChanged)
        assertEquals("4", undoTimer.wlan.maxClients)
        assertTrue(undoTimer.securityChanged)
    }

    @Test fun timerAndAdvancedReadbacksKeepOtherEditsAndUndoUsesLatestValues() {
        val original = loaded()
        val editing = original.copy(wlan = original.wlan.copy(maxClients = "4", autoOff = true, autoOffMinutes = "30"))
        val confirmed = editing.sync(security, wlan.copy(wifiSleepTime = "30", maxClients = "8"), true, true)
        assertTrue(confirmed.advancedChanged)
        assertFalse(confirmed.timerChanged)
        assertEquals("4", confirmed.wlan.maxClients)
        val undone = confirmed.undoAdvanced()
        assertFalse(undone.hasUnsavedChanges())
        assertEquals("8", undone.wlan.maxClients)
        assertEquals("30", undone.wlan.autoOffMinutes)
        val advancedOnly = editing.sync(security, wlan.copy(maxClients = "4"), true, true)
        assertTrue(advancedOnly.timerChanged)
        assertFalse(advancedOnly.advancedChanged)
        assertEquals("30", advancedOnly.wlan.autoOffMinutes)
    }

    @Test fun hiddenControlsDoNotEnableSaveOrPromptWhenLeaving() {
        val initial = loaded()
        val reverted = initial.copy(wlan = initial.wlan.copy(channel = "11", bandwidth = "2", autoOffMinutes = "45"))
        assertFalse(reverted.hasUnsavedChanges())
        val refreshed = reverted.sync(security, wlan.copy(channel = "3"), true, true)
        assertFalse(refreshed.hasUnsavedChanges())
        assertEquals("3", refreshed.wlan.channel)
    }

    @Test fun submittedSectionDoesNotPromptButOtherDraftsStillDo() {
        val securityEdit = loaded().withHiddenSsid(true)
        val advancedEdit = loaded().copy(wlan = loaded().wlan.copy(maxClients = "4"))
        val timerEdit = loaded().copy(wlan = loaded().wlan.copy(autoOff = true, autoOffMinutes = "30"))
        assertFalse(securityEdit.hasUnsavedChanges(WifiAction.Security))
        assertFalse(advancedEdit.hasUnsavedChanges(WifiAction.Advanced))
        assertFalse(timerEdit.hasUnsavedChanges(WifiAction.AutoOff))
        assertTrue(securityEdit.hasUnsavedChanges(WifiAction.Disable))
        assertTrue(advancedEdit.withHiddenSsid(true).hasUnsavedChanges(WifiAction.Advanced))
        assertTrue(timerEdit.withHiddenSsid(true).hasUnsavedChanges(WifiAction.Security))
        assertTrue(securityEdit.hasUnsavedChanges())
    }

    @Test fun firstFrameContainsLoadedValuesRatherThanEmptyDefaults() {
        val editor = loaded()
        assertEquals("MiFi", editor.security.ssid)
        assertEquals("synthetic", editor.security.password)
        assertTrue(editor.security.broadcast)
        assertFalse(editor.wlan.autoOff)
        assertEquals("", editor.wlan.autoOffMinutes)
        assertTrue(editor.wlan.autoChannel)
        assertFalse(editor.wlan.apIsolate)
        assertEquals(0, editor.securityReadRevision)
        assertEquals(0, editor.wlanReadRevision)
        assertEquals(editor, editor.sync(security, wlan, true, true))
    }

    @Test fun localModeAndTimerEditsDoNotResetControlAnimationIdentity() {
        val initial = loaded()
        val editing = initial.copy(wlan = initial.wlan.copy(autoChannel = false, autoOff = true, autoOffMinutes = "10"))
        val synced = editing.sync(security, wlan, true, true)
        assertEquals(editing, synced)
        assertEquals(0, synced.wlanReadRevision)
    }

    @Test fun externalReadChangesRebindControlsWithNewValuesBeforeRendering() {
        val refreshed = loaded().sync(security.copy(ssid = "004e00650077"), wlan.copy(wifiSleepTime = "20", bandwidthAcs = "0"), true, true)
        assertEquals("New", refreshed.security.ssid)
        assertTrue(refreshed.wlan.autoOff)
        assertFalse(refreshed.wlan.autoChannel)
        assertEquals("20", refreshed.wlan.autoOffMinutes)
        assertEquals(1, refreshed.securityReadRevision)
        assertEquals(1, refreshed.wlanReadRevision)
    }

    @Test fun refreshDoesNotDiscardUnsavedSecurityOrWlanDrafts() {
        val initial = loaded()
        val editing = initial.copy(security = initial.security.copy(ssid = "My unsaved name"), wlan = initial.wlan.copy(autoOff = true, autoOffMinutes = "30"))
        val refreshed = editing.sync(security.copy(ssid = "server"), wlan.copy(wifiSleepTime = "10"), true, true)
        assertEquals("My unsaved name", refreshed.security.ssid)
        assertEquals("30", refreshed.wlan.autoOffMinutes)
        assertEquals(0, refreshed.securityReadRevision)
        assertEquals(0, refreshed.wlanReadRevision)
    }

    @Test fun successfulReadbackKeepsUserDraftAndBecomesNewBaselineWithoutReplay() {
        val initial = loaded()
        val editing = initial.copy(wlan = initial.wlan.copy(autoOff = true, autoOffMinutes = "30"))
        val confirmed = editing.sync(security, wlan.copy(wifiSleepTime = "30"), true, true)
        assertEquals(confirmed.wlan, confirmed.wlanBaseline)
        assertEquals(0, confirmed.wlanReadRevision)
        val later = confirmed.sync(security, wlan, true, true)
        assertFalse(later.wlan.autoOff)
        assertEquals(1, later.wlanReadRevision)
    }

    @Test fun readinessTransitionsSnapControlsAndPreventAutoOffRevealFromMissingData() {
        val invalidated = loaded().sync(WlanSecurityInfo(), WlanInfo(), false, false)
        assertFalse(invalidated.wlanReady)
        assertFalse(invalidated.securityReady)
        assertEquals(1, invalidated.wlanReadRevision)
        val refreshed = invalidated.sync(security, wlan, true, true)
        assertFalse(refreshed.wlan.autoOff)
        assertEquals(2, refreshed.wlanReadRevision)
    }

    @Test fun unchangedReadsDoNotResetFocusOrMotion() {
        val initial = loaded()
        var next = initial
        repeat(10) { next = next.sync(security, wlan, true, true) }
        assertEquals(initial, next)
    }

    @Test fun firstWifiSwitchFrameIsAlreadyOff() {
        val presentation = WifiSwitchPresentation(checked = false, ready = true)
        assertEquals(presentation, presentation.sync(false, true, false))
        assertEquals(0, presentation.readRevision)
    }

    @Test fun serverSwitchChangeResetsMotionButOwnToggleConfirmationDoesNot() {
        val initial = WifiSwitchPresentation(true, true)
        assertEquals(1, initial.sync(false, true, false).readRevision)
        val requested = initial.copy(userTarget = false)
        val confirmation = requested.sync(false, true, false)
        assertFalse(confirmation.checked)
        assertEquals(0, confirmation.readRevision)
        assertNull(confirmation.userTarget)
    }

    @Test fun failedUserToggleCannotAnimateAnUnrelatedLaterRead() {
        val pending = WifiSwitchPresentation(true, true, userTarget = false)
        val failed = pending.sync(true, true, false)
        assertNull(failed.userTarget)
        assertEquals(1, failed.sync(false, true, false).readRevision)
    }
    @Test fun userIntentSurvivesTheFrameBeforePendingStateIsCollected() {
        val requested = WifiSwitchPresentation(true, true).request(false)
        val beforePending = requested.sync(true, true, false)
        assertEquals(false, beforePending.userTarget)
        val pending = beforePending.sync(true, true, true)
        val confirmed = pending.sync(false, true, false)
        assertEquals(0, confirmed.readRevision)
        assertNull(confirmed.userTarget)
    }

    @Test fun fastFailureClearsUserIntentEvenIfSavingWasConflated() {
        val requested = WifiSwitchPresentation(true, true).request(false)
        val failed = requested.sync(true, true, false, resultAvailable = true)
        assertNull(failed.userTarget)
        assertEquals(1, failed.sync(false, true, false).readRevision)
    }

}
