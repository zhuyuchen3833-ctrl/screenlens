package com.screenlens.translate

import com.screenlens.ocr.OcrBlock
import com.screenlens.ocr.ScriptKind

/**
 * Works out what language the screen is in, and therefore which direction to translate.
 *
 * The user states one thing - the language they want to read - and the app works out the rest. Asking
 * for a direction instead would be wrong in both engines:
 *
 *  - the **online** engine does not need a source at all, so making the user name one is busywork;
 *  - the **offline** engine is a fixed direction, so a pack chosen by hand is silently wrong the
 *    moment the screen is in the other language, and produces confident nonsense rather than nothing.
 *
 * Detection is by script, not by language model: cheap, offline, and honest about being a heuristic.
 * Kana and hangul are decisive when present; Han alone cannot distinguish Chinese from Japanese, so
 * the presence of kana is what settles that case. Latin text is assumed to be English, which is the
 * only Latin-script language any pack in this project targets.
 */
object LanguageRouter {

    /** Below this many letters there is not enough text to be worth guessing from. */
    private const val MINIMUM_LETTERS = 12

    data class Detection(
        val languageCode: String,
        val label: String,
        /** What was counted, so the decision can be checked rather than trusted. */
        val evidence: String,
        val confidence: Float,
    )

    data class Route(
        /** The language of the text on screen, or "auto" when it could not be decided. */
        val sourceLanguage: String,
        /** The language to produce. */
        val targetLanguage: String,
        val detection: Detection?,
    ) {
        val flipped: Boolean get() = detection != null && detection.languageCode == targetLanguage
    }

    fun detect(blocks: List<OcrBlock>): Detection? {
        var han = 0
        var kana = 0
        var hangul = 0
        var latin = 0

        for (block in blocks) {
            for (character in block.text) {
                val code = character.code
                when {
                    (code in 0x4E00..0x9FFF) || (code in 0x3400..0x4DBF) -> han++
                    code in 0x3040..0x30FF -> kana++
                    (code in 0xAC00..0xD7AF) || (code in 0x1100..0x11FF) -> hangul++
                    (code in 0x41..0x5A) || (code in 0x61..0x7A) -> latin++
                }
            }
        }

        val total = han + kana + hangul + latin
        val evidence = "han=" + han + " kana=" + kana + " hangul=" + hangul + " latin=" + latin
        val joined = blocks.joinToString(" ") { it.text }

        return when {
            // Kana and hangul are decisive on their own and need no length threshold: kana never appears
            // in Chinese, so two of them settle the Han ambiguity outright. Requiring twelve characters
            // before deciding made short screens undetectable - "ありがとうございます" is ten kana and
            // was reported as unknown, which then left the offline engine with no pack to choose.
            kana >= 2 -> Detection("ja", "Japanese", evidence, kana.toFloat() / total)
            hangul >= 2 -> Detection("ko", "Korean", evidence, hangul.toFloat() / total)
            // Han against Latin does need some length to be worth guessing from.
            total < MINIMUM_LETTERS -> null
            han > 0 && han >= latin -> {
                // Han-dominant text is Chinese or Japanese written without kana, and no character count
                // separates those. On a worker thread the model is asked; the evidence says which
                // answer was used, so the decision can be checked rather than trusted.
                val identified = com.screenlens.ocr.LanguageIdentifier.identify(joined)
                val chosen = if (identified == "ja") "ja" else "zh"
                Detection(
                    languageCode = chosen,
                    label = if (chosen == "ja") "Japanese" else "Chinese",
                    evidence = evidence + " identified=" + (identified ?: "none"),
                    confidence = 0.7f,
                )
            }
            latin > 0 -> Detection("en", "English", evidence, latin.toFloat() / total)
            else -> null
        }
    }

