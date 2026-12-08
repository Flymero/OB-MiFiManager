package com.flymero.mifimanager

import com.flymero.mifimanager.data.repository.PlanResponseParser
import org.junit.Assert.*
import org.junit.Test

class PlanResponseParserTest {
    @Test fun optionalNullPlanFieldsUseSafeDefaultsWithoutInventingAmounts() {
        val plan = PlanResponseParser.plan("""{"code":1,"data":{
            "packageName":null,"expiretime":null,"operator":null,"balance":null,
            "totalAmount":null,"remainAmount":0,"equipment":{"dev_no":null,
            "hotspotName":null,"hotspotPassword":null,"card_list":[null,{"operator_text":null}]}
        }}""").data!!
        assertEquals("", plan.packageName)
        assertEquals("", plan.expiretime)
        assertEquals("--", plan.balanceFormatted())
        assertEquals("--", plan.usedFormatted())
        assertEquals("0 MB", plan.remainFormatted())
        assertEquals("", plan.equipment!!.devNo)
        assertEquals("", plan.equipment.cardList.single().operatorText)
    }

    @Test fun nullSimListBecomesAnEmptyList() {
        val plan = PlanResponseParser.plan("""{"code":1,"data":{"equipment":{"card_list":null}}}""").data!!
        assertTrue(plan.equipment!!.cardList.isEmpty())
    }

    @Test fun optionalNullOrderFieldsCannotCrashDisplayHelpers() {
        val order = PlanResponseParser.orders("""{"code":1,"data":[{
            "order_no":null,"show_name":null,"package_name":null,"paytime_text":null,
            "createtime_text":null,"amount":null,"state":null}]}""").data!!.single()
        assertEquals("", order.orderNo)
        assertEquals("", order.displayName())
        assertEquals("", order.displayTime())
        assertEquals("", order.statusText())
        assertEquals("--", order.amountFormatted())
    }

    @Test fun onlyAnActualEmptyArrayMeansNoOrders() {
        assertTrue(PlanResponseParser.orders("""{"code":1,"data":[]}""").data!!.isEmpty())
        for (data in listOf("null", "{}", "[null]", "[42]")) {
            assertTrue(runCatching { PlanResponseParser.orders("""{"code":1,"data":$data}""") }.isFailure)
        }
        assertTrue(runCatching { PlanResponseParser.orders("""{"code":1}""") }.isFailure)
    }

    @Test fun emptyPlanAndNonObjectResponsesCannotBecomeSuccessfulPlans() {
        for (json in listOf("null", "[]", """{"code":1,"data":null}""", """{"code":1,"data":[]}""")) {
            assertTrue(runCatching { PlanResponseParser.plan(json) }.isFailure)
        }
    }
}
