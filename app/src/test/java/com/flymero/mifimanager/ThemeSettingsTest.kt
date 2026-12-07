package com.flymero.mifimanager

import android.content.ContextWrapper
import android.content.SharedPreferences
import com.flymero.mifimanager.data.local.DataStoreHelper
import com.flymero.mifimanager.data.model.ThemeColorSource
import com.flymero.mifimanager.data.model.ThemeMode
import com.flymero.mifimanager.data.model.ThemePaletteStyle
import com.flymero.mifimanager.data.model.ThemeSettings
import java.lang.reflect.Proxy
import org.junit.Assert.*
import org.junit.Test

class ThemeSettingsTest {
    private val files = mutableMapOf<String, MemoryPreferences>()
    private val context = object : ContextWrapper(null) {
        override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = file(requireNotNull(name)).proxy
    }
    private val cipher = TestCredentialCipher()
    private fun file(name: String) = files.getOrPut(name) { MemoryPreferences() }
    private fun settings() = file("mifi_settings").values
    private fun store() = DataStoreHelper(context, cipher)

    @Test fun newInstallFollowsSystemWithoutCreatingLegacyLightChoice() {
        assertEquals(ThemeSettings(), store().getThemeSettings())
        assertEquals("SYSTEM", settings()["theme_mode"])
        assertFalse(settings().containsKey("dark_mode"))
    }

    @Test fun oldDarkPreferenceMigratesFromLegacyFileAndSurvivesRecreation() {
        file("mifi_prefs").values["dark_mode"] = true
        assertEquals(ThemeMode.DARK, store().getThemeSettings().mode)
        assertEquals("DARK", settings()["theme_mode"])
        file("mifi_prefs").values["dark_mode"] = false
        assertEquals(ThemeMode.DARK, store().getThemeSettings().mode)
    }

    @Test fun explicitLegacyLightChoiceDoesNotBecomeSystemDefault() {
        file("mifi_prefs").values["dark_mode"] = false
        assertEquals(ThemeMode.LIGHT, store().getThemeSettings().mode)
        assertEquals("LIGHT", settings()["theme_mode"])
    }

    @Test fun currentSettingsTakePrecedenceOverOldPreferenceFile() {
        file("mifi_prefs").values["dark_mode"] = true
        settings()["dark_mode"] = false
        assertEquals(ThemeMode.LIGHT, store().getThemeSettings().mode)
    }

    @Test fun savedThemeRoundTripsAllEnumChoicesAndOpaqueCustomColor() {
        val data = store()
        ThemeMode.entries.forEach { mode ->
            ThemeColorSource.entries.forEach { source ->
                ThemePaletteStyle.entries.forEach { style ->
                    val expected = ThemeSettings(mode, source, "custom-preset", 0xFFA145C2.toInt(), style)
                    data.saveThemeSettings(expected)
                    assertEquals(expected, store().getThemeSettings())
                }
            }
        }
    }

    @Test fun choosingSystemAfterLegacyMigrationCannotBeUndoneByRecreation() {
        file("mifi_prefs").values["dark_mode"] = true
        val data = store()
        assertTrue(data.isDarkMode())
        data.saveThemeSettings(data.getThemeSettings().copy(mode = ThemeMode.SYSTEM))
        assertFalse(settings().containsKey("dark_mode"))
        assertEquals(ThemeMode.SYSTEM, store().getThemeSettings().mode)
        assertFalse(store().isDarkMode())
    }

    @Test fun unknownEnumNamesFallBackIndependentlyToDefaults() {
        val data = store()
        settings().putAll(mapOf(
            "theme_mode" to "REMOVED_MODE",
            "theme_color_source" to "REMOVED_SOURCE",
            "theme_palette_style" to "REMOVED_STYLE",
            "theme_preset_id" to "chosen-preset",
            "theme_custom_color_argb" to 0xFF12AB34.toInt(),
            "dark_mode" to true
        ))
        assertEquals(ThemeSettings(presetId = "chosen-preset", customColorArgb = 0xFF12AB34.toInt()), data.getThemeSettings())
        assertEquals(ThemeMode.SYSTEM, store().getThemeSettings().mode)
    }

    @Test fun corruptPreferenceTypesAndBlankPresetSafelyFallBack() {
        val data = store()
        settings().putAll(mapOf(
            "theme_mode" to 42,
            "theme_color_source" to true,
            "theme_palette_style" to 1.5f,
            "theme_preset_id" to 123,
            "theme_custom_color_argb" to "invalid color"
        ))
        assertEquals(ThemeSettings(), data.getThemeSettings())
        settings()["theme_preset_id"] = "  "
        assertEquals("mifi_blue", data.getThemeSettings().presetId)
    }