    /**
     * Picks the direction.
     *
     * The source is always the screen. The destination is the user's, except in one case: when they
     * have never named one and the screen already reads in the device's language, the other direction
     * is used, because pressing translate there can only usefully mean "show me this in English".
     * Reversing an explicitly requested destination would be second-guessing the user, so that is
     * reported instead of changed.
     */
    /**
     * The direction in force, without needing any text to decide it.
     *
     * Used where the language has to be known **before** there is anything to detect it from: the OCR
     * model is chosen from it. Returns "auto" as the source when the user has not named a direction,
     * which is the signal for the offline engine to fall back to a pack that produces the destination.
     */
    fun effectiveDirection(): Route {
        // The offline selector's direction, and only for offline. The online engine has two fields of
        // its own, and letting the offline one win meant the online translation always came out in
        // whichever language was last picked from that list, whatever the user typed.
        if (TranslationStore.engineChoice == TranslationEngineChoice.OFFLINE) {
            val direction = TranslationStore.preferredDirection
            if (direction.contains("->")) {
                val parts = direction.split("->")
                return Route(normalize(parts[0]), normalize(parts[1]), null)
            }
        }
        return Route(
            sourceLanguage = normalize(TranslationStore.sourceLanguage.ifBlank { "auto" }),
            targetLanguage = normalize(
                TranslationStore.targetLanguage.ifBlank { TranslationStore.deviceLanguage() },
            ),
            detection = null,
        )
    }

    fun route(blocks: List<OcrBlock>): Route {
        val destination = normalize(
            TranslationStore.targetLanguage.ifBlank { TranslationStore.deviceLanguage() },
        )

        // **The two engines keep their directions in different places, and mixing them was a bug.**
        //
        // A chosen direction is offline's: it states the pair outright, and it also decides which OCR
        // model runs. Applying it to the online engine meant that engine ignored its own two fields,
        // so the online translation always came out in whichever language had last been picked from
        // the offline list, no matter what the user typed.
        //
        // Online is the mirror image: its source field is the user's, and offline must always detect,
        // because the detected language is what chooses the pack. A pinned "ja" left over from the
        // online settings once made every screen be read as Japanese.
        if (TranslationStore.engineChoice == TranslationEngineChoice.OFFLINE) {
            val direction = TranslationStore.preferredDirection
            if (direction.contains("->")) {
                return effectiveDirection()
            }
        } else {
            val pinned = normalize(TranslationStore.sourceLanguage.ifBlank { "auto" })
            if (pinned != "auto") {
                return Route(sourceLanguage = pinned, targetLanguage = destination, detection = null)
            }
        }

        val detection = if (TranslationStore.autoDetectSource) detect(blocks) else null

        if (detection == null) {
            return Route(sourceLanguage = "auto", targetLanguage = destination, detection = null)
        }

        val alreadyThere = detection.languageCode == destination
        val target = if (alreadyThere && !TranslationStore.targetExplicitlySet) {
            if (destination == "zh") "en" else "zh"
        } else {
            destination
        }
        return Route(
            sourceLanguage = detection.languageCode,
            targetLanguage = target,
            detection = detection,
        )
    }

    /** True when the screen is already in the requested language and nothing sensible can be done. */
    fun isAlreadyInTarget(route: Route): Boolean =
        route.detection != null &&
            route.detection.languageCode == route.targetLanguage &&
            TranslationStore.targetExplicitlySet

    /**
     * Turns whatever the user wrote into a language code the rest of the app can compare.
     *
     * People write "jp", "Japanese" and "日本語" for the same thing, and none of those equals "ja".
     * Treating an unrecognised string as a code made the app look broken in a way that had nothing to
     * do with translation: the source was pinned to "jp", no pack starts from "jp", and every
     * Japanese screen failed with "no offline route" while the model sat there working perfectly.
     *
     * An unknown value is passed through as its lowercase base form rather than rejected, because the
     * online engine is a language model and understands more names than this table does.
     */
    fun normalize(code: String): String {
        val trimmed = code.trim()
        if (trimmed.isEmpty()) return "auto"
        val lower = trimmed.lowercase()
        ALIASES[lower]?.let { return it }
        // A locale tag keeps only its language part, so "zh-CN" and "zh_Hans" are both Chinese.
        val base = lower.substringBefore('-').substringBefore('_')
        return ALIASES[base] ?: base
    }

