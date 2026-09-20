package com.screenlens.translate.offline

import java.text.Normalizer

/**
 * SentencePiece's `nmt_nfkc` normalisation, expressed as NFKC plus a small table of exceptions.
 *
 * SentencePiece normally carries a *precompiled charsmap*: a 237 KB compiled trie that folds
 * compatibility characters. Porting that trie would be the single largest and most error-prone piece
 * of a SentencePiece implementation, and it turns out not to be necessary.
 *
 * `nmt_nfkc` is NFKC with a handful of deliberate deviations, and the JVM already does NFKC. So the
 * table shipped with a pack is only the **difference**, derived by running the model's own normaliser
 * over every codepoint that NFKC would change and keeping the ones where they disagree. For the
 * Japanese models that is 189 entries and two kilobytes, against 237 kilobytes of compiled trie.
 *
 * **The file's presence is the signal.** A pack that ships no exception table gets no normalisation,
 * which is correct: the English models declare a null charsmap, so normalising them would break them.
 * A pack that ships one gets NFKC plus the overrides.
 */
class SentencePieceNormalizer private constructor(private val exceptions: Map<Int, String>) {

    /**
     * NFKC, then the overrides, then SentencePiece's `remove_extra_whitespaces`.
     *
     * Order matters: the overrides are stated in terms of what NFKC produces, so they can only be
     * applied afterwards, and whitespace collapsing comes last because several overrides produce
     * whitespace that should then be collapsed like any other.
     */
    fun normalize(text: String): String {
        val folded = Normalizer.normalize(text, Normalizer.Form.NFKC)
        val builder = StringBuilder(folded.length + 8)

        var index = 0
        while (index < folded.length) {
            val codePoint = folded.codePointAt(index)
            val replacement = exceptions[codePoint]
            if (replacement != null) {
                builder.append(replacement)
            } else {
                builder.appendCodePoint(codePoint)
            }
            index += Character.charCount(codePoint)
        }

        return COLLAPSE.replace(builder.toString(), " ").trim()
    }

    companion object {
        /**
         * SentencePiece's own whitespace handling, spelled out rather than relying on `\s`, which on
         * the JVM is ASCII-only and would silently leave ideographic spaces alone.
         */
        private val COLLAPSE = Regex(
            "[\\t\\n\\u000B\\u000C\\r \\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029" +
                "\\u202F\\u205F\\u3000]+",
        )

        /** No normalisation at all, for packs whose model declares a null charsmap. */
        val IDENTITY = SentencePieceNormalizer(emptyMap())

        /** Reads the `codepoint<TAB>replacement` table shipped alongside a pack. */
        fun parse(text: String): SentencePieceNormalizer {
            val map = HashMap<Int, String>()
            for (line in text.lineSequence()) {
                if (line.isBlank() || line.startsWith("#")) continue
                val tab = line.indexOf('\t')
                if (tab <= 0) continue
                val codePoint = line.substring(0, tab).trim().toIntOrNull(16) ?: continue
                map[codePoint] = line.substring(tab + 1).removeSuffix("\r")
            }
            return SentencePieceNormalizer(map)
        }
    }
}
