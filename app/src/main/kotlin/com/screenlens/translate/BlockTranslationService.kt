package com.screenlens.translate

import android.content.Context
import android.os.SystemClock
import com.screenlens.diagnostics.LongPressRecorder
import com.screenlens.translate.offline.InstalledPacks
import com.screenlens.translate.offline.OfflineEngineFactory
import java.util.concurrent.Executors

/**
 * Translates a screen's blocks with whichever engine the user chose.
 *
 * The two engines need completely different strategies:
 *
 *  - **Online** translates the whole screen in one request. The blocks are numbered, sent together,
 *    and the reply is matched back by position; a reply of the wrong length is refused, because
 *    pairing a translation with the wrong box is worse than drawing nothing.
 *  - **Offline** translates one block at a time, because that is what the model does. No numbering and
 *    no matching are involved: block *n* in produces translation *n* out, so the correspondence is
 *    exact by construction rather than by validation. The cost is many more forward passes, which is
 *    why the online engine is still preferable when there is a network.
 */
object BlockTranslationService {

    fun translate(
        context: Context,
        blocks: List<String>,
        sourceLanguage: String,
        targetLanguage: String,
        callback: (BlockTranslationOutcome) -> Unit,
    ) {
        when (TranslationStore.engineChoice) {
            TranslationEngineChoice.ONLINE ->
                translateOnline(blocks, sourceLanguage, targetLanguage, callback)

            TranslationEngineChoice.OFFLINE ->
                translateOffline(context, blocks, sourceLanguage, targetLanguage, callback)
        }
    }

    /**
     * Sends only the blocks that need translating, and puts the rest back afterwards.
     *
     * The same rule as offline, and for the same reason: a screen that mixes an English interface with
     * Chinese content should have its Chinese left alone. Sending those blocks anyway is not a no-op -
     * the model answers with something else, and the user sees Chinese text confidently rewritten -
     * and it also costs tokens for text nobody asked to change.
     *
     * Filtering here rather than in the engine keeps the engines symmetric: both receive the whole
     * screen and both return one translation per block, so nothing downstream can tell which one ran.
     */
    private fun translateOnline(
        blocks: List<String>,
        sourceLanguage: String,
        targetLanguage: String,
        callback: (BlockTranslationOutcome) -> Unit,
    ) = executor.execute {
        val alreadyThere = blocks.map { block ->
            !LanguageRouter.needsTranslation(block, sourceLanguage, targetLanguage)
        }
        val toSend = blocks.filterIndexed { index, _ -> !alreadyThere[index] }
        val indices = blocks.indices.filter { !alreadyThere[it] }

        if (toSend.isEmpty()) {
            callback(
                BlockTranslationOutcome.Success(
                    translations = blocks,
                    engineLabel = TranslationStore.onlineConfig().model + " (nothing to do)",
                    latencyMs = 0L,
                ),
            )
            return@execute
        }

        BlockTranslator(
            configProvider = { TranslationStore.onlineConfig() },
        ).translateBlocks(toSend, sourceLanguage, targetLanguage) { outcome ->
            when (outcome) {
                is BlockTranslationOutcome.Success -> {
                    val merged = blocks.toMutableList()
                    indices.forEachIndexed { position, originalIndex ->
                        outcome.translations.getOrNull(position)?.let { merged[originalIndex] = it }
                    }
                    callback(
                        BlockTranslationOutcome.Success(
                            translations = merged,
                            engineLabel = outcome.engineLabel,
                            latencyMs = outcome.latencyMs,
                        ),
                    )
                }

                is BlockTranslationOutcome.Failure -> callback(outcome)
            }
        }
    }

