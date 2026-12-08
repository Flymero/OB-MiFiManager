package com.flymero.mifimanager

import com.flymero.mifimanager.data.model.SimCard
import com.flymero.mifimanager.data.model.SimInfo
import com.flymero.mifimanager.ui.device.SMART_SIM_SELECTION_ID
import com.flymero.mifimanager.ui.device.simManagementSummary
import com.flymero.mifimanager.ui.device.simSelectionOptions
import org.junit.Assert.*
import org.junit.Test

class SimManagementPresentationTest {
    private val mobile = SimCard(
        simId = "0", simName = "eSIM1", simPresent = "1", simIccid = "89860800000000000000"
    )
    private val telecom = SimCard(
        simId = "1", simName = "eSIM2", simPresent = "1", simIccid = "89861100000000000000"
    )
    private val absent = SimCard(simId = "2", simName = "USIM")
    private val manual = SimInfo(
        switchMode = "1", currentSimId = "0", soleSimId = "0", simList = listOf(mobile, telecom, absent)
    )

    @Test fun compactSummaryContainsOnlyModeAndActiveSim() {
        val summary = simManagementSummary(manual, "CHN MOBILE")
        assertEquals("指定 SIM", summary.modeLabel)
        assertEquals("eSIM1（中国移动）", summary.currentSimLabel)
        assertFalse(summary.currentSimLabel.contains(mobile.simIccid))
        assertFalse(summary.currentSimLabel.contains("eSIM2"))
    }

    @Test fun automaticModeStillSummarizesTheActuallyActiveSim() {
        val summary = simManagementSummary(manual.copy(switchMode = "0", currentSimId = "1"), "CHN TELECOM")
        assertEquals("智能选网", summary.modeLabel)
        assertEquals("eSIM2（中国电信）", summary.currentSimLabel)
    }

    @Test fun carrierFallsBackToLocalSimDataWhileNetworkIsReconnecting() {
        assertEquals("eSIM1（中国移动）", simManagementSummary(manual, "").currentSimLabel)
        val switched = manual.copy(currentSimId = "1", soleSimId = "1")
        assertEquals("eSIM2（中国电信）", simManagementSummary(switched, "").currentSimLabel)
        assertEquals("中国移动", simSelectionOptions(switched, "CHN TELECOM")[1].title)
    }

    @Test fun unknownMissingOrUnavailableCurrentSimDoesNotBorrowAnotherCarrier() {
        for (info in listOf(
            manual.copy(currentSimId = ""),
            manual.copy(currentSimId = "unknown"),
            manual.copy(currentSimId = "2"),
            manual.copy(currentSimBanned = "1"),
            manual.copy(simList = listOf(mobile.copy(simBanned = "1")))
        )) {
            assertEquals("--", simManagementSummary(info, "CHN MOBILE").currentSimLabel)
        }
        assertEquals("--", simManagementSummary(SimInfo(), "CHN MOBILE").modeLabel)
    }

    @Test fun automaticModeHasOnlyOneSelectedOptionAndCurrentCardRemainsSwitchable() {
        val options = simSelectionOptions(manual.copy(switchMode = "0"), "CHN MOBILE")
        assertEquals(listOf(SMART_SIM_SELECTION_ID), options.filter { it.selected }.map { it.id })
        assertEquals("eSIM1 · 使用中", options[1].subtitle)
        assertTrue(options[1].available)
        assertFalse(options[1].selected)
    }

    @Test fun manualModeSelectsTheDesignatedCardNotTheAutomaticOption() {
        val options = simSelectionOptions(manual, "CHN MOBILE")
        assertEquals(listOf("0"), options.filter { it.selected }.map { it.id })
        assertFalse(options.first().selected)
        assertTrue(options.first().available)
        assertFalse(options[2].selected)
    }

    @Test fun manualSelectionChangesOnlyWhenRouterConfigurationChanges() {
        val before = simSelectionOptions(manual, "")
        val after = simSelectionOptions(manual.copy(currentSimId = "1", soleSimId = "1"), "")
        assertEquals(listOf("0"), before.filter { it.selected }.map { it.id })
        assertEquals(listOf("1"), after.filter { it.selected }.map { it.id })
        assertEquals(before.map { it.id }, after.map { it.id })
        assertEquals(before.map { it.title }, after.map { it.title })
    }

    @Test fun manualModeFallsBackToCurrentIdIfRouterOmitsSoleSimId() {
        val options = simSelectionOptions(manual.copy(soleSimId = ""), "")
        assertEquals(listOf("0"), options.filter { it.selected }.map { it.id })
    }

    @Test fun absentCardShowsItsSlotAndAbsentStatusOnlyOnce() {
        val option = simSelectionOptions(manual, "").last()
        assertEquals("USIM", option.title)
        assertEquals("未插入", option.subtitle)
        assertEquals("", option.iccid)
        assertFalse(option.available)
        assertFalse(option.selected)
    }

    @Test fun bannedAndUnidentifiedCardsCannotBeSelected() {
        val banned = mobile.copy(simBanned = "1")
        val unknown = telecom.copy(simId = "")
        val options = simSelectionOptions(manual.copy(simList = listOf(banned, unknown)), "")
        assertEquals("eSIM1 · 已禁用", options[1].subtitle)
        assertFalse(options[1].available)
        assertFalse(options[1].selected)
        assertFalse(options[2].available)
        assertFalse(options[2].selected)
    }

    @Test fun currentSimBannedFlagAllowsRetryRatherThanMarkingTheCardSelected() {
        val options = simSelectionOptions(manual.copy(currentSimBanned = "1"), "")
        assertTrue(options[1].available)
        assertFalse(options[1].selected)
        assertEquals("eSIM1", options[1].subtitle)
    }

    @Test fun carrierNamesInBackendSlotNamesDoNotDuplicateTheCarrier() {
        val info = manual.copy(simList = listOf(mobile.copy(simName = "中国移动")))
        assertEquals("SIM1（中国移动）", simManagementSummary(info, "").currentSimLabel)
        assertEquals("SIM1 · 使用中", simSelectionOptions(info, "")[1].subtitle)
    }

    @Test fun emptySimListHasNoInventedSlotsAndUnknownModeHasNoSelection() {
        val options = simSelectionOptions(SimInfo(), "")
        assertEquals(1, options.size)
        assertEquals(SMART_SIM_SELECTION_ID, options.single().id)
        assertFalse(options.single().selected)
    }
}
