package com.screenlens.answer

/**
 * Why a piece of text was judged to be a question, so the UI can show its reasoning rather than an
 * opaque yes/no.
 */
data class QuestionSignal(
    val isQuestion: Boolean,
    val confidence: Float,
    val reasons: List<String>,
)

/**
 * A deliberately conservative question detector.
 *
 * Brief risk R7(a): deciding that OCR text is a question is unreliable, and naive interrogative
 * matching fires on product titles, chat messages and headings. The brief's answer is to require
 * **high-confidence detection or an explicit user action**, so this detector only says yes when
 * several signals agree, and it always reports which ones fired. The UI keeps a manual "answer this"
 * action next to it for exactly the cases the heuristic misses.
 *
 * This is a heuristic and is labelled as one. It is not a language model and does not pretend to be.
 */
object QuestionDetector {

    private const val THRESHOLD = 0.5f

    /** Interrogative markers. Word-boundary matching matters for the Latin ones: "how" must not
     * match "show", and "who" must not match "whole". */
    private val latinInterrogatives = listOf(
        "what", "why", "how", "when", "where", "which", "who", "whom", "whose",
        "is it", "are there", "does it", "can you", "should i",
    )

    /** CJK markers need no boundary handling, but note that a trailing 吗/呢 is a question particle
     * whereas the same character inside a word is not - an accepted limitation of a heuristic. */
    private val cjkInterrogatives = listOf(
        "什么", "为什么", "怎么", "怎样", "如何", "哪个", "哪些", "谁", "何时", "哪里",
        "多少", "是不是", "是否", "吗", "呢",
        "なぜ", "どう", "なに", "いつ", "どこ", "だれ",
    )

    private val multipleChoiceMarkers = listOf(
        "A.", "B.", "C.", "D.", "(A)", "(B)", "(C)", "(D)",
        "A、", "B、", "C、", "D、", "①", "②", "③", "④",
    )

    fun detect(text: String): QuestionSignal {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return QuestionSignal(false, 0f, listOf("no text"))

        val reasons = ArrayList<String>()
        var score = 0f

        if (trimmed.contains('?') || trimmed.contains('？')) {
            score += 0.45f
            reasons.add("contains a question mark")
        }

        val lower = trimmed.lowercase()
        val latinHits = latinInterrogatives.filter { containsWord(lower, it) }
        if (latinHits.isNotEmpty()) {
            score += 0.25f
            reasons.add("interrogative word: " + latinHits.take(3).joinToString(", "))
        }

        val cjkHits = cjkInterrogatives.filter { trimmed.contains(it) }
        if (cjkHits.isNotEmpty()) {
            score += 0.25f
            reasons.add("interrogative marker: " + cjkHits.take(3).joinToString(", "))
        }

        val choiceHits = multipleChoiceMarkers.count { trimmed.contains(it) }
        if (choiceHits >= 2) {
            score += 0.3f
            reasons.add("multiple-choice layout (" + choiceHits.toString() + " option markers)")
        }

        if (reasons.isEmpty()) reasons.add("no interrogative signal found")

        val confidence = score.coerceAtMost(1f)
        return QuestionSignal(
            isQuestion = confidence >= THRESHOLD,
            confidence = confidence,
            reasons = reasons,
        )
    }

    /** Whole-word containment for Latin scripts, plain containment otherwise. */
    private fun containsWord(haystack: String, needle: String): Boolean {
        var index = haystack.indexOf(needle)
        while (index >= 0) {
            val before = if (index == 0) ' ' else haystack[index - 1]
            val afterIndex = index + needle.length
            val after = if (afterIndex >= haystack.length) ' ' else haystack[afterIndex]
            if (!before.isLetter() && !after.isLetter()) return true
            index = haystack.indexOf(needle, index + 1)
        }
        return false
    }
}
