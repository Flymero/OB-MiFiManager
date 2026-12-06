package com.flymero.mifimanager.data.local

/** Encrypts credentials at the persistence boundary; failures must never fall back to plaintext. */
interface CredentialCipher {
    fun encrypt(plaintext: String): String
    fun decrypt(ciphertext: String): String
}
