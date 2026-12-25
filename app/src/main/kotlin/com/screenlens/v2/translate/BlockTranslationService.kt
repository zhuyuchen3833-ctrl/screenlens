package com.screenlens.v2.translate

import android.content.Context
import android.os.SystemClock
import java.util.concurrent.Executors

sealed interface BlockTranslationOutcome {
    data class Success(
        val translations: List<String>,
        val engineLabel: String,
        val latencyMs: Long,
        val cacheHits: Int,
    ) : BlockTranslationOutcome

    data class Failure(val message: String) : BlockTranslationOutcome
}

object BlockTranslationService {
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "v2-translate").apply { isDaemon = true }
    }

    fun translate(
        context: Context,
        blocks: List<String>,
        sourceLanguage: String,
        targetLanguage: String,
        onProgress: ((List<String>) -> Unit)? = null,
        isCancelled: (() -> Boolean)? = null,
        callback: (BlockTranslationOutcome) -> Unit,
    ) {
        val appCtx = context.applicationContext
        when (TranslationStore.engineChoice) {
            EngineChoice.OFFLINE -> translateOffline(appCtx, blocks, sourceLanguage, targetLanguage, onProgress, isCancelled, callback)
            EngineChoice.ONLINE -> translateOnline(appCtx, blocks, sourceLanguage, targetLanguage, onProgress, isCancelled, callback)
        }
    }

    private fun translateOffline(
        context: Context,
        blocks: List<String>,
        sourceLanguage: String,
        targetLanguage: String,
        onProgress: ((List<String>) -> Unit)?,
        isCancelled: (() -> Boolean)?,
        callback: (BlockTranslationOutcome) -> Unit,
    ) = executor.execute {
        val started = SystemClock.elapsedRealtime()
        try {
            Ct2PackManager.ensureBundled(context)
            val pack = Ct2PackManager.findPack(context, sourceLanguage, targetLanguage)
                ?: if (sourceLanguage == "auto") {
                    Ct2PackManager.scan(context).firstOrNull { it.targetLanguage == targetLanguage }
                } else {
                    null
                }
            if (pack == null) {
                val installed = Ct2PackManager.scan(context).joinToString(", ") { it.label }.ifBlank { "无" }
                callback(BlockTranslationOutcome.Failure("未找到 $sourceLanguage -> $targetLanguage 离线包（已安装：$installed）"))
                return@execute
            }

            val cache = TranslationCache.shared(context)
            val cacheEngine = "ct2:${pack.id}"
            // Leave skipped blocks empty so OverlayService NEVER draws a glass patch over text
            // that is already in the target language (e.g. Chinese blocks during en -> zh).
            val merged = MutableList(blocks.size) { "" }
            val pendingIndices = ArrayList<Int>()
            val pendingTexts = ArrayList<String>()
            val pendingKeys = ArrayList<String>()
            var cacheHits = 0

            for (i in blocks.indices) {
                val text = blocks[i]
                if (!LanguageRouter.needsTranslation(text, pack.sourceLanguage, pack.targetLanguage)) continue
                val key = TranslationCache.keyFor(text, pack.sourceLanguage, pack.targetLanguage, cacheEngine)
                val cached = cache.get(key)
                if (cached != null) {
                    merged[i] = cached
                    cacheHits++
                } else {
                    pendingIndices.add(i)
                    pendingTexts.add(text)
                    pendingKeys.add(key)
                }
            }

            if (isCancelled?.invoke() == true) return@execute

            if (pendingTexts.isEmpty()) {
                val ms = SystemClock.elapsedRealtime() - started
                callback(BlockTranslationOutcome.Success(merged, "CT2 ${pack.label} (cached)", ms, cacheHits))
                return@execute
            }

            // Immediately show all cached blocks before running the model on uncached ones.
            if (cacheHits > 0 && onProgress != null) onProgress(merged.toList())

            val engine = Ct2PackManager.getOrLoad(pack)
            val toCache = LinkedHashMap<String, String>(pendingTexts.size)
            for (pos in pendingIndices.indices) {
                if (isCancelled?.invoke() == true) {
                    if (toCache.isNotEmpty()) cache.putAll(toCache)
                    return@execute
                }
                val out = engine.translateBatch(listOf(pendingTexts[pos])).firstOrNull().orEmpty()
                if (out.isNotBlank()) {
                    merged[pendingIndices[pos]] = out
                    toCache[pendingKeys[pos]] = out
                    // Show each translated block the moment it finishes instead of waiting for the whole screen.
                    if (onProgress != null && pos < pendingIndices.lastIndex) {
                        onProgress(merged.toList())
                    }
                }
            }
            if (toCache.isNotEmpty()) cache.putAll(toCache)
            if (isCancelled?.invoke() == true) return@execute

            val ms = SystemClock.elapsedRealtime() - started
            callback(BlockTranslationOutcome.Success(merged, "CT2 ${pack.label}", ms, cacheHits))
        } catch (t: Throwable) {
            callback(BlockTranslationOutcome.Failure("离线翻译失败: ${t.message ?: t}"))
        }
    }

    private fun translateOnline(
        context: Context,
        blocks: List<String>,
        sourceLanguage: String,
        targetLanguage: String,
        onProgress: ((List<String>) -> Unit)?,
        isCancelled: (() -> Boolean)?,
        callback: (BlockTranslationOutcome) -> Unit,
    ) = executor.execute {
        val started = SystemClock.elapsedRealtime()
        val cfg = TranslationStore.onlineConfig()
        if (!cfg.isComplete) {
            callback(BlockTranslationOutcome.Failure("在线 API 未配置（请先填写 Base URL、Key、Model）"))
            return@execute
        }

        val cache = TranslationCache.shared(context)
        // Leave skipped blocks empty so OverlayService never covers same-language text.
        val merged = MutableList(blocks.size) { "" }
        val pendingIndices = ArrayList<Int>()
        val pendingTexts = ArrayList<String>()
        val pendingKeys = ArrayList<String>()
        var cacheHits = 0

        for (i in blocks.indices) {
            val text = blocks[i]
            if (!LanguageRouter.needsTranslation(text, sourceLanguage, targetLanguage)) continue
            val key = TranslationCache.keyFor(text, sourceLanguage, targetLanguage, "online")
            val cached = cache.get(key)
            if (cached != null) {
                merged[i] = cached
                cacheHits++
            } else {
                pendingIndices.add(i)
                pendingTexts.add(text)
                pendingKeys.add(key)
            }
        }

        if (isCancelled?.invoke() == true) return@execute

        if (pendingTexts.isEmpty()) {
            val ms = SystemClock.elapsedRealtime() - started
            callback(BlockTranslationOutcome.Success(merged, "${cfg.model} (cached)", ms, cacheHits))
            return@execute
        }

        if (cacheHits > 0 && onProgress != null) onProgress(merged.toList())

        val toCache = LinkedHashMap<String, String>()
        val outcome = try {
            val (outputs, _) = BlockTranslator().translateSync(
                config = cfg,
                blocks = pendingTexts,
                sourceLanguage = sourceLanguage,
                targetLanguage = targetLanguage,
                onElement = if (onProgress != null) {
                    { pos, translated ->
                        if (isCancelled?.invoke() != true && pos in pendingIndices.indices) {
                            merged[pendingIndices[pos]] = translated
                            toCache[pendingKeys[pos]] = translated
                            onProgress(merged.toList())
                        }
                    }
                } else {
                    null
                },
                isCancelled = isCancelled,
            )
            if (isCancelled?.invoke() == true) {
                if (toCache.isNotEmpty()) cache.putAll(toCache)
                return@execute
            }
            for (pos in pendingIndices.indices) {
                val out = outputs.getOrNull(pos).orEmpty()
                if (out.isNotBlank()) {
                    merged[pendingIndices[pos]] = out
                    toCache[pendingKeys[pos]] = out
                }
            }
            cache.putAll(toCache)
            val ms = SystemClock.elapsedRealtime() - started
            BlockTranslationOutcome.Success(merged, cfg.model, ms, cacheHits)
        } catch (t: Throwable) {
            if (toCache.isNotEmpty()) cache.putAll(toCache)
            if (isCancelled?.invoke() == true) return@execute
            BlockTranslationOutcome.Failure("在线翻译失败: ${t.message ?: t}")
        }
        callback(outcome)
    }
}