    private fun translateOffline(
        context: Context,
        blocks: List<String>,
        sourceLanguage: String,
        targetLanguage: String,
        callback: (BlockTranslationOutcome) -> Unit,
    ) {
        // The pack is chosen by direction, not by whichever one the user last picked. A fixed
        // direction that does not match the screen is worse than no translation at all, because the
        // output is fluent and wrong.
        // A direction is never faked. Settling for a pack with the same source but a different target
        // would produce a fluent translation into a language nobody asked for, while the interface
        // reported the one that was requested. Two hops, though, is a real answer to a real gap.
        // A pinned pair is a preference, not a cage. It is tried first, and if it cannot serve this
        // screen - a Japanese page while English-Chinese is pinned - everything installed is tried
        // instead. Refusing because of a setting the user made earlier, while the right pack sits on
        // disk, makes the app look broken for no reason the user can see.
        // The direction was already resolved by the router, so the search here is exact. The second
        // attempt exists only so that a stale pin can never make a screen untranslatable.
        val all = InstalledPacks.scan(context)
        var route = InstalledPacks.findRoute(all, sourceLanguage, targetLanguage)

        // The source could not be determined - a screen with one block of text, or text too short to
        // classify. The destination is still known, so a pack that produces it is a better answer than
        // nothing: the text goes through a model for the right output language, and the worst case is
        // that it was already in that language. Failing here made a single untranslatable-looking
        // screen look like the whole feature was broken.
        if (route == null && sourceLanguage == "auto") {
            all.firstOrNull { it.targetLanguage == targetLanguage }?.let { guess ->
                route = InstalledPacks.Route(listOf(guess), null)
                LongPressRecorder.record(
                    context,
                    "offline_guessed_direction " + guess.label + " (source undetected)",
                )
            }
        }

        if (route == null) {
            val available = if (all.isEmpty()) {
                "No offline pack is installed."
            } else {
                "Installed: " + all.joinToString(", ") { it.label } + ". " +
                    InstalledPacks.missingLink(all, sourceLanguage, targetLanguage)
            }
            callback(
                BlockTranslationOutcome.Failure(
                    TranslationFailure.NO_PACK,
                    "No offline route from " + sourceLanguage + " to " + targetLanguage + ". " +
                        available + " Switch the engine to online, or install the pack.",
                ),
            )
            return
        }

        executor.execute {
            val started = SystemClock.elapsedRealtime()
            var carried = blocks
            var skipped = 0
            var failure: BlockTranslationOutcome.Failure? = null

            // Each hop translates the previous hop's output. The block correspondence survives because
            // every hop is per-block, which is also why a pivot here does not need the numbering trick
            // the online engine uses.
            for (pack in route.packs) {
                val engine = OfflineEngineFactory.create(pack)
                val translations = ArrayList<String>(carried.size)
                var hopFailed = false

                for (text in carried) {
                    // Already in the language being produced: leave it alone. On a screen that mixes
                    // an English interface with Chinese content, translating the Chinese blocks into
                    // Chinese is not a no-op - it is a request the model answers with something else.
                    if (!LanguageRouter.needsTranslation(
                            text,
                            pack.sourceLanguage,
                            pack.targetLanguage,
                        )
                    ) {
                        translations.add(text)
                        skipped++
                        continue
                    }

                    val outcome = engine.translateBlocking(
                        TranslationRequest(
                            text = text,
                            sourceLanguage = pack.sourceLanguage,
                            targetLanguage = pack.targetLanguage,
                        ),
                    )
                    when (outcome) {
                        is TranslationOutcome.Success ->
                            translations.add(outcome.result.translatedText)

                        is TranslationOutcome.Failure -> {
                            // A block with nothing translatable in it - an icon read as a glyph, a bare
                            // number, a punctuation mark - legitimately produces no output. Offline
                            // translation is per block, so that block can be left alone while the rest
                            // of the screen is translated. Aborting the whole screen over one such
                            // block would mean the feature usually does nothing at all.
                            if (outcome.reason == TranslationFailure.ENGINE_ERROR &&
                                outcome.message.contains("no output")
                            ) {
                                translations.add("")
                                skipped++
                            } else {
                                failure = BlockTranslationOutcome.Failure(outcome.reason, outcome.message)
                                hopFailed = true
                                break
                            }
                        }
                    }
                }

                if (hopFailed) break
                carried = translations
            }

            val hopFailure = failure
            if (hopFailure != null) {
                callback(hopFailure)
                return@execute
            }
            val translations = carried

            // If the text on screen is not in the language the chosen pack starts from, the model is
            // being asked to translate something it was never trained on, and it answers confidently
            // anyway. Saying so is the difference between "the translation is bad" and "the direction
            // is wrong", which look identical from the output.
            val firstPack = route.packs.first()
            val looksWrong = !LanguageRouter.looksLike(blocks.joinToString(" "), firstPack.sourceLanguage) &&
                LanguageRouter.scriptsAreDistinguishable(
                    firstPack.sourceLanguage,
                    firstPack.targetLanguage,
                )

            callback(
                BlockTranslationOutcome.Success(
                    translations = translations,
                    // A pivot is stated rather than hidden: two models in sequence is measurably worse
                    // than one, and the user is entitled to know which they got.
                    engineLabel = "OPUS-MT " +
                        route.packs.joinToString(" then ") { it.label } +
                        (if (route.pivot != null) " via " + route.pivot else "") +
                        (if (skipped > 0) " (" + skipped + " skipped)" else "") +
                        (if (looksWrong) " - the screen does not look like " +
                            firstPack.sourceLanguage else ""),
                    latencyMs = SystemClock.elapsedRealtime() - started,
                ),
            )
        }
    }

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "block-translate").apply { isDaemon = true }
    }
}
