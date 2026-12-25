package com.screenlens.v2.translate

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Executors

class TranslationCache(context: Context, private val maxEntries: Int = 2000) {
    private val file = File(context.applicationContext.filesDir, FILE_NAME)
    private val tempFile = File(context.applicationContext.filesDir, "$FILE_NAME.tmp")
    private val entries = LinkedHashMap<String, String>()

    init {
        load()
    }

    @Synchronized
    fun get(key: String): String? {
        val value = entries.remove(key) ?: return null
        entries[key] = value
        return value
    }

    @Synchronized
    fun putAll(newEntries: Map<String, String>) {
        if (newEntries.isEmpty()) return
        for ((k, v) in newEntries) {
            entries.remove(k)
            entries[k] = v
            while (entries.size > maxEntries) {
                val oldest = entries.keys.firstOrNull() ?: break
                entries.remove(oldest)
            }
        }
        val root = JSONObject()
        for ((k, v) in entries) root.put(k, v)
        val snapshot = root.toString()
        ioExecutor.execute { saveSnapshot(snapshot) }
    }

    val size: Int
        @Synchronized get() = entries.size

    @Synchronized
    fun clear() {
        entries.clear()
        saveSnapshot("{}")
    }

    private fun load() {
        synchronized(this) {
            runCatching {
                if (!file.isFile) return
                val root = JSONObject(file.readText())
                val keys = root.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    entries[k] = root.getString(k)
                }
            }
        }
    }

    private fun saveSnapshot(snapshot: String) {
        synchronized(fileLock) {
            runCatching {
                tempFile.writeText(snapshot)
                if (!tempFile.renameTo(file)) {
                    file.writeText(snapshot)
                    tempFile.delete()
                }
            }
        }
    }

    companion object {
        private const val FILE_NAME = "translation_cache_v2.json"
        private val WHITESPACE = Regex("\\s+")
        private val fileLock = Any()
        private val ioExecutor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "v2-cache-io").apply { isDaemon = true }
        }

        @Volatile
        private var instance: TranslationCache? = null

        fun shared(context: Context): TranslationCache =
            instance ?: synchronized(this) {
                instance ?: TranslationCache(context.applicationContext).also { instance = it }
            }

        fun keyFor(text: String, src: String, dst: String, engineId: String): String {
            val norm = text.trim().replace(WHITESPACE, " ")
            val digest = MessageDigest.getInstance("SHA-256")
            return digest.digest("$norm|$src|$dst|$engineId".toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
        }
    }
}
