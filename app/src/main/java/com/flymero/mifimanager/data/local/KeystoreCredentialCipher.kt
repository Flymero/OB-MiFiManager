package com.flymero.mifimanager.data.local

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.UnrecoverableKeyException
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class KeystoreCredentialCipher @Inject constructor() : CredentialCipher {
    private val keyStore by lazy { KeyStore.getInstance(PROVIDER).apply { load(null) } }

    @Synchronized
    override fun encrypt(plaintext: String): String = withUsableKey {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, existingKey() ?: createKey())
        cipher.updateAAD(ASSOCIATED_DATA)
        val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        require(cipher.iv.size == IV_BYTES)
        "v1:${encode(cipher.iv)}:${encode(ciphertext)}"
    }

    @Synchronized
    override fun decrypt(ciphertext: String): String = withUsableKey {
        val parts = ciphertext.split(':')
        require(parts.size == 3 && parts[0] == "v1") { "Invalid credential format" }
        val iv = Base64.getDecoder().decode(parts[1])
        val encrypted = Base64.getDecoder().decode(parts[2])
        require(iv.size == IV_BYTES && encrypted.size >= TAG_BITS / 8) { "Invalid credential payload" }
        // A missing key must invalidate the saved record, never silently create a replacement.
        val key = existingKey() ?: throw GeneralSecurityException("Credential key is unavailable")
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(ASSOCIATED_DATA)
        String(cipher.doFinal(encrypted), Charsets.UTF_8)
    }

    private fun <T> withUsableKey(block: () -> T): T = try {
        block()
    } catch (error: KeyPermanentlyInvalidatedException) {
        // The failed read still reaches DataStoreHelper, which clears credentials and returns to login.
        // Removing only an unusable key lets a later explicit login create a fresh one.
        runCatching { keyStore.deleteEntry(KEY_ALIAS) }
        throw error
    } catch (error: UnrecoverableKeyException) {
        runCatching { keyStore.deleteEntry(KEY_ALIAS) }
        throw error
    }

    private fun existingKey(): SecretKey? = keyStore.getKey(KEY_ALIAS, null) as? SecretKey

    private fun createKey(): SecretKey = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).run {
        init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        generateKey()
    }

    private fun encode(value: ByteArray): String = Base64.getEncoder().encodeToString(value)

    private companion object {
        const val PROVIDER = "AndroidKeyStore"
        const val KEY_ALIAS = "mifi_login_credentials_v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
        val ASSOCIATED_DATA = "OB-MiFiManager.credentials.v1".toByteArray(Charsets.UTF_8)
    }
}
