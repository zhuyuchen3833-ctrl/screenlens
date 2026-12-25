package com.screenlens.v2.ocr

import android.os.Looper
import com.google.mlkit.nl.languageid.LanguageIdentification
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

object LanguageIdentifier {
    private val client by lazy { LanguageIdentification.getClient() }
    private const val TIMEOUT_MS = 1200L

    val canWait: Boolean
        get() = try {
            Looper.myLooper() != Looper.getMainLooper()
        } catch (_: Throwable) {
            false
        }

    fun identify(text: String): String? {
        if (text.isBlank() || !canWait) return null
        val latch = CountDownLatch(1)
        var tag: String? = null
        try {
            client.identifyPossibleLanguages(text)
                .addOnSuccessListener { results ->
                    tag = results.firstOrNull()
                        ?.languageTag
                        ?.takeIf { it != "und" }
                        ?.substringBefore('-')
                        ?.lowercase()
                    latch.countDown()
                }
                .addOnFailureListener { latch.countDown() }
        } catch (_: Throwable) {
            return null
        }
        latch.await(TIMEOUT_MS, TimeUnit.MILLISECONDS)
        return tag
    }
}
