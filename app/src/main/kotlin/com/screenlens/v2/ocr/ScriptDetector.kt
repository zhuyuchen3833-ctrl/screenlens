package com.screenlens.v2.ocr

object ScriptDetector {
    fun classify(text: String): ScriptKind {
        var han = 0
        var kana = 0
        var hangul = 0
        var latin = 0
        for (ch in text) {
            val c = ch.code
            when {
                c in 0x3040..0x30FF -> kana++
                c in 0xAC00..0xD7AF || c in 0x1100..0x11FF -> hangul++
                c in 0x4E00..0x9FFF || c in 0x3400..0x4DBF -> han++
                c in 0x41..0x5A || c in 0x61..0x7A -> latin++
            }
        }
        val total = han + kana + hangul + latin
        if (total == 0) return ScriptKind.UNKNOWN
        if (kana > 0) return ScriptKind.JAPANESE
        if (hangul > 0) return ScriptKind.KOREAN
        if (han > 0 && latin > 0) return ScriptKind.MIXED
        return if (han > 0) ScriptKind.HAN else ScriptKind.LATIN
    }
}
