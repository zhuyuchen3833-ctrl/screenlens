package com.screenlens.v2.translate

import android.content.Context
import java.io.File
import java.util.concurrent.Executors

/**
 * Manages built-in and imported CTranslate2 packs (`model.bin`, `*_vocabulary.*`, `source.spm`)
 * and caches live native [Ct2Engine] handles with an LRU cap of 2 directions.
 */
object Ct2PackManager {

    private const val ASSET_ROOT = "packs"
    private const val MAX_CACHED = 2
    private const val COPY_BUFFER = 1 shl 20

    class Ct2Engine(
        val packId: String,
        val sourceLanguage: String,
        val targetLanguage: String,
        val tokenizer: UnigramTokenizer,
        private val handle: Long,
    ) {
        @Volatile
        private var closed = false

        fun translateBatch(
            texts: List<String>,
            beamSize: Int = 1,
            repetitionPenalty: Float = 1.05f,
            maxDecodingLength: Int = 128,
        ): List<String> {
            if (closed || texts.isEmpty()) return List(texts.size) { "" }
            val encoded = Array(texts.size) { i -> tokenizer.encodePieces(texts[i], appendEos = true) }
            val nonEmptyIndices = ArrayList<Int>(texts.size)
            val batch = ArrayList<Array<String>>(texts.size)
            for (i in texts.indices) {
                if (encoded[i].isNotEmpty()) {
                    nonEmptyIndices.add(i)
                    batch.add(encoded[i])
                }
            }
            if (batch.isEmpty()) return List(texts.size) { "" }

            val outputs = Ct2Native.nativeTranslateBatch(
                handle = handle,
                sources = batch.toTypedArray(),
                beamSize = beamSize,
                repetitionPenalty = repetitionPenalty,
                maxDecodingLength = maxDecodingLength,
            )
            val result = MutableList(texts.size) { "" }
            for (pos in nonEmptyIndices.indices) {
                val tokens = outputs.getOrNull(pos) ?: emptyArray()
                result[nonEmptyIndices[pos]] = tokenizer.decodePieces(tokens)
            }
            return result
        }

        fun close() {
            if (closed) return
            closed = true
            Ct2Native.nativeClose(handle)
        }
    }

    data class InstalledPack(
        val id: String,
        val sourceLanguage: String,
        val targetLanguage: String,
        val dir: File,
    ) {
        val label: String get() = "$sourceLanguage -> $targetLanguage"
    }

    private val cache = LinkedHashMap<String, Ct2Engine>(4, 0.75f, true)
    private val warmExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "v2-ct2-warmup").apply { isDaemon = true }
    }

    fun bundledIds(context: Context): List<String> =
        runCatching { context.assets.list(ASSET_ROOT)?.toList().orEmpty() }
            .getOrDefault(emptyList())
            .sorted()

    fun ensureBundled(context: Context, onStatus: ((String) -> Unit)? = null) {
        val ids = bundledIds(context)
        if (ids.isEmpty()) return
        val packsRoot = File(context.filesDir, "packs")
        for (id in ids) {
            val assetNames = runCatching { context.assets.list("$ASSET_ROOT/$id")?.toList().orEmpty() }
                .getOrDefault(emptyList())
            if (assetNames.isEmpty()) continue
            val dir = File(packsRoot, id)
            if (!dir.isDirectory && !dir.mkdirs()) continue
            for (name in assetNames) {
                val path = "$ASSET_ROOT/$id/$name"
                val size = runCatching { context.assets.openFd(path).use { it.length } }.getOrNull() ?: continue
                val target = File(dir, name)
                if (target.isFile && target.length() == size) continue
                onStatus?.invoke("正在解压离线包 $id/$name ...")
                val tmp = File(dir, "$name.tmp")
                context.assets.open(path).use { input ->
                    tmp.outputStream().use { output ->
                        val buf = ByteArray(COPY_BUFFER)
                        while (true) {
                            val r = input.read(buf)
                            if (r <= 0) break
                            output.write(buf, 0, r)
                        }
                    }
                }
                if (target.exists()) target.delete()
                tmp.renameTo(target)
            }
        }
        onStatus?.invoke("")
    }

    fun scan(context: Context): List<InstalledPack> {
        val root = File(context.filesDir, "packs")
        if (!root.isDirectory) return emptyList()
        return root.listFiles().orEmpty()
            .filter { it.isDirectory }
            .mapNotNull { dir ->
                val parts = dir.name.split('-')
                if (parts.size != 2 || parts[0].isBlank() || parts[1].isBlank()) return@mapNotNull null
                val hasModel = File(dir, "model.bin").isFile
                val hasSpm = File(dir, "source.spm").isFile
                val hasVocab = dir.list()?.any { it.contains("vocabulary") } == true
                if (!hasModel || !hasSpm || !hasVocab) return@mapNotNull null
                InstalledPack(dir.name, parts[0], parts[1], dir)
            }
            .sortedBy { it.id }
    }

    fun findPack(context: Context, sourceLanguage: String, targetLanguage: String): InstalledPack? {
        val all = scan(context)
        return all.firstOrNull { it.sourceLanguage == sourceLanguage && it.targetLanguage == targetLanguage }
    }

    fun getOrLoad(pack: InstalledPack): Ct2Engine {
        var evicted: Ct2Engine? = null
        val loaded: Ct2Engine
        synchronized(cache) {
            cache[pack.id]?.let { return it }
            val spmFile = File(pack.dir, "source.spm")
            val tokenizer = UnigramTokenizer(SentencePieceModel.parse(spmFile.readBytes()))
            val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
            val handle = Ct2Native.nativeLoad(pack.dir.absolutePath, threads)
            if (handle == 0L) throw IllegalStateException("Failed to load CT2 pack ${pack.id}")
            loaded = Ct2Engine(pack.id, pack.sourceLanguage, pack.targetLanguage, tokenizer, handle)
            cache[pack.id] = loaded
            if (cache.size > MAX_CACHED) {
                val eldestKey = cache.keys.firstOrNull()
                if (eldestKey != null) evicted = cache.remove(eldestKey)
            }
        }
        evicted?.let { runCatching { it.close() } }
        return loaded
    }

    fun warmUpAsync(context: Context, sourceLanguage: String, targetLanguage: String) {
        val appCtx = context.applicationContext
        warmExecutor.execute {
            runCatching {
                ensureBundled(appCtx)
                val installed = scan(appCtx)
                val target = installed.firstOrNull {
                    it.sourceLanguage == sourceLanguage && it.targetLanguage == targetLanguage
                } ?: installed.firstOrNull()
                if (target != null) getOrLoad(target)
            }
        }
    }

    fun clearCache() {
        val all = synchronized(cache) {
            val copy = cache.values.toList()
            cache.clear()
            copy
        }
        all.forEach { runCatching { it.close() } }
    }
}
