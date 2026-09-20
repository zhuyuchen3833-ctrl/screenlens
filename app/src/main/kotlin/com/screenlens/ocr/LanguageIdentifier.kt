package com.screenlens.ocr

import android.os.Looper
import com.google.mlkit.nl.languageid.LanguageIdentification
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Which language a piece of text is in, answered by a statistical model rather than by counting
 * characters.
 *
 * **Why this exists.** Counting characters in Unicode ranges is free and instant and cannot tell
 * Chinese from Japanese: they share Han characters, and Japanese writes much of its content with
 * them. Both ways of guessing from script alone failed visibly - the kanji-only "東京駅" was read as
 * Chinese and left untranslated, and on a mixed screen Chinese blocks were read as Japanese and
 * handed to a Japanese model, which produced fluent output nobody asked for.
 *
 * **The main-thread guard is the whole reason this class is usable.** ML Kit delivers its callbacks
 * on the main thread. Waiting for one from the main thread is waiting on itself, and the first
 * version of this class did exactly that from the result card and hung the app. So it refuses: on the
 * main thread it returns null at once, the caller falls back to the character heuristic, and a
 * scheduling mistake degrades into a slightly worse guess instead of a frozen screen.
 *
 * **Possible languages, not the confident one.** identifyLanguage applies a confidence threshold and
 * answers "und" below it, which is what it does for the short strings a screen is full of -
 * "打开设置" is four characters and came back undetermined. The ranked list has no such threshold.
 */
object LanguageIdentifier {

    private val client by lazy { LanguageIdentification.getClient() }

    private const val TIMEOUT_MS = 1500L

    /** True when a worker thread is asking, which is the only case where waiting is safe. */
    val canWait: Boolean
        get() = Looper.myLooper() != Looper.getMainLooper()

    /**
     * The language tag for [text] reduced to its language part, or null when it cannot be determined,
     * when the model does not answer in time, or when this is called from the main thread.
     */
    fun identify(text: String): String? {
        if (text.isBlank()) return null
        // Never wait for a callback that would be delivered to the thread doing the waiting.
        if (!canWait) return null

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
        } catch (t: Throwable) {
            return null
        }

        latch.await(TIMEOUT_MS, TimeUnit.MILLISECONDS)
        return tag
    }
}
