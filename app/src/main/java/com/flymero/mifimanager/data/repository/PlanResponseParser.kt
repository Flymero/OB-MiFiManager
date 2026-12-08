package com.flymero.mifimanager.data.repository

import com.flymero.mifimanager.data.model.OrderListResponse
import com.flymero.mifimanager.data.model.PlanLoginResponse
import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonParser
import java.io.IOException

/** External sources sometimes send explicit nulls for optional text and SIM entries. */
internal object PlanResponseParser {
    private val gson = Gson()

    fun plan(json: String): PlanLoginResponse {
        val root = responseObject(json)
        val data = root.get("data")
        if (root.get("code")?.asString == "1" && (data == null || !data.isJsonObject)) {
            throw IOException("套餐服务返回为空")
        }
        return gson.fromJson(withoutNulls(root), PlanLoginResponse::class.java)
    }

    fun orders(json: String): OrderListResponse {
        val root = responseObject(json)
        val data = root.get("data")
        if (root.get("code")?.asString == "1" && (data == null || !data.isJsonArray)) {
            throw IOException("订单服务返回为空")
        }
        // A null record is malformed, not evidence that the account has no orders.
        if (data?.isJsonArray == true && data.asJsonArray.any { !it.isJsonObject }) {
            throw IOException("订单数据不完整")
        }
        return gson.fromJson(withoutNulls(root), OrderListResponse::class.java)
    }

    private fun responseObject(json: String) = JsonParser.parseString(json).let {
        if (!it.isJsonObject) throw IOException("套餐服务返回为空")
        it.asJsonObject
    }

    private fun withoutNulls(value: JsonElement): JsonElement {
        if (value.isJsonObject) {
            val fields = value.asJsonObject.entrySet().iterator()
            while (fields.hasNext()) {
                val field = fields.next()
                // Omission preserves each model's defaults, including null for unknown amounts.
                if (field.value.isJsonNull) fields.remove() else withoutNulls(field.value)
            }
        } else if (value.isJsonArray) {
            val entries = value.asJsonArray.iterator()
            while (entries.hasNext()) {
                val entry = entries.next()
                if (entry.isJsonNull) entries.remove() else withoutNulls(entry)
            }
        }
        return value
    }
}
