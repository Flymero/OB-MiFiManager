package com.flymero.mifimanager.data.local

import android.content.Context
import android.content.SharedPreferences
import com.flymero.mifimanager.data.model.ThemeMode
import com.flymero.mifimanager.data.model.ThemeSettings
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DataStoreHelper @Inject constructor(
    @param:ApplicationContext val context: Context,
    private val credentialCipher: CredentialCipher
) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("mifi_settings", Context.MODE_PRIVATE)
    private val credentialPrefs: SharedPreferences =
        context.getSharedPreferences("mifi_credentials", Context.MODE_PRIVATE)
    private val legacyPrefs: SharedPreferences =
        context.getSharedPreferences("mifi_prefs", Context.MODE_PRIVATE)

    init {
        migrateSettings()
        migrateThemeMode()
    }

    /** A false result only means remembering failed; it does not invalidate a successful login. */
    @Synchronized
    fun saveCredentials(username: String, password: String, rechargeNo: String): Boolean {
        saveRechargeNo(rechargeNo)
        return persistCredentials(username, password)
    }

    @Synchronized
    fun saveRechargeNo(rechargeNo: String) {
        val normalized = rechargeNo.trim()
        if (normalized != getSavedRechargeNo()) {
            legacyPrefs.edit()
                .remove("plan_provider_recharge_no")
                .remove("plan_provider_key")
                .remove("plan_api_url")
                .apply()
        }
        prefs.edit()
            .putString("recharge_no", normalized)
            .apply()
    }

    @Synchronized
    fun clearLoginCredentials() {
        credentialPrefs.edit()
            .remove(CREDENTIAL_USERNAME)
            .remove(CREDENTIAL_PASSWORD)
            .apply()
        removeLegacyCredentials()
    }

    @Synchronized
    fun clearCredentials() {
        clearLoginCredentials()
        saveRechargeNo("")
        prefs.edit().remove("recharge_no").apply()
        legacyPrefs.edit().remove("recharge_no").apply()
    }

    fun getSavedUsername(): String = readCredentials()?.username.orEmpty()
    fun getSavedPassword(): String = readCredentials()?.password.orEmpty()
    fun getSavedRechargeNo(): String = (prefs.getString("recharge_no", "") ?: "").trim()
    fun shouldRemember(): Boolean = hasSavedCredentials()

    fun hasSavedCredentials(): Boolean = readCredentials() != null

    @Synchronized
    private fun readCredentials(): SavedCredentials? = try {
        if (credentialPrefs.contains(CREDENTIAL_USERNAME) || credentialPrefs.contains(CREDENTIAL_PASSWORD)) {
            // Never recover a damaged encrypted record by falling back to an older plaintext password.
            removeLegacyCredentials()
            val username = credentialPrefs.getString(CREDENTIAL_USERNAME, "").orEmpty()
            val encrypted = credentialPrefs.getString(CREDENTIAL_PASSWORD, "").orEmpty()
            require(username.isNotEmpty() && encrypted.isNotEmpty())
            val password = credentialCipher.decrypt(encrypted)
            require(password.isNotEmpty())
            SavedCredentials(username, password)
        } else {
            val username = legacyPrefs.getString("username", "").orEmpty()
            val password = legacyPrefs.getString("password", "").orEmpty()
            if (legacyPrefs.getBoolean("remember", false) && username.isNotEmpty() && password.isNotEmpty() &&
                persistCredentials(username, password)
            ) {
                SavedCredentials(username, password)
            } else {
                clearLoginCredentials()
                null
            }
        }
    } catch (_: Exception) {
        clearLoginCredentials()
        null
    }

    private fun persistCredentials(username: String, password: String): Boolean {
        val saved = try {
            require(username.isNotEmpty() && password.isNotEmpty())
            val encrypted = credentialCipher.encrypt(password)
            require(encrypted.isNotEmpty())
            credentialPrefs.edit()
                .putString(CREDENTIAL_USERNAME, username)
                .putString(CREDENTIAL_PASSWORD, encrypted)
                .commit()
        } catch (_: Exception) {
            false
        }
        if (saved) removeLegacyCredentials() else clearLoginCredentials()
        return saved
    }

    private fun removeLegacyCredentials() {
        legacyPrefs.edit().remove("username").remove("password").remove("remember").apply()
    }

    private fun migrateSettings() {
        if (prefs.getBoolean(SETTINGS_MIGRATED, false)) return
        val editor = prefs.edit()
        listOf("recharge_no", "dashboard_card_order").forEach { key ->
            if (!prefs.contains(key) && legacyPrefs.contains(key)) {
                editor.putString(key, legacyPrefs.getString(key, null))
            }
        }
        listOf("dark_mode", "plan_usage_hint_seen", "dashboard_edit_hint_seen", "auto_login_suppressed").forEach { key ->
            if (!prefs.contains(key) && legacyPrefs.contains(key)) {
                runCatching { legacyPrefs.getBoolean(key, false) }.getOrNull()?.let { editor.putBoolean(key, it) }
            }
        }
        // This marker prevents a cleared recharge number from being imported again next launch.
        editor.putBoolean(SETTINGS_MIGRATED, true).apply()
    }

    fun canAutoLogin(): Boolean = hasSavedCredentials() && !prefs.getBoolean("auto_login_suppressed", false)

    fun suppressAutoLogin() { prefs.edit().putBoolean("auto_login_suppressed", true).apply() }

    fun allowAutoLogin() { prefs.edit().putBoolean("auto_login_suppressed", false).apply() }

    fun getRechargeNo(): String = getSavedRechargeNo()

    private fun migrateThemeMode() {
        if (prefs.contains(THEME_MODE)) return
        val previous = if (prefs.contains("dark_mode")) {
            runCatching { prefs.getBoolean("dark_mode", false) }.getOrNull()
        } else null
        val mode = when (previous) {
            true -> ThemeMode.DARK
            false -> ThemeMode.LIGHT
            null -> ThemeMode.SYSTEM
        }
        prefs.edit().putString(THEME_MODE, mode.name).apply()
    }

    fun getThemeSettings(): ThemeSettings {
        val defaults = ThemeSettings()
        val color = runCatching { prefs.getInt(THEME_CUSTOM_COLOR, defaults.customColorArgb) }
            .getOrDefault(defaults.customColorArgb)
        return ThemeSettings(
            mode = readThemeEnum(THEME_MODE, defaults.mode),
            colorSource = readThemeEnum(THEME_COLOR_SOURCE, defaults.colorSource),
            presetId = runCatching { prefs.getString(THEME_PRESET_ID, defaults.presetId) }
                .getOrNull()?.trim()?.takeIf { it.isNotEmpty() } ?: defaults.presetId,
            customColorArgb = color or 0xFF000000.toInt(),
            paletteStyle = readThemeEnum(THEME_PALETTE_STYLE, defaults.paletteStyle)
        )
    }

    fun saveThemeSettings(settings: ThemeSettings) {
        val editor = prefs.edit()
            .putString(THEME_MODE, settings.mode.name)
            .putString(THEME_COLOR_SOURCE, settings.colorSource.name)
            .putString(THEME_PRESET_ID, settings.presetId.trim().ifEmpty { ThemeSettings().presetId })
            .putInt(THEME_CUSTOM_COLOR, settings.customColorArgb or 0xFF000000.toInt())
            .putString(THEME_PALETTE_STYLE, settings.paletteStyle.name)
        // Keep the legacy boolean meaningful for older callers without representing SYSTEM as a choice.
        if (settings.mode == ThemeMode.SYSTEM) editor.remove("dark_mode")
        else editor.putBoolean("dark_mode", settings.mode == ThemeMode.DARK)
        editor.apply()
    }

    private inline fun <reified T : Enum<T>> readThemeEnum(key: String, fallback: T): T =
        runCatching { enumValueOf<T>(prefs.getString(key, null).orEmpty()) }.getOrDefault(fallback)

    /** A boolean cannot express SYSTEM; callers that follow the device theme use getThemeSettings(). */
    fun isDarkMode(): Boolean = getThemeSettings().mode == ThemeMode.DARK

    fun setDarkMode(enabled: Boolean) {
        saveThemeSettings(getThemeSettings().copy(mode = if (enabled) ThemeMode.DARK else ThemeMode.LIGHT))
    }

    fun getDashboardCardIds(): List<String> =
        (prefs.getString("dashboard_card_order", "") ?: "")
            .split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }

    fun setDashboardCardIds(cardIds: List<String>) {
        prefs.edit()
            .putString("dashboard_card_order", cardIds.joinToString(","))
            .apply()
    }

    fun hasSeenPlanUsageHint(): Boolean =
        prefs.getBoolean("plan_usage_hint_seen", false)

    fun setPlanUsageHintSeen() {
        prefs.edit()
            .putBoolean("plan_usage_hint_seen", true)
            .apply()
    }

    fun hasSeenDashboardEditHint(): Boolean =
        prefs.getBoolean("dashboard_edit_hint_seen", false)

    fun setDashboardEditHintSeen() {
        prefs.edit()
            .putBoolean("dashboard_edit_hint_seen", true)
            .apply()
    }

    private data class SavedCredentials(val username: String, val password: String)

    private companion object {
        const val CREDENTIAL_USERNAME = "credential_username"
        const val CREDENTIAL_PASSWORD = "credential_password"
        const val SETTINGS_MIGRATED = "settings_migrated_v1"
        const val THEME_MODE = "theme_mode"
        const val THEME_COLOR_SOURCE = "theme_color_source"
        const val THEME_PRESET_ID = "theme_preset_id"
        const val THEME_CUSTOM_COLOR = "theme_custom_color_argb"
        const val THEME_PALETTE_STYLE = "theme_palette_style"
    }
}
