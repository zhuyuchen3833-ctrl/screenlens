package com.screenlens.translate

import java.util.concurrent.Executors

/**
 * Translation through a user-supplied, OpenAI-compatible chat completions endpoint.
 *
 * The brief requires three things this class is built around:
 *  - **vendor neutrality** - no provider-specific request or response shape appears anywhere except
 *    the preset table in [TranslationStore];
 *  - **streaming**, so the user sees text appear immediately;
 *  - **explicit error surfacing** for 401 / 429 / 5xx / timeouts, because the brief forbids silent
 *    fallback: a bad key must produce a clear error, not a hang and not an empty result.
 *
 * The wire behaviour itself lives in [OpenAiChatClient], shared with the M7 answer engine. No key is
 * ever embedded: it is read from the device's private preferences at call time.
 */
class OnlineTranslationEngine(
    private val configProvider: () -> OnlineConfig,
    private val cache: TranslationCache,
    private val client: OpenAiChatClient = OpenAiChatClient(),
) : TranslationEngine {

    override val id: String = ID

    override val badge: EngineBadge = EngineBadge.ONLINE_AI

    override fun isAvailable(): Boolean = configProvider().isComplete

    override fun unavailableReason(): String? =
        if (configProvider().isComplete) {
            null
        } else {
            "The online engine needs a base URL, an API key and a model name. Set them in the " +
                "online translation section below."
        }

    override fun translate(
        request: TranslationRequest,
        onDelta: (String) -> Unit,
        callback: (TranslationOutcome) -> Unit,
    ) {
        val config = configProvider()
        if (!config.isComplete) {
            callback(TranslationOutcome.Failure(TranslationFailure.UNAVAILABLE, unavailableReason() ?: ""))
            return
        }

        // Long inputs are truncated rather than sent whole: screen text can be an entire page, and
        // the user is paying per token for text they did not ask to translate.
        val source = request.text.trim().let {
            if (it.length > MAX_INPUT_CHARS) it.substring(0, MAX_INPUT_CHARS) else it
        }
        if (source.isEmpty()) {
            callback(TranslationOutcome.Failure(TranslationFailure.ENGINE_ERROR, "There is no text to translate."))
            return
        }

        val cacheKey = TranslationCache.keyFor(source, request.sourceLanguage, request.targetLanguage, id)
        cache.get(cacheKey)?.let { cached ->
            // A cache hit costs nothing and is reported as such, rather than pretending a request ran.
            callback(
                TranslationOutcome.Success(
                    TranslationResult(
                        translatedText = cached,
                        badge = badge,
                        engineId = id,
                        engineLabel = config.model + " (cached)",
                        latencyMs = 0L,
                    ),
                ),
            )
            return
        }

        executor.execute {
            try {
                val chat = client.stream(
                    config = config,
                    systemPrompt = systemPrompt(request.targetLanguage),
                    userText = source,
                    onDelta = onDelta,
                )
                cache.put(cacheKey, chat.text)
                callback(
                    TranslationOutcome.Success(
                        TranslationResult(
                            translatedText = chat.text,
                            badge = badge,
                            engineId = id,
                            engineLabel = config.model,
                            latencyMs = chat.latencyMs,
                        ),
                    ),
                )
            } catch (t: ChatFailure) {
                callback(TranslationOutcome.Failure(t.reason, t.message ?: "Request failed."))
            } catch (t: Throwable) {
                callback(
                    TranslationOutcome.Failure(
                        TranslationFailure.NETWORK,
                        "Request failed: " + (t.message ?: t.toString()),
                    ),
                )
            }
        }
    }

    private fun systemPrompt(targetLanguage: String): String =
        "Translate the user's text into " + targetLanguage +
            ". Reply with the translation only, no notes and no quotes."

    companion object {
        const val ID = "online_openai_compatible"
        private const val MAX_INPUT_CHARS = 600
        private val executor = Executors.newSingleThreadExecutor()
    }
}