    private val ALIASES = mapOf(
        "auto" to "auto", "detect" to "auto", "自动" to "auto",
        "jp" to "ja", "jap" to "ja", "jpn" to "ja", "japanese" to "ja", "ja" to "ja",
        "日本語" to "ja", "日语" to "ja", "日文" to "ja",
        "cn" to "zh", "chi" to "zh", "zho" to "zh", "chinese" to "zh", "zh" to "zh",
        "中文" to "zh", "汉语" to "zh", "漢語" to "zh", "简体中文" to "zh", "繁體中文" to "zh",
        "eng" to "en", "english" to "en", "en" to "en", "英文" to "en", "英语" to "en",
        "kr" to "ko", "kor" to "ko", "korean" to "ko", "ko" to "ko", "한국어" to "ko", "韩语" to "ko",
    )

    /**
     * Whether one block is already in the given language.
     *
     * This is what makes a mixed screen usable. A page with an English interface and Chinese content
     * has one dominant language, so the direction is decided once - but translating the Chinese blocks
     * into Chinese is not a no-op, it is a request the model answers with something else entirely.
     * Blocks that are already in the destination are left exactly as they are.
     *
     * Deliberately conservative: it answers true only when the block clearly belongs to the language,
     * because wrongly skipping a block leaves untranslated text while wrongly translating one merely
     * wastes a little work.
     */
    /**
     * Whether two languages can be told apart by script at all.
     *
     * Chinese and Japanese cannot: they share Han characters, and Japanese writes much of its content
     * with them. "東京駅" is Japanese and reads as Chinese to any script counter, so the block-skipping
     * rule must not be applied between these two languages at all. Skipping wrongly leaves a Japanese
     * screen untranslated, which is exactly what "Japanese cannot be translated into Chinese" turned
     * out to mean; translating something that did not need it merely wastes a little work.
     */
    fun scriptsAreDistinguishable(sourceLanguage: String, targetLanguage: String): Boolean {
        val cjk = setOf("zh", "ja")
        if (sourceLanguage in cjk && targetLanguage in cjk) return false
        return true
    }

    /**
     * Characters simplified Chinese uses and Japanese never does.
     *
     * Script alone cannot separate the two on a mixed screen - they share Han characters - and both
     * ways of guessing from script alone are wrong in a way the user sees:
     *
     *  - skipping every Han-only block leaves kanji-only Japanese untranslated ("東京駅");
     *  - skipping none feeds the Chinese blocks to a Japanese model, which answers confidently with
     *    something nobody asked for.
     *
     * These characters settle it per block, because Japanese writes 時, 説, 車, 門 where Chinese writes
     * 时, 说, 车, 门. A block containing one of them is Chinese whatever the rest of the screen is.
     */
    private const val SIMPLIFIED_ONLY =
        "这们时说见东车门票书买卖读语汉里为对发际样点儿头长问网软权应该让从爱认识记试谁么什没还" +
            "进远连运达边变单关门电亿营养级质动员务处备"

    /** True when the block contains a character only simplified Chinese writes. */
    fun writesSimplifiedChineseForTesting(text: String): Boolean = writesSimplifiedChinese(text)

    private fun writesSimplifiedChinese(text: String): Boolean =
        text.any { character -> SIMPLIFIED_ONLY.indexOf(character) >= 0 }

    /**
     * Whether a block needs translating, given the direction in use.
     *
     * Combines the two rules above so callers cannot apply one without the other, which is how the
     * Japanese case broke.
     */
    fun needsTranslation(text: String, sourceLanguage: String, targetLanguage: String): Boolean {
        if (text.isBlank()) return false

        // The Chinese-Japanese pair cannot be settled by script, so the model is asked. The
        // vocabulary check remains as the fallback for the main thread, where the model refuses to
        // answer, and for the case where it returns nothing.
        if (sourceLanguage == "ja" && targetLanguage == "zh") {
            val identified = com.screenlens.ocr.LanguageIdentifier.identify(text)
            if (identified != null) return identified != "zh"
            return !writesSimplifiedChinese(text)
        }
        if (sourceLanguage == "zh" && targetLanguage == "ja") {
            val identified = com.screenlens.ocr.LanguageIdentifier.identify(text)
            if (identified != null) return identified != "ja"
            // Kana is decisive when the model is unavailable: it never appears in Chinese.
            return text.none { it.code in 0x3040..0x30FF }
        }

        if (!scriptsAreDistinguishable(sourceLanguage, targetLanguage)) return true
        return !looksLike(text, targetLanguage)
    }

