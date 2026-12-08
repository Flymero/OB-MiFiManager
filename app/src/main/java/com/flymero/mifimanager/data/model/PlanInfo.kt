package com.flymero.mifimanager.data.model

import com.google.gson.annotations.SerializedName
import com.google.gson.annotations.JsonAdapter
import com.google.gson.TypeAdapter
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.google.gson.stream.JsonWriter

data class PlanLoginResponse(
    @SerializedName("code") val code: Int = -1,
    @SerializedName("msg") val msg: String = "",
    @SerializedName("data") val data: PlanInfo? = null
) {
    val isSuccess: Boolean get() = code == 1
}

data class PlanInfo(
    @SerializedName("balance") val balance: String? = null,
    @JsonAdapter(PlanAmountAdapter::class)
    @SerializedName("totalAmount") val totalAmount: Double? = null,
    @JsonAdapter(PlanAmountAdapter::class)
    @SerializedName("remainAmount") val remainAmount: Double? = null,
    @SerializedName("operator") val operator: String = "",
    @SerializedName("packageName") val packageName: String = "",
    @SerializedName("expiretime") val expiretime: String = "",
    @SerializedName("status") val status: String = "",
    @SerializedName("realname_status") val realnameStatus: String = "",
    @SerializedName("payment_type_text") val paymentTypeText: String = "",
    @SerializedName("equipment") val equipment: PlanEquipment? = null,
    @SerializedName("coupon") val coupon: Int? = null
) {
    fun usedAmount(): Double? {
        val total = totalAmountSafe() ?: return null
        val remain = remainAmountSafe() ?: return null
        return (total - remain).takeIf { it >= 0.0 }
    }
    fun remainAmountSafe(): Double? = remainAmount?.takeIf { it.isFinite() && it >= 0.0 }
    fun totalAmountSafe(): Double? = totalAmount?.takeIf { it.isFinite() && it >= 0.0 }

    fun usedFormatted(): String = formatMB(usedAmount())
    fun remainFormatted(): String = formatMB(remainAmountSafe())
    fun totalFormatted(): String = formatMB(totalAmountSafe())

    fun balanceFormatted(): String = balance?.trim()
        ?.takeIf { it.toDoubleOrNull()?.isFinite() == true }
        ?.let { "¥$it" } ?: "--"

    fun usagePercent(): Float? {
        val total = totalAmountSafe()?.takeIf { it > 0.0 } ?: return null
        val used = usedAmount() ?: return null
        return (used / total * 100)
            .coerceIn(0.0, 100.0)
            .toFloat()
    }

    private fun formatMB(mb: Double?): String = when {
        mb == null -> "--"
        mb >= 1048576.0 -> "%.2f TB".format(mb / 1048576.0)
        mb >= 1024.0 -> "%.2f GB".format(mb / 1024.0)
        else -> "%.0f MB".format(mb)
    }
}

/** Some sources send numeric strings or blanks; an absent value must never become zero. */
class PlanAmountAdapter : TypeAdapter<Double>() {
    override fun read(reader: JsonReader): Double? = when (reader.peek()) {
        JsonToken.NUMBER, JsonToken.STRING -> reader.nextString().trim().toDoubleOrNull()
            ?.takeIf { it.isFinite() && it >= 0.0 }
        else -> { reader.skipValue(); null }
    }

    override fun write(writer: JsonWriter, value: Double?) {
        writer.value(value?.takeIf { it.isFinite() && it >= 0.0 })
    }
}

data class PlanEquipment(
    @SerializedName("dev_no") val devNo: String = "",
    @SerializedName("reportTime") val reportTime: String = "",
    @SerializedName("deviceStatus") val deviceStatus: Int? = null,
    @SerializedName("runningTime") val runningTime: String = "",
    @SerializedName("hotspotName") val hotspotName: String = "",
    @SerializedName("hotspotPassword") val hotspotPassword: String = "",
    @SerializedName("card_list") val cardList: List<PlanSimCard> = emptyList()
)

data class PlanSimCard(
    @SerializedName("iccid") val iccid: String = "",
    @SerializedName("currentUsage") val currentUsage: Int = 0,
    @SerializedName("operator_text") val operatorText: String = "",
    @SerializedName("realname_status_text") val realnameStatusText: String = ""
) {
    fun isInUse(): Boolean = currentUsage == 1
}
