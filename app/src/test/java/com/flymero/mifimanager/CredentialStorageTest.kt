package com.flymero.mifimanager

import android.content.ContextWrapper
import android.content.SharedPreferences
import com.flymero.mifimanager.data.local.DataStoreHelper
import java.lang.reflect.Proxy
import org.junit.Assert.*
import org.junit.Test

class CredentialStorageTest {
    private val files = mutableMapOf<String, MemoryPreferences>()
    private val context = object : ContextWrapper(null) {
        override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = file(requireNotNull(name)).proxy
    }
    private val cipher = TestCredentialCipher()
    private fun file(name: String) = files.getOrPut(name) { MemoryPreferences() }
    private fun store() = DataStoreHelper(context, cipher)

    private fun seedLegacy(remember: Boolean = true) {
        file("mifi_prefs").values.putAll(mapOf(
            "username" to "legacy-user", "password" to "legacy-secret", "remember" to remember,
            "recharge_no" to " recharge-123 ", "dark_mode" to true,
            "dashboard_card_order" to "signal,battery", "plan_usage_hint_seen" to true,
            "dashboard_edit_hint_seen" to true, "auto_login_suppressed" to true
        ))
    }

    private fun assertNoSavedCredentials(data: DataStoreHelper) {
        assertFalse(data.hasSavedCredentials())
        assertFalse(data.shouldRemember())
        assertFalse(data.canAutoLogin())
        assertEquals("", data.getSavedUsername())
        assertEquals("", data.getSavedPassword())
        assertFalse(file("mifi_credentials").values.containsKey("credential_password"))
        assertFalse(file("mifi_prefs").values.containsKey("password"))
    }

    @Test fun successfulSaveStoresOnlyCiphertextAndPreservesSettings() {
        val data = store()
        data.setDarkMode(true)
        assertTrue(data.saveCredentials("user", "secret", " card "))
        val encrypted = file("mifi_credentials").values["credential_password"] as String
        assertNotEquals("secret", encrypted)
        assertEquals("secret", data.getSavedPassword())
        assertEquals("user", data.getSavedUsername())
        assertEquals("card", data.getSavedRechargeNo())
        assertTrue(data.isDarkMode())
        assertTrue(data.canAutoLogin())
        assertFalse(files.values.any { it.values.values.contains("secret") })
        assertFalse(file("mifi_prefs").values.containsKey("remember"))
    }

    @Test fun firstCredentialReadMigratesAndRemovesLegacyPlaintext() {
        seedLegacy()
        val data = store()
        assertTrue(data.hasSavedCredentials())
        assertEquals("legacy-user", data.getSavedUsername())
        assertEquals("legacy-secret", data.getSavedPassword())
        assertFalse(file("mifi_prefs").values.containsKey("password"))
        assertFalse(file("mifi_prefs").values.containsKey("username"))
        assertFalse(file("mifi_prefs").values.containsKey("remember"))
        assertFalse(files.values.any { it.values.values.contains("legacy-secret") })
        assertEquals("recharge-123", data.getSavedRechargeNo())
        assertTrue(data.isDarkMode())
        assertEquals(listOf("signal", "battery"), data.getDashboardCardIds())
        assertTrue(data.hasSeenPlanUsageHint())
        assertTrue(data.hasSeenDashboardEditHint())
        assertFalse(data.canAutoLogin())
        data.allowAutoLogin()
        assertTrue(data.canAutoLogin())
    }

    @Test fun legacyPasswordWithoutRememberFlagIsDeletedInsteadOfMigrated() {
        seedLegacy(remember = false)
        val data = store()
        assertNoSavedCredentials(data)
        assertEquals("recharge-123", data.getSavedRechargeNo())
        assertTrue(data.isDarkMode())
    }

    @Test fun failedEncryptionNeverFallsBackToPlaintextOrOldSavedCredentials() {
        val data = store()
        data.setDarkMode(true)
        assertTrue(data.saveCredentials("old-user", "old-secret", "old-card"))
        cipher.rejectEncryption = true
        assertFalse(data.saveCredentials("new-user", "new-secret", "new-card"))
        assertNoSavedCredentials(data)
        assertEquals("new-card", data.getSavedRechargeNo())
        assertTrue(data.isDarkMode())
        assertFalse(files.values.any { it.values.values.contains("new-secret") })
    }