    fun looksLike(text: String, languageCode: String): Boolean {
        val counts = count(text)
        val total = counts.total
        if (total == 0) return false

        return when (languageCode) {
            // Kana settles Japanese; Han alone cannot, so a Han-only block counts as Chinese.
            "ja" -> counts.kana >= 1
            "ko" -> counts.hangul >= 1
            "zh" -> counts.kana == 0 && counts.hangul == 0 && counts.han > 0 &&
                counts.han * 2 >= counts.latin
            "en" -> counts.han == 0 && counts.kana == 0 && counts.hangul == 0 &&
                counts.latin >= total / 2
            else -> false
        }
    }

    private class Counts(val han: Int, val kana: Int, val hangul: Int, val latin: Int) {
        val total: Int get() = han + kana + hangul + latin
    }

    private fun count(text: String): Counts {
        var han = 0
        var kana = 0
        var hangul = 0
        var latin = 0
        for (character in text) {
            val code = character.code
            when {
                (code in 0x4E00..0x9FFF) || (code in 0x3400..0x4DBF) -> han++
                code in 0x3040..0x30FF -> kana++
                (code in 0xAC00..0xD7AF) || (code in 0x1100..0x11FF) -> hangul++
                (code in 0x41..0x5A) || (code in 0x61..0x7A) -> latin++
            }
        }
        return Counts(han, kana, hangul, latin)
    }

    /** Human-readable script name for a block, used in diagnostics. */
    fun describe(script: ScriptKind): String = script.name.lowercase()

    /** A language name for display. Falls back to the code, so an unknown one is never hidden. */
    fun label(code: String): String = when (code) {
        "zh" -> "中文"
        "en" -> "English"
        "ja" -> "日本語"
        "ko" -> "한국어"
        "auto" -> "auto"
        else -> code.uppercase()
    }

    /**
     * The language pairs the app can currently work between, collapsed so that zh-en and en-zh are
     * reported once. This is what the interface shows instead of a direction to choose: the direction
     * is decided per screen, so what the user needs to know is which pairs exist at all.
     */
    /**
     * Every direction the installed packs can serve, as `source->target` with a label.
     *
     * Directions rather than pairs: the interface states which language is translated into which,
     * because that is the question a user actually has. Each pack is one direction, so the list is
     * exactly the packs - there is nothing to collapse.
     */
    fun availableDirections(
        packs: List<com.screenlens.translate.offline.InstalledPacks.InstalledPack>,
    ): List<Pair<String, String>> =
        packs.map { pack ->
            (pack.sourceLanguage + "->" + pack.targetLanguage) to
                (label(pack.sourceLanguage) + " \u2192 " + label(pack.targetLanguage))
        }

    /** A direction and its reverse share one key, kept for comparing two packs. */
    fun pairKey(a: String, b: String): String = listOf(a, b).sorted().joinToString("|")

    /** The pairs installed, each with the key that identifies it. */
    fun availablePairKeys(
        packs: List<com.screenlens.translate.offline.InstalledPacks.InstalledPack>,
    ): List<Pair<String, String>> {
        val seen = LinkedHashMap<String, String>()
        for (pack in packs) {
            val key = pairKey(pack.sourceLanguage, pack.targetLanguage)
            if (!seen.containsKey(key)) {
                seen[key] = label(pack.sourceLanguage) + " \u21C4 " + label(pack.targetLanguage)
            }
        }
        return seen.entries.map { it.key to it.value }
    }

    fun availablePairs(packs: List<com.screenlens.translate.offline.InstalledPacks.InstalledPack>): List<String> {
        val pairs = LinkedHashSet<String>()
        for (pack in packs) {
            val a = label(pack.sourceLanguage)
            val b = label(pack.targetLanguage)
            pairs.add(listOf(a, b).sorted().joinToString(" \u21C4 "))
        }
        return pairs.toList()
    }
}
