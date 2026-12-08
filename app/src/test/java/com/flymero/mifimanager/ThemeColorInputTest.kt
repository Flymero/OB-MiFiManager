package com.flymero.mifimanager

import com.flymero.mifimanager.ui.theme.parseThemeHex
import com.flymero.mifimanager.ui.theme.themeColorHex
import org.junit.Assert.*
import org.junit.Test

class ThemeColorInputTest {
    @Test fun acceptsSixAsciiHexDigitsWithOptionalHashAndOuterWhitespace() {
        for (input in listOf("12abEF", "#12abEF", " \t#12abEF\r\n", "  12abEF  ")) {
            assertEquals(input, 0xFF12ABEF.toInt(), parseThemeHex(input))
        }
    }

    @Test fun blackWhiteAndLeadingZeroColorsAlwaysHaveOpaqueAlpha() {
        assertEquals(0xFF000000.toInt(), parseThemeHex("#000000"))
        assertEquals(0xFFFFFFFF.toInt(), parseThemeHex("ffffff"))
        assertEquals(0xFF000001.toInt(), parseThemeHex("000001"))
        assertEquals(0xFF00FF00.toInt(), parseThemeHex("00ff00"))
    }

    @Test fun rejectsMissingShortLongAndAlphaInputs() {
        for (input in listOf("", " ", "#", "123", "#abc", "12345", "1234567", "#FF123456", "00123456")) {
            assertNull(input, parseThemeHex(input))
        }
    }

    @Test fun rejectsNonHexCharactersExtraPrefixesSignsAndInternalWhitespace() {
        for (input in listOf("0x123456", "##123456", "+12345", "-12345", "GG0000", "12 3456", "#12\t456", "123\n456")) {
            assertNull(input, parseThemeHex(input))
        }
    }

    @Test fun rejectsUnicodeDigitsAndHexLookalikes() {
        for (input in listOf("１２３４５６", "ＡＢＣＤＥＦ", "١٢٣٤٥٦", "#12АB34")) {
            assertNull(input, parseThemeHex(input))
        }
    }

    @Test fun formattingIsUppercaseSixDigitRgbAndIgnoresIncomingAlpha() {
        assertEquals("#000000", themeColorHex(0))
        assertEquals("#FFFFFF", themeColorHex(-1))
        assertEquals("#000001", themeColorHex(0xFF000001.toInt()))
        assertEquals("#12ABEF", themeColorHex(0x0012ABEF))
        assertEquals("#12ABEF", themeColorHex(0x8012ABEF.toInt()))
        assertEquals("#000000", themeColorHex(Int.MIN_VALUE))
        assertEquals("#FFFFFF", themeColorHex(Int.MAX_VALUE))
    }

    @Test fun formatAndParseRoundTripRgbWithoutPreservingAlpha() {
        for (color in listOf(0, 1, -1, 0x00ABCDEF, 0x7F109ABC, 0xFF2F5DA8.toInt())) {
            assertEquals(color or 0xFF000000.toInt(), parseThemeHex(themeColorHex(color)))
        }
    }
}
