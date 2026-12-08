package com.flymero.mifimanager

import com.flymero.mifimanager.data.local.CredentialCipher
import java.security.GeneralSecurityException
import java.util.UUID

/** Test-only tokens model encryption without AndroidKeyStore or a production plaintext fallback. */
class TestCredentialCipher : CredentialCipher {
    var rejectEncryption = false
    var rejectDecryption = false
    private val plaintextByToken = mutableMapOf<String, String>()

    @Synchronized
    override fun encrypt(plaintext: String): String {
        if (rejectEncryption) throw GeneralSecurityException("Synthetic encryption failure")
        val token = "test-cipher:${UUID.randomUUID()}"
        plaintextByToken[token] = plaintext
        return token
    }

    @Synchronized
    override fun decrypt(ciphertext: String): String {
        if (rejectDecryption) throw GeneralSecurityException("Synthetic unavailable key")
        return plaintextByToken[ciphertext] ?: throw GeneralSecurityException("Synthetic invalid ciphertext")
    }
}
