package com.screenlens.translate

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Everything the online engine needs for one request. */
data class OnlineConfig(
    val baseUrl: String,
    val apiKey: String,
    val model: String,
    val timeoutMs: Int = 30_000,
    val temperature: Double = 0.0,
    val maxTokens: Int = 256,
) {
    val isComplete: Boolean
        get() = baseUrl.isNotBlank() && apiKey.isNotBlank() && model.isNotBlank()

    /** OpenAI-compatible chat completions endpoint, tolerant of a base URL given with or without it. */
    val endpoint: String
        get() {
            val trimmed = baseUrl.trim().trimEnd('/')
            return if (trimmed.endsWith("/chat/completions")) trimmed else trimmed + "/chat/completions"
        }
}

data class ProviderPreset(val name: String, val baseUrl: String, val model: String)

/**
 * Observable settings and result state for translation.
 *
 * The API key is stored only in this device's private SharedPreferences. It is never written into
 * the repository, never logged, and never rendered back into the UI - the field shows whether a key
 * is present, not what it is.
 */
object TranslationStore {

    /**
     * Convenience presets only. The brief requires the provider layer to stay vendor-neutral: these
     * are a starting point, and any OpenAI-compatible base URL can be typed in instead.
     * Reachability of the first four was measured from this network - see docs/DECISIONS.md.
     */
    val presets = listOf(
        ProviderPreset("DeepSeek", "https://api.deepseek.com/v1", "deepseek-chat"),
        ProviderPreset("Moonshot", "https://api.moonshot.cn/v1", "moonshot-v1-8k"),
        ProviderPreset("SiliconFlow", "https://api.siliconflow.cn/v1", "Qwen/Qwen2.5-7B-Instruct"),
        ProviderPreset("DashScope", "https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-turbo"),
    )

    var baseUrl: String by mutableStateOf("")
        private set

    var model: String by mutableStateOf("")
        private set

    var apiKeyPresent: Boolean by mutableStateOf(false)
        private set

    /** The language the user reads. Follows the device unless explicitly overridden. */
    var targetLanguage: String by mutableStateOf("en")
        private set

    /**
     * A pinned direction, as `source->target`, or empty for automatic.
     *
     * Empty means the source is detected from the screen and the destination is the device language.
     * Pinning states both ends outright, which is what "translate from this into that" means - and it
     * is what a user wants when a screen mixes languages, or when they are deliberately reading one
     * language into another rather than the other way round.
     *
     * Automatic remains the first option rather than being replaced, because pinning a direction is
     * also how the app was broken once: a single direction applied to every screen reads each of them
     * as the wrong language and answers fluently about the wrong thing.
     */
    var preferredDirection: String by mutableStateOf("")
        private set

    /**
     * The language to translate from, or "auto" to work it out from the screen.
     *
     * The online engine does not need this - a language model detects the source itself - but pinning
     * it is useful when the screen mixes languages and the detection picks the wrong side of the pair.
     */
    var sourceLanguage: String by mutableStateOf("auto")
        private set

    /**
     * Whether the user has named a destination themselves.
     *
     * It changes one behaviour: when the destination is only the device's language and the screen is
     * already in it, the other direction is used, because pressing translate on Chinese text while
     * reading Chinese can only usefully mean "show me this in English". Once the user has asked for a
     * specific language, reversing it would be second-guessing them, so the request stands and is
     * reported instead.
     */
    var targetExplicitlySet: Boolean by mutableStateOf(false)
        private set

    var status: String by mutableStateOf("Not configured.")
        private set

    var busy: Boolean by mutableStateOf(false)
        private set

    /** Text arriving from the stream, so the user sees output immediately. */
    var streamingText: String by mutableStateOf("")
        private set

    var lastResult: TranslationResult? by mutableStateOf(null)
        private set

    var lastFailure: TranslationOutcome.Failure? by mutableStateOf(null)
        private set

    /** Characters sent upstream in the last request, so cost is visible without token accounting. */
    var lastRequestChars: Int by mutableStateOf(0)
        private set

    /**
     * Which engine the user wants. Offline is not a fallback that silently takes over - the brief
     * requires the two engines to be a visible choice, because they differ in quality, in whether
     * anything leaves the device, and in whether they work at all without a network.
     */
    var engineChoice: TranslationEngineChoice by mutableStateOf(TranslationEngineChoice.ONLINE)
        private set

    /**
     * Whether the language of the screen should be worked out automatically.
     *
     * On by default. Asking the user for a direction instead would be busywork for the online engine,
     * which needs no source at all, and actively dangerous for the offline engine, where a hand-picked
     * pack quietly produces confident nonsense when the screen turns out to be in the other language.
     */
    var autoDetectSource: Boolean by mutableStateOf(true)
        private set

    /** Id of the installed pack the offline engine should use, when one is chosen. */
    var offlinePackId: String by mutableStateOf("")
        private set

    private var apiKey: String = ""

    /**
     * The language the user reads, taken from the device.
     *
     * This is the destination, and it is deliberately not a setting: with the source detected from the
     * screen, the only remaining question is which language the user wants, and the device already
     * answers it. Asking again would be a second way to express the same preference, and a way for the
     * two to disagree.
     */
    fun deviceLanguage(): String = when {
        java.util.Locale.getDefault().language.startsWith("zh") -> "zh"
        java.util.Locale.getDefault().language.startsWith("ja") -> "ja"
        java.util.Locale.getDefault().language.startsWith("ko") -> "ko"
        else -> "en"
    }