    @Test fun customColorAlwaysUsesOpaqueAlphaOnReadAndWrite() {
        val data = store()
        settings()["theme_custom_color_argb"] = 0x00123456
        assertEquals(0xFF123456.toInt(), data.getThemeSettings().customColorArgb)
        data.saveThemeSettings(ThemeSettings(customColorArgb = 0x40123456))
        assertEquals(0xFF123456.toInt(), settings()["theme_custom_color_argb"])
        assertEquals(0xFF123456.toInt(), store().getThemeSettings().customColorArgb)
    }

    @Test fun legacyBooleanSetterKeepsNewColorPreferences() {
        val data = store()
        val colors = ThemeSettings(colorSource = ThemeColorSource.CUSTOM, presetId = "violet",
            customColorArgb = 0xFF7744AA.toInt(), paletteStyle = ThemePaletteStyle.EXPRESSIVE)
        data.saveThemeSettings(colors)
        data.setDarkMode(true)
        assertEquals(colors.copy(mode = ThemeMode.DARK), store().getThemeSettings())
        assertTrue(data.isDarkMode())
        assertEquals(true, settings()["dark_mode"])
        data.setDarkMode(false)
        assertEquals(colors.copy(mode = ThemeMode.LIGHT), store().getThemeSettings())
        assertFalse(data.isDarkMode())
        assertEquals(false, settings()["dark_mode"])
    }

    @Test fun themeChangesPreserveCredentialsAndOtherSettings() {
        val data = store()
        assertTrue(data.saveCredentials("user", "synthetic-secret", "card"))
        data.suppressAutoLogin()
        data.setDashboardCardIds(listOf("signal", "battery"))
        val credentials = file("mifi_credentials").values.toMap()
        data.saveThemeSettings(ThemeSettings(mode = ThemeMode.DARK, colorSource = ThemeColorSource.DYNAMIC,
            presetId = "  mifi_blue  ", paletteStyle = ThemePaletteStyle.VIBRANT))
        val recreated = store()
        assertEquals(credentials, file("mifi_credentials").values)
        assertEquals("user", recreated.getSavedUsername())
        assertEquals("synthetic-secret", recreated.getSavedPassword())
        assertEquals("card", recreated.getSavedRechargeNo())
        assertFalse(recreated.canAutoLogin())
        assertEquals(listOf("signal", "battery"), recreated.getDashboardCardIds())
        assertEquals("mifi_blue", recreated.getThemeSettings().presetId)
    }

    @Test fun corruptLegacyBooleanDoesNotCrashThemeMigration() {
        file("mifi_prefs").values["dark_mode"] = "broken"
        assertEquals(ThemeMode.SYSTEM, store().getThemeSettings().mode)
    }

    private class MemoryPreferences {
        val values = mutableMapOf<String, Any?>()
        val proxy = Proxy.newProxyInstance(SharedPreferences::class.java.classLoader, arrayOf(SharedPreferences::class.java)) { _, method, args ->
            val key = args?.firstOrNull() as? String
            when (method.name) {
                "edit" -> editor()
                "getString" -> values[key]?.let { it as String } ?: args!![1]
                "getBoolean" -> values[key]?.let { it as Boolean } ?: args!![1]
                "getInt" -> values[key]?.let { it as Int } ?: args!![1]
                "contains" -> values.containsKey(key)
                "getAll" -> values.toMap()
                else -> null
            }
        } as SharedPreferences

        private fun editor(): SharedPreferences.Editor {
            val changes = mutableMapOf<String, Any?>()
            fun applyChanges() { changes.forEach { (key, value) -> if (value == null) values.remove(key) else values[key] = value } }
            lateinit var editor: SharedPreferences.Editor
            editor = Proxy.newProxyInstance(SharedPreferences.Editor::class.java.classLoader, arrayOf(SharedPreferences.Editor::class.java)) { _, method, args ->
                when (method.name) {
                    "putString", "putBoolean", "putInt" -> { changes[args!![0] as String] = args[1]; editor }
                    "remove" -> { changes[args!![0] as String] = null; editor }
                    "apply" -> { applyChanges(); null }
                    "commit" -> { applyChanges(); true }
                    else -> editor
                }
            } as SharedPreferences.Editor
            return editor
        }
    }
}
