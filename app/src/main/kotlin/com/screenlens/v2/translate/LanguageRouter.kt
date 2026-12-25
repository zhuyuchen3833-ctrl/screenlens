package com.screenlens.v2.translate

import com.screenlens.v2.ocr.LanguageIdentifier
import com.screenlens.v2.ocr.OcrBlock

object LanguageRouter {
    private const val MINIMUM_LETTERS = 10

    private const val SIMPLIFIED_ONLY =
        "这们时说见东车门票书买卖读语汉里为对发际样点儿头长问网软权应该让从爱认识记试谁么什没还" +
            "进远连运达边变单关门电亿营养级质动员务处备设开"

    private val ALIASES = mapOf(
        "auto" to "auto", "detect" to "auto", "自动" to "auto",
        "jp" to "ja", "jap" to "ja", "jpn" to "ja", "japanese" to "ja", "ja" to "ja", "日本語" to "ja", "日语" to "ja",
        "cn" to "zh", "chi" to "zh", "zho" to "zh", "chinese" to "zh", "zh" to "zh", "中文" to "zh", "简体中文" to "zh",
        "eng" to "en", "english" to "en", "en" to "en", "英文" to "en", "英语" to "en",
        "kr" to "ko", "kor" to "ko", "korean" to "ko", "ko" to "ko", "한국어" to "ko", "韩语" to "ko",
        "fr" to "fr", "fra" to "fr", "french" to "fr", "法语" to "fr",
        "de" to "de", "deu" to "de", "german" to "de", "德语" to "de",
        "es" to "es", "spa" to "es", "spanish" to "es", "西班牙语" to "es",
        "ru" to "ru", "rus" to "ru", "russian" to "ru", "俄语" to "ru",
    )

    private val LATIN_LANGUAGES = setOf("en", "fr", "de", "es", "pt", "it", "nl")

    data class Detection(val languageCode: String, val evidence: String)
    data class Route(val sourceLanguage: String, val targetLanguage: String, val detection: Detection?)

    private class Counts(val han: Int, val kana: Int, val hangul: Int, val latin: Int, val cyrillic: Int) {
        val total: Int get() = han + kana + hangul + latin + cyrillic
    }

    private fun count(text: String): Counts {
        var han = 0
        var kana = 0
        var hangul = 0
        var latin = 0
        var cyrillic = 0
        for (ch in text) {
            val c = ch.code
            when {
                c in 0x4E00..0x9FFF || c in 0x3400..0x4DBF -> han++
                c in 0x3040..0x30FF -> kana++
                c in 0xAC00..0xD7AF || c in 0x1100..0x11FF -> hangul++
                c in 0x41..0x5A || c in 0x61..0x7A || c in 0xC0..0x024F -> latin++
                c in 0x0400..0x04FF -> cyrillic++
            }
        }
        return Counts(han, kana, hangul, latin, cyrillic)
    }

    fun normalize(code: String): String {
        val trimmed = code.trim()
        if (trimmed.isEmpty()) return "auto"
        val lower = trimmed.lowercase()
        ALIASES[lower]?.let { return it }
        val base = lower.substringBefore('-').substringBefore('_')
        return ALIASES[base] ?: base
    }

    fun detect(blocks: List<OcrBlock>): Detection? {
        var han = 0
        var kana = 0
        var hangul = 0
        var latin = 0
        var cyrillic = 0
        for (block in blocks) {
            val c = count(block.text)
            han += c.han
            kana += c.kana
            hangul += c.hangul
            latin += c.latin
            cyrillic += c.cyrillic
        }
        val total = han + kana + hangul + latin + cyrillic
        val evidence = "han=$han kana=$kana hangul=$hangul latin=$latin cyr=$cyrillic"
        return when {
            kana >= 1 -> Detection("ja", evidence)
            hangul >= 2 -> Detection("ko", evidence)
            cyrillic >= 2 -> Detection("ru", evidence)
            total < MINIMUM_LETTERS -> null
            han > 0 && han >= latin -> {
                val identified = LanguageIdentifier.identify(blocks.joinToString(" ") { it.text })
                val lang = if (identified == "ja") "ja" else "zh"
                Detection(lang, "$evidence id=${identified ?: "none"}")
            }
            latin > 0 -> Detection("en", evidence)
            else -> null
        }
    }