    fun load(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        baseUrl = prefs.getString(KEY_BASE_URL, "") ?: ""
        model = prefs.getString(KEY_MODEL, "") ?: ""
        apiKey = prefs.getString(KEY_API_KEY, "") ?: ""
        apiKeyPresent = apiKey.isNotBlank()
        targetLanguage = prefs.getString(KEY_TARGET, null) ?: deviceLanguage()
        targetExplicitlySet = prefs.contains(KEY_TARGET)
        // Normalised on the way out too, because a value saved by an earlier build may be "jp".
        sourceLanguage = LanguageRouter.normalize(prefs.getString(KEY_SOURCE, "auto") ?: "auto")
        preferredDirection = prefs.getString(KEY_DIRECTION, "") ?: ""
        offlinePackId = prefs.getString(KEY_OFFLINE_PACK, "") ?: ""
        autoDetectSource = prefs.getBoolean(KEY_AUTO_DETECT, true)
        engineChoice = runCatching {
            TranslationEngineChoice.valueOf(
                prefs.getString(KEY_ENGINE, TranslationEngineChoice.ONLINE.name)!!,
            )
        }.getOrDefault(TranslationEngineChoice.ONLINE)
        status = if (onlineConfig().isComplete) "Configured." else "Not configured."
    }

    fun save(context: Context, newBaseUrl: String, newApiKey: String, newModel: String) {
        baseUrl = newBaseUrl.trim()
        model = newModel.trim()
        if (newApiKey.isNotBlank()) apiKey = newApiKey.trim()
        apiKeyPresent = apiKey.isNotBlank()
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_BASE_URL, baseUrl)
            .putString(KEY_MODEL, model)
            .putString(KEY_API_KEY, apiKey)
            .putString(KEY_TARGET, targetLanguage)
            .apply()
        status = if (onlineConfig().isComplete) "Saved. Configured." else "Saved, but incomplete."
    }

    fun setPreferredDirection(context: Context, direction: String) {
        preferredDirection = direction
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_DIRECTION, direction)
            .apply()
    }

    fun setSourceLanguage(context: Context, language: String) {
        // Normalised on the way in, so "jp" is stored as "ja" and never becomes a lookup that fails.
        sourceLanguage = LanguageRouter.normalize(language)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_SOURCE, sourceLanguage)
            .apply()
    }

    fun setTargetLanguage(context: Context, language: String) {
        targetLanguage = LanguageRouter.normalize(language)
        targetExplicitlySet = true
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_TARGET, language)
            .apply()
    }

    fun setEngineChoice(context: Context, choice: TranslationEngineChoice) {
        engineChoice = choice
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_ENGINE, choice.name)
            .apply()
    }

    fun setAutoDetectSource(context: Context, value: Boolean) {
        autoDetectSource = value
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_AUTO_DETECT, value)
            .apply()
    }

    fun setOfflinePack(context: Context, packId: String) {
        offlinePackId = packId
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_OFFLINE_PACK, packId)
            .apply()
    }

    fun onlineConfig(): OnlineConfig = OnlineConfig(baseUrl = baseUrl, apiKey = apiKey, model = model)

    fun markBusy(value: Boolean) {
        busy = value
        if (value) {
            streamingText = ""
            lastFailure = null
        }
    }

    fun appendDelta(delta: String) {
        streamingText = streamingText + delta
    }

    fun publish(outcome: TranslationOutcome) {
        busy = false
        when (outcome) {
            is TranslationOutcome.Success -> {
                lastResult = outcome.result
                lastFailure = null
                status = "Translated with " + outcome.result.engineLabel +
                    " in " + outcome.result.latencyMs.toString() + " ms."
            }
            is TranslationOutcome.Failure -> {
                lastFailure = outcome
                status = outcome.message
            }
        }
    }

    // Named updateX rather than setX: a Kotlin \`var status\` already generates a JVM setStatus,
    // and declaring fun setStatus alongside it is a platform declaration clash. (Same trap as
    // PackStore - see DECISIONS D29.)
    fun updateStatus(message: String) {
        status = message
    }

    fun reportError(message: String) {
        status = message
        busy = false
    }

    fun noteRequestChars(count: Int) {
        lastRequestChars = count
    }

    private const val PREFS = "screenlens_translation"
    private const val KEY_BASE_URL = "base_url"
    private const val KEY_API_KEY = "api_key"
    private const val KEY_MODEL = "model"
    private const val KEY_TARGET = "target_language"
    private const val KEY_ENGINE = "engine_choice"
    private const val KEY_OFFLINE_PACK = "offline_pack_id"
    private const val KEY_AUTO_DETECT = "auto_detect_source"
    private const val KEY_SOURCE = "source_language"
    private const val KEY_DIRECTION = "preferred_direction"
}

/**
 * The two engines, as a user-visible choice rather than an automatic fallback.
 *
 * Automatic selection was considered and rejected: the engines differ in quality, in whether the
 * text leaves the device, and in whether they work at all, and silently switching between them would
 * make a bad translation indistinguishable from a privacy decision the user did not make.
 */
enum class TranslationEngineChoice {
    ONLINE,
    OFFLINE,
}
