package com.flymero.mifimanager.data.repository

import java.security.MessageDigest
import java.util.Locale
import java.util.UUID

/** The public H5 request convention currently shared by all three configured plan providers. */
internal object PlanRequestSigning {
    // Protocol constant from the providers' public getSignData implementation, not an account secret.
    private const val SIGNING_SUFFIX = "ttu260915sslpJSk"

    fun orderParameters(
        rechargeNo: String,
        timeMillis: Long = System.currentTimeMillis(),
        nonce: String = UUID.randomUUID().toString().replace("-", "")
    ): Map<String, Any> {
        val input = "$rechargeNo$timeMillis$nonce$SIGNING_SUFFIX"
        val signature = MessageDigest.getInstance("MD5").digest(input.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }.uppercase(Locale.ROOT)
        return linkedMapOf("dev_no" to rechargeNo, "time" to timeMillis, "nonce" to nonce, "sign" to signature)
    }
}
