package com.flymero.mifimanager

import com.flymero.mifimanager.data.model.HomepageInfo
import com.flymero.mifimanager.data.model.SimCard
import com.flymero.mifimanager.data.model.SimInfo
import com.flymero.mifimanager.ui.util.simCarrierName
import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Test

class SimCarrierTest {
    @Test fun localRouterCardsResolveWithoutExternalPlanData() {
        // Same field shapes and carrier prefixes as the router; all subscriber suffixes are synthetic.
        val info = Gson().fromJson("""
            {"current_sim_id":"0","switch_mode":"1","sole_sim_id":"0","sim_list":[
                {"sim_id":"0","sim_name":"eSIM1","sim_present":"1","sim_type":"1",
                 "sim_iccid":"89860800000000000000","sim_imsi":"460130000000000"},
                {"sim_id":"1","sim_name":"eSIM2","sim_present":"1","sim_type":"1",
                 "sim_iccid":"89861100000000000000","sim_imsi":"460110000000000"},
                {"sim_id":"2","sim_name":"USIM","sim_present":"0","sim_type":"2",
                 "sim_iccid":"","sim_imsi":""}
            ]}
        """.trimIndent(), SimInfo::class.java)
        val home = HomepageInfo(networkName = "CHN MOBILE")

        assertEquals(listOf("中国移动", "中国电信", "未插入"), info.simList.map {
            simCarrierName(it, info.currentSimId, home.networkName)
        })
    }

    @Test fun currentNetworkNameTakesPriorityAndMatchesDashboard() {
        val sim = SimCard(simId = "0", simPresent = "1", simName = "中国电信",
            simIccid = "89861100000000000000")
        assertEquals("中国移动", simCarrierName(sim, "0", "CHN MOBILE"))
        assertEquals("Example Network", simCarrierName(sim, "0", "Example Network"))
    }

    @Test fun everyRouterIccidPrefixHasTheSameLocalMapping() {
        val expected = mapOf(
            "中国移动" to listOf("898600", "898602", "898604", "898607", "898608", "898613"),
            "中国联通" to listOf("898601", "898606", "898609"),
            "中国电信" to listOf("898603", "898605", "898611"),
            "中国广电" to listOf("898615")
        )
        expected.forEach { (name, prefixes) ->
            prefixes.forEach { prefix ->
                val sim = SimCard(simId = "1", simName = "eSIM2", simPresent = "1",
                    simIccid = "${prefix}00000000000000")
                assertEquals(prefix, name, simCarrierName(sim, "0", "Other active network"))
            }
        }
    }

    @Test fun unavailableNetworkFallsBackToTheCardsOwnLocalData() {
        val sim = SimCard(simId = "0", simName = "eSIM1", simPresent = "1",
            simIccid = "89860800000000000000")
        assertEquals("中国移动", simCarrierName(sim, "0", ""))
        assertEquals("中国移动", simCarrierName(sim, "", "CHN TELECOM"))
        assertEquals("中国联通", simCarrierName(sim.copy(simName = "CHN UNICOM"), "0", ""))
    }

    @Test fun nonCurrentAndUnidentifiedCardsNeverBorrowTheActiveNetwork() {
        for (iccid in listOf("", "123", "unknown", "89869900000000000000")) {
            val sim = SimCard(simId = "1", simName = "eSIM2", simPresent = "1", simIccid = iccid)
            assertEquals("未知运营商", simCarrierName(sim, "0", "CHN MOBILE"))
            assertEquals("未知运营商", simCarrierName(sim.copy(simId = ""), "", "CHN MOBILE"))
        }
    }

    @Test fun absentCardDoesNotDisplayAStaleCarrier() {
        val sim = SimCard(simId = "0", simName = "中国移动", simPresent = "0",
            simIccid = "89860800000000000000")
        assertEquals("未插入", simCarrierName(sim, "0", "CHN MOBILE"))
    }

    @Test fun switchingCurrentCardDoesNotCopyItsNetworkNameToAnotherCard() {
        val mobile = SimCard(simId = "0", simName = "eSIM1", simPresent = "1",
            simIccid = "89860800000000000000")
        val telecom = SimCard(simId = "1", simName = "eSIM2", simPresent = "1",
            simIccid = "89861100000000000000")
        assertEquals("中国移动", simCarrierName(mobile, "1", "CHN TELECOM"))
        assertEquals("中国电信", simCarrierName(telecom, "1", "CHN TELECOM"))
        assertEquals("中国移动", simCarrierName(mobile, "1", ""))
        assertEquals("中国电信", simCarrierName(telecom, "1", ""))
    }
}
