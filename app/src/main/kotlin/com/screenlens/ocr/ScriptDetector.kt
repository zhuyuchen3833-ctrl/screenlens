package com.screenlens.ocr

/**
 * Classifies text by counting characters in Unicode script ranges.
 *
 * This is a heuristic and is labelled as one. It exists because the brief asks each OCR block to
 * carry a detected script, and because knowing whether a block is Chinese, Latin or mixed is what
 * makes the later source-language and target-language decisions sensible.
 *
 * Japanese is decided by kana rather than by Han characters, because Han characters alone cannot
 * distinguish Chinese from Japanese - kana can, and it never appears in Chinese text.
 */
object ScriptDetector {

    private const val HAN_START = 0x4E00
    private const val HAN_END = 0x9FFF
    private const val HAN_EXT_A_START = 0x3400
    private const val HAN_EXT_A_END = 0x4DBF
    private const val KANA_START = 0x3040
    private const val KANA_END = 0x30FF
    private const val HANGUL_START = 0xAC00
    private const val HANGUL_END = 0xD7AF
    private const val HANGUL_JAMO_START = 0x1100
    private const val HANGUL_JAMO_END = 0x11FF

    fun classify(text: String): ScriptKind {
        var han = 0
        var latin = 0
        var kana = 0
        var hangul = 0

        for (character in text) {
            val code = character.code
            when {
                (code in HAN_START..HAN_END) || (code in HAN_EXT_A_START..HAN_EXT_A_END) -> han++
                code in KANA_START..KANA_END -> kana++
                (code in HANGUL_START..HANGUL_END) || (code in HANGUL_JAMO_START..HANGUL_JAMO_END) ->
                    hangul++
                (code in 0x41..0x5A) || (code in 0x61..0x7A) -> latin++
            }
        }

        return when {
            kana > 0 -> ScriptKind.JAPANESE
            hangul > 0 -> ScriptKind.KOREAN
            han > 0 && latin > 0 -> ScriptKind.MIXED
            han > 0 -> ScriptKind.HAN
            latin > 0 -> ScriptKind.LATIN
            else -> ScriptKind.UNKNOWN
        }
    }
}
