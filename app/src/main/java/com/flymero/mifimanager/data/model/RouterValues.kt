package com.flymero.mifimanager.data.model

/** Firmware stores four-column UTF-16 hex units, padded with zeroes OR leading spaces. */
fun decodeRouterText(value: String): String {
    if (value.isBlank()) return ""
    // Do not trim or remove whitespace before splitting: "  54  65" means T, e.
    val fixedWidthUnits = value.takeIf { it.length % 4 == 0 }?.chunked(4)
        ?.takeIf { units -> units.all { it.matches(Regex(" *[0-9a-fA-F]+")) } }
    val units = fixedWidthUnits ?: value.trim().split(Regex("\\s+"))
        .takeIf { parts -> parts.size > 1 && parts.all { it.matches(Regex("[0-9a-fA-F]{1,4}")) } }
        ?: return value.trim()
    return units.joinToString("") { it.trim().toInt(16).toChar().toString() }
}

fun Double?.withRouterUnit(unit: String): String {
    if (this == null || !isFinite()) return "--"
    val number = if (this == toLong().toDouble()) toLong().toString() else toString()
    return "$number $unit"
}

fun String.routerValueOrDash(): String =
    trim().takeUnless { it.isEmpty() || it.equals("NA", true) || it.equals("N/A", true) } ?: "--"