    fun effectiveDirection(): Route {
        if (TranslationStore.engineChoice == EngineChoice.ONLINE) {
            return Route(
                sourceLanguage = normalize(TranslationStore.onlineSourceLanguage),
                targetLanguage = normalize(TranslationStore.onlineTargetLanguage).let { if (it == "auto") "zh" else it },
                detection = null,
            )
        }
        // Offline mode requires an explicit direction (en->zh or ja->zh).
        val src = if (TranslationStore.preferredDirection == "ja->zh") "ja" else "en"
        return Route(src, "zh", null)
    }

    fun route(blocks: List<OcrBlock>): Route {
        if (TranslationStore.engineChoice == EngineChoice.ONLINE) {
            val src = normalize(TranslationStore.onlineSourceLanguage)
            val dst = normalize(TranslationStore.onlineTargetLanguage).let { if (it == "auto") "zh" else it }
            if (src != "auto") return Route(src, dst, null)
            val detection = detect(blocks)
            return Route(detection?.languageCode ?: "auto", dst, detection)
        }

        // Offline mode: explicit direction only (en->zh or ja->zh), always targeting Chinese.
        val src = if (TranslationStore.preferredDirection == "ja->zh") "ja" else "en"
        return Route(src, "zh", null)
    }

    fun needsTranslation(text: String, sourceLanguage: String, targetLanguage: String): Boolean {
        if (text.isBlank()) return false
        val c = count(text)
        // Pure numbers, timestamps, punctuation, and single-symbol icon misreads need no patch.
        if (c.total == 0) return false

        // Explicit different Latin-script pair online (e.g. English -> French)
        if (sourceLanguage != "auto" &&
            sourceLanguage != targetLanguage &&
            sourceLanguage in LATIN_LANGUAGES &&
            targetLanguage in LATIN_LANGUAGES
        ) {
            return c.latin >= 2
        }

        if (sourceLanguage == "ja" && targetLanguage == "zh") {
            if (c.kana == 0 && c.han == 0) return false
            if (c.kana >= 1) return true
            val id = LanguageIdentifier.identify(text)
            if (id != null) return id != "zh"
            return text.none { SIMPLIFIED_ONLY.indexOf(it) >= 0 }
        }
        if (sourceLanguage == "zh" && targetLanguage == "ja") {
            if (c.han == 0) return false
            val id = LanguageIdentifier.identify(text)
            if (id != null) return id != "ja"
            return text.none { it.code in 0x3040..0x30FF }
        }

        return when (targetLanguage) {
            // Translate into Chinese only when the block is genuinely non-Chinese.
            "zh" -> when {
                c.kana >= 1 || c.hangul >= 1 || c.cyrillic >= 2 -> true
                c.latin < 2 -> false
                c.han > 0 && c.latin <= c.han * 2 -> false
                else -> true
            }
            "en" -> c.han >= 1 || c.kana >= 1 || c.hangul >= 1 || c.cyrillic >= 2
            "ja" -> c.kana == 0 && (c.han >= 1 || c.hangul >= 1 || c.latin >= 2 || c.cyrillic >= 2)
            "ko" -> c.hangul == 0 && (c.han >= 1 || c.kana >= 1 || c.latin >= 2 || c.cyrillic >= 2)
            "ru" -> c.cyrillic == 0 && (c.han >= 1 || c.kana >= 1 || c.hangul >= 1 || c.latin >= 2)
            else -> !looksLike(text, targetLanguage)
        }
    }

    fun looksLike(text: String, languageCode: String): Boolean {
        val c = count(text)
        val total = c.total
        if (total == 0) return false
        return when (languageCode) {
            "ja" -> c.kana >= 1
            "ko" -> c.hangul >= 1
            "ru" -> c.cyrillic >= 2
            "zh" -> c.kana == 0 && c.hangul == 0 && c.cyrillic == 0 && c.han > 0 && c.han * 2 >= c.latin
            "en", in LATIN_LANGUAGES -> c.han == 0 && c.kana == 0 && c.hangul == 0 && c.cyrillic == 0 && c.latin >= total / 2
            else -> false
        }
    }
}
