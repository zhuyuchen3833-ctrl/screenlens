package com.screenlens.translate

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * A persistent least-recently-used translation cache.
 *
 * Brief 4.4 requires caching keyed by (normalised source text, source language, target language,
 * engine id) so identical text is never translated twice. Persistence matters because the online
 * engine costs the user money and quota, and the same screen text is often recognised repeatedly.
 */
class TranslationCache(context: Context, private val maxEntries: Int = 200) {

    private val file = File(context.filesDir, FILE_NAME)
    private val entries = LinkedHashMap<String, String>()

    init {
        load()
    }

    fun get(key: String): String? {
        val value = entries.remove(key) ?: return null
        // Re-insert at the end: LinkedHashMap with access-order semantics done by hand.
        entries[key] = value
        return value
    }

    fun put(key: String, value: String) {
        entries.remove(key)
        entries[key] = value
        while (entries.size > maxEntries) {
            val oldest = entries.keys.firstOrNull() ?: break
            entries.remove(oldest)
        }
        save()
    }

    val size: Int get() = entries.size

    fun clear() {
        entries.clear()
        save()
    }

    private fun load() {
        runCatching {
            if (!file.isFile) return
            val root = JSONObject(file.readText())
            val keys = root.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                entries[key] = root.getString(key)
            }
        }
    }

    private fun save() {
        runCatching {
            val root = JSONObject()
            for ((key, value) in entries) root.put(key, value)
            file.writeText(root.toString())
        }
    }

    companion object {
        private const val FILE_NAME = "translation_cache.json"

        /**
         * Normalisation is deliberately conservative: whitespace is collapsed and the text trimmed,
         * but case is preserved, because lower-casing is wrong for some scripts and languages.
         */
        fun keyFor(text: String, sourceLanguage: String, targetLanguage: String, engineId: String): String {
            val normalised = text.trim().replace(Regex("\\s+"), " ")
            return sha256(normalised + "|" + sourceLanguage + "|" + targetLanguage + "|" + engineId)
        }

        private fun sha256(value: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
            return digest.digest(value.toByteArray(Charsets.UTF_8))
                .joinToString("") { byte -> "%02x".format(byte) }
        }
    }
}