    @Test fun failedLegacyMigrationDeletesPasswordButKeepsRechargeAndTheme() {
        seedLegacy()
        cipher.rejectEncryption = true
        val data = store()
        assertNoSavedCredentials(data)
        assertEquals("recharge-123", data.getSavedRechargeNo())
        assertTrue(data.isDarkMode())
    }

    @Test fun unavailableKeyClearsCredentialsAndRequiresManualLogin() {
        val data = store()
        data.setDarkMode(true)
        assertTrue(data.saveCredentials("user", "secret", "card"))
        cipher.rejectDecryption = true
        assertNoSavedCredentials(data)
        assertEquals("card", data.getSavedRechargeNo())
        assertTrue(data.isDarkMode())
    }

    @Test fun damagedCiphertextCannotFallBackToStaleLegacyPassword() {
        val data = store()
        assertTrue(data.saveCredentials("user", "secret", "card"))
        file("mifi_credentials").values["credential_password"] = "damaged"
        seedLegacy()
        assertNoSavedCredentials(data)
        assertEquals("card", data.getSavedRechargeNo())
    }

    @Test fun lostKeyAfterProcessRestartDoesNotRecreateAUsableCredential() {
        val data = store()
        assertTrue(data.saveCredentials("user", "secret", "card"))
        val restoredWithoutKey = DataStoreHelper(context, TestCredentialCipher())
        assertNoSavedCredentials(restoredWithoutKey)
        assertEquals("card", restoredWithoutKey.getSavedRechargeNo())
    }

    @Test fun failedPersistentWriteReportsFailureAndClearsCredentialRecord() {
        val data = store()
        file("mifi_credentials").commitSucceeds = false
        assertFalse(data.saveCredentials("user", "secret", "card"))
        assertNoSavedCredentials(data)
        assertEquals("card", data.getSavedRechargeNo())
    }

    @Test fun settingsMigrationDoesNotOverwriteNewSettingsOrResurrectClearedRecharge() {
        seedLegacy()
        file("mifi_settings").values.putAll(mapOf("recharge_no" to "new-card", "dark_mode" to false))
        val data = store()
        assertEquals("new-card", data.getSavedRechargeNo())
        assertFalse(data.isDarkMode())
        data.clearCredentials()
        val recreated = store()
        assertNoSavedCredentials(recreated)
        assertEquals("", recreated.getSavedRechargeNo())
        assertFalse(recreated.isDarkMode())
    }

    @Test fun suppressingAutoLoginRetainsPasswordUntilUserExplicitlyClearsIt() {
        val data = store()
        assertTrue(data.saveCredentials("user", "secret", "card"))
        data.suppressAutoLogin()
        assertFalse(store().canAutoLogin())
        assertEquals("secret", data.getSavedPassword())
        data.allowAutoLogin()
        assertTrue(data.canAutoLogin())
        data.clearLoginCredentials()
        assertNoSavedCredentials(data)
        assertEquals("card", data.getSavedRechargeNo())
    }

    private class MemoryPreferences {
        val values = mutableMapOf<String, Any?>()
        var commitSucceeds = true
        val proxy = Proxy.newProxyInstance(SharedPreferences::class.java.classLoader, arrayOf(SharedPreferences::class.java)) { _, method, args ->
            when (method.name) {
                "edit" -> editor()
                "getString", "getBoolean" -> values[args!![0]] ?: args[1]
                "contains" -> values.containsKey(args!![0])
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
                    "putString", "putBoolean" -> { changes[args!![0] as String] = args[1]; editor }
                    "remove" -> { changes[args!![0] as String] = null; editor }
                    "apply" -> { applyChanges(); null }
                    "commit" -> { applyChanges(); commitSucceeds }
                    else -> editor
                }
            } as SharedPreferences.Editor
            return editor
        }
    }
}
