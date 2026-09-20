package com.screenlens.translate

/**
 * Which engine produced a result. The brief requires every result to be labelled with the engine
 * that produced it, because offline quality is visibly below the online engine and the user has to
 * be able to tell which one they are reading.
 */
enum class EngineBadge {
    OFFLINE_PACK,
    ONLINE_AI,
}

data class TranslationRequest(
    val text: String,
    val sourceLanguage: String,
    val targetLanguage: String,
)

data class TranslationResult(
    val translatedText: String,
    val badge: EngineBadge,
    val engineId: String,
    /** Human-readable engine name for the result card, e.g. "OPUS-MT zh-en" or "DeepSeek". */
    val engineLabel: String,
    val latencyMs: Long,
)

sealed interface TranslationOutcome {
    data class Success(val result: TranslationResult) : TranslationOutcome
    data class Failure(val reason: TranslationFailure, val message: String) : TranslationOutcome
}

enum class TranslationFailure {
    UNAVAILABLE,
    NO_PACK,
    NETWORK,
    AUTH,
    RATE_LIMITED,
    TIMEOUT,
    ENGINE_ERROR,
}

/**
 * One translation backend.
 *
 * Brief 4.4: two engines behind one interface, so the caller never branches on which engine is in
 * use and the result card can always show an honest badge.
 */
interface TranslationEngine {

    val id: String

    val badge: EngineBadge

    fun isAvailable(): Boolean

    fun unavailableReason(): String?

    /**
     * [onDelta] receives partial output as it arrives; engines that cannot stream simply never call
     * it. It defaults to a no-op so a caller that does not care about streaming stays simple.
     */
    fun translate(
        request: TranslationRequest,
        onDelta: (String) -> Unit = {},
        callback: (TranslationOutcome) -> Unit,
    )
}
