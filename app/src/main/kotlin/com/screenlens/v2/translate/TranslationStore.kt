package com.screenlens.v2.translate

import android.content.Context
import java.util.Locale

enum class EngineChoice { OFFLINE, ONLINE }

data class VendorPreset(val name: String, val baseUrl: String, val model: String)
data class LanguageOption(val code: String, val label: String)

object TranslationStore {
    val presets = listOf(
        VendorPreset("DeepSeek", "https://api.deepseek.com/v1", "deepseek-chat"),
        VendorPreset("硅基流动", "https://api.siliconflow.cn/v1", "Qwen/Qwen2.5-7B-Instruct"),
        VendorPreset("通义千问", "https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-turbo"),
        VendorPreset("Kimi", "https://api.moonshot.cn/v1", "moonshot-v1-8k"),
        VendorPreset("智谱 GLM", "https://open.bigmodel.cn/api/paas/v4", "glm-4-flash"),
    )

    val onlineSourceOptions = listOf(
        LanguageOption("auto", "自动识别"),
        LanguageOption("en", "英语"),
        LanguageOption("ja", "日语"),
        LanguageOption("ko", "韩语"),
        LanguageOption("zh", "中文"),
        LanguageOption("fr", "法语"),
        LanguageOption("de", "德语"),
        LanguageOption("es", "西班牙语"),
        LanguageOption("ru", "俄语"),
    )

    val onlineTargetOptions = listOf(
        LanguageOption("zh", "中文"),
        LanguageOption("en", "英语"),
        LanguageOption("ja", "日语"),
        LanguageOption("ko", "韩语"),
        LanguageOption("fr", "法语"),
        LanguageOption("de", "德语"),
        LanguageOption("es", "西班牙语"),
        LanguageOption("ru", "俄语"),
    )

    private const val PREFS = "screenlens_v2"
    private const val KEY_ENGINE = "engine"
    private const val KEY_DIRECTION = "direction"
    private const val KEY_SOURCE = "source"
    private const val KEY_TARGET = "target"
    private const val KEY_ONLINE_SOURCE = "online_source"
    private const val KEY_ONLINE_TARGET = "online_target"
    private const val KEY_INPLACE = "inplace"
    private const val KEY_BASE_URL = "base_url"
    private const val KEY_API_KEY = "api_key"
    private const val KEY_MODEL = "model"

    @Volatile var engineChoice: EngineChoice = EngineChoice.OFFLINE
        private set
    /** Offline direction: "en->zh" or "ja->zh" (explicit selection only). */
    @Volatile var preferredDirection: String = "en->zh"
        private set
    @Volatile var sourceLanguage: String = "auto"
        private set
    @Volatile var targetLanguage: String = "zh"
        private set
    @Volatile var onlineSourceLanguage: String = "auto"
        private set
    @Volatile var onlineTargetLanguage: String = "zh"
        private set
    @Volatile var inPlaceEnabled: Boolean = true
        private set
    @Volatile var baseUrl: String = "https://api.deepseek.com/v1"
        private set
    @Volatile var model: String = "deepseek-chat"
        private set
    @Volatile private var apiKey: String = ""

    @Volatile var lastSummary: String = "尚未执行翻译"
        private set

    fun languageLabel(code: String): String =
        onlineSourceOptions.firstOrNull { it.code == code }?.label
            ?: onlineTargetOptions.firstOrNull { it.code == code }?.label
            ?: code

    fun deviceLanguage(): String = when {
        Locale.getDefault().language.startsWith("zh") -> "zh"
        Locale.getDefault().language.startsWith("ja") -> "ja"
        Locale.getDefault().language.startsWith("ko") -> "ko"
        else -> "zh"
    }

    fun load(context: Context) {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        engineChoice = runCatching {
            EngineChoice.valueOf(p.getString(KEY_ENGINE, EngineChoice.OFFLINE.name)!!)
        }.getOrDefault(EngineChoice.OFFLINE)
        val rawDir = p.getString(KEY_DIRECTION, "en->zh") ?: "en->zh"
        // Offline mode requires an explicit direction (en->zh or ja->zh).
        preferredDirection = if (rawDir == "ja->zh") "ja->zh" else "en->zh"
        sourceLanguage = LanguageRouter.normalize(p.getString(KEY_SOURCE, "auto") ?: "auto")
        targetLanguage = "zh"
        onlineSourceLanguage = LanguageRouter.normalize(p.getString(KEY_ONLINE_SOURCE, "auto") ?: "auto")
        onlineTargetLanguage = LanguageRouter.normalize(p.getString(KEY_ONLINE_TARGET, "zh") ?: "zh")
            .let { if (it == "auto") "zh" else it }
        inPlaceEnabled = p.getBoolean(KEY_INPLACE, true)
        baseUrl = p.getString(KEY_BASE_URL, "https://api.deepseek.com/v1") ?: "https://api.deepseek.com/v1"
        model = p.getString(KEY_MODEL, "deepseek-chat") ?: "deepseek-chat"
        apiKey = p.getString(KEY_API_KEY, "") ?: ""
    }

    fun setEngine(context: Context, choice: EngineChoice) {
        engineChoice = choice
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_ENGINE, choice.name).apply()
    }

    fun setDirection(context: Context, direction: String) {
        preferredDirection = if (direction == "ja->zh") "ja->zh" else "en->zh"
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_DIRECTION, preferredDirection).apply()
    }

    fun setOnlineLanguages(context: Context, source: String, target: String) {
        onlineSourceLanguage = LanguageRouter.normalize(source)
        onlineTargetLanguage = LanguageRouter.normalize(target).let { if (it == "auto") "zh" else it }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_ONLINE_SOURCE, onlineSourceLanguage)
            .putString(KEY_ONLINE_TARGET, onlineTargetLanguage)
            .apply()
    }

    fun setInPlace(context: Context, enabled: Boolean) {
        inPlaceEnabled = enabled
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_INPLACE, enabled).apply()
    }

    fun saveOnlineConfig(context: Context, url: String, key: String, mdl: String) {
        baseUrl = url.trim()
        model = mdl.trim()
        if (key.isNotBlank()) apiKey = key.trim()
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_BASE_URL, baseUrl)
            .putString(KEY_MODEL, model)
            .putString(KEY_API_KEY, apiKey)
            .apply()
    }

    fun onlineConfig(): OnlineConfig = OnlineConfig(baseUrl, apiKey, model)
    fun hasApiKey(): Boolean = apiKey.isNotBlank()

    fun updateSummary(summary: String) {
        lastSummary = summary
    }
}
