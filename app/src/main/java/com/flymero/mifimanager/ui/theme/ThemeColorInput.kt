package com.flymero.mifimanager.ui.theme

/** Accept an RGB color only; opacity is always supplied by the theme. */
fun parseThemeHex(value: String): Int? {
    val rgb = value.trim().removePrefix("#")
    if (rgb.length != 6 || rgb.any { it !in '0'..'9' && it !in 'a'..'f' && it !in 'A'..'F' }) return null
    return rgb.toInt(16) or 0xFF000000.toInt()
}

fun themeColorHex(argb: Int): String =
    "#" + (argb and 0x00FFFFFF).toString(16).uppercase().padStart(6, '0')
