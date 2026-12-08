package com.flymero.mifimanager.data.model

import com.google.gson.annotations.SerializedName

data class EngineeringInfo(
    @SerializedName("Engineering_mode") val engineeringMode: String = "",
    @SerializedName("sys_mode") val sysMode: String = "",
    @SerializedName("lte") val lte: LteInfo? = null
)

data class LteInfo(
    @SerializedName("mcc") val mcc: String = "",
    @SerializedName("lenOfMnc") val lenOfMnc: String = "",
    @SerializedName("mnc") val mnc: String = "",
    @SerializedName("tac") val tac: String = "",
    @SerializedName("phyCellId") val phyCellId: String = "",
    @SerializedName("dlEuArfcn") val dlEuArfcn: String = "",
    @SerializedName("ulEuArfcn") val ulEuArfcn: String = "",
    @SerializedName("band") val band: String = "",
    @SerializedName("dlBandwidth") val dlBandwidth: String = "",
    @SerializedName("ECGI") val ecgi: String = "",
    @SerializedName("eNB_ID") val enbId: String = "",
    @SerializedName("Cell_ID") val cellId: String = "",
    @SerializedName("rsrp") val rsrp: String = "",
    @SerializedName("rsrq") val rsrq: String = "",
    @SerializedName("sinr") val sinr: String = "",
    @SerializedName("mainRsrp") val mainRsrp: String = "",
    @SerializedName("diversityRsrp") val diversityRsrp: String = "",
    @SerializedName("mainRsrq") val mainRsrq: String = "",
    @SerializedName("diversityRsrq") val diversityRsrq: String = "",
    @SerializedName("rssi") val rssi: String = "",
    @SerializedName("cqi") val cqi: String = "",
    @SerializedName("dlThroughPut") val dlThroughPut: String = "",
    @SerializedName("dlPeakThroughPut") val dlPeakThroughPut: String = "",
    @SerializedName("ulThroughPut") val ulThroughPut: String = "",
    @SerializedName("ulPeakThroughPut") val ulPeakThroughPut: String = "",
    @SerializedName("txPower") val txPower: String = ""
) {
    // These offsets are specific to engineering_info.lte, not status_info.rssi.
    fun rsrpDbm(): Double? = encodedMetric(rsrp)?.minus(141)
    fun rsrqDb(): Double? = encodedMetric(rsrq)?.let { -20 + it / 2 }
    fun rssiDbm(): Double? = encodedMetric(rssi)?.minus(128)
    fun sinrDb(): Double? = sinr.toDoubleOrNull()?.takeIf { it.isFinite() && it in -50.0..100.0 }
    fun formattedMnc(): String = mnc.takeIf { it.isNotBlank() }
        ?.padStart(lenOfMnc.toIntOrNull()?.takeIf { it in 2..3 } ?: mnc.length, '0') ?: "--"

    fun signalScore(): Int? {
        val power = rsrpDbm() ?: return null
        val quality = rsrqDb() ?: return null
        val noise = sinrDb() ?: return null
        val powerScore = when {
            power >= -80 -> 40
            power >= -90 -> 34
            power >= -100 -> 28
            power >= -110 -> 20
            power >= -120 -> 12
            else -> 6
        }
        val qualityScore = when {
            quality >= -8 -> 25
            quality >= -11 -> 20
            quality >= -15 -> 12
            else -> 6
        }
        val noiseScore = when {
            noise >= 20 -> 35
            noise >= 13 -> 28
            noise >= 0 -> 18
            else -> 8
        }
        return powerScore + qualityScore + noiseScore
    }

    private fun encodedMetric(value: String): Double? = value.toIntOrNull()
        ?.takeIf { it in 0..254 }?.toDouble()

    fun bandwidthMhz(): String = when (dlBandwidth) {
        "0" -> "1.4 MHz"
        "1" -> "3 MHz"
        "2" -> "5 MHz"
        "3" -> "10 MHz"
        "4" -> "15 MHz"
        "5" -> "20 MHz"
        else -> "$dlBandwidth MHz"
    }
}
