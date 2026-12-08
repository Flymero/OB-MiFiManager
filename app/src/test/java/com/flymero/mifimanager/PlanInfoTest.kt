package com.flymero.mifimanager

import com.flymero.mifimanager.data.model.PlanInfo
import com.flymero.mifimanager.data.model.OrderItem
import com.google.gson.Gson
import org.junit.Assert.*
import org.junit.Test

class PlanInfoTest {
    private fun parse(json: String) = Gson().fromJson(json, PlanInfo::class.java)

    @Test fun absentAndNullAmountsAreUnknown() {
        for (json in listOf("{}", """{"totalAmount":null,"remainAmount":null,"balance":null}""")) {
            val plan = parse(json)
            assertEquals("--", plan.totalFormatted())
            assertEquals("--", plan.remainFormatted())
            assertEquals("--", plan.usedFormatted())
            assertEquals("--", plan.balanceFormatted())
            assertNull(plan.usagePercent())
        }
    }

    @Test fun realZeroIsDisplayedWhileZeroTotalHasNoPercentage() {
        val plan = parse("""{"totalAmount":0,"remainAmount":"0","balance":"0"}""")
        assertEquals("0 MB", plan.totalFormatted())
        assertEquals("0 MB", plan.remainFormatted())
        assertEquals("0 MB", plan.usedFormatted())
        assertEquals("¥0", plan.balanceFormatted())
        assertNull(plan.usagePercent())
        assertEquals(0f, PlanInfo(totalAmount = 100.0, remainAmount = 100.0).usagePercent())
        assertEquals(100f, PlanInfo(totalAmount = 100.0, remainAmount = 0.0).usagePercent())
    }

    @Test fun partialDataDoesNotInventUsage() {
        val plan = parse("""{"totalAmount":"1024"}""")
        assertEquals(1024.0, plan.totalAmount)
        assertEquals("--", plan.remainFormatted())
        assertEquals("--", plan.usedFormatted())
        assertNull(plan.usagePercent())
        val remainingOnly = parse("""{"remainAmount":0}""")
        assertEquals("0 MB", remainingOnly.remainFormatted())
        assertEquals("--", remainingOnly.usedFormatted())
    }

    @Test fun malformedAndImpossibleAmountsNeverAppearAsZeroUsage() {
        for (value in listOf("\"\"", "\"unknown\"", "-1", "\"NaN\"", "\"Infinity\"", "true", "{}")) {
            val plan = parse("""{"totalAmount":$value,"remainAmount":0}""")
            assertEquals("--", plan.totalFormatted())
            assertEquals("--", plan.usedFormatted())
            assertNull(plan.usagePercent())
        }
        val inconsistent = PlanInfo(totalAmount = 10.0, remainAmount = 20.0)
        assertEquals("--", inconsistent.usedFormatted())
        assertNull(inconsistent.usagePercent())
    }

    @Test fun unknownEquipmentStatusIsNotOffline() {
        assertNull(parse("""{"equipment":{}}""").equipment?.deviceStatus)
        assertEquals(0, parse("""{"equipment":{"deviceStatus":0}}""").equipment?.deviceStatus)
    }

    @Test fun missingOrderAmountIsNotAFreeOrder() {
        for (json in listOf("{}", """{"amount":null}""", """{"amount":""}""")) {
            assertEquals("--", Gson().fromJson(json, OrderItem::class.java).amountFormatted())
        }
        assertEquals("¥0", Gson().fromJson("""{"amount":0}""", OrderItem::class.java).amountFormatted())
    }
}
