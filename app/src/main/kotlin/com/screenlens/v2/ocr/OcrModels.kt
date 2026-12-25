package com.screenlens.v2.ocr

import android.graphics.Rect

enum class ScriptKind {
    HAN,
    LATIN,
    JAPANESE,
    KOREAN,
    MIXED,
    UNKNOWN,
}

data class OcrBlock(
    val text: String,
    val boundingBox: Rect,
    val script: ScriptKind,
    val lineCount: Int = 1,
)

data class OcrResult(
    val blocks: List<OcrBlock>,
    val imageWidth: Int,
    val imageHeight: Int,
    val latencyMs: Long,
)

sealed interface OcrOutcome {
    data class Success(val result: OcrResult) : OcrOutcome
    data class Failure(val message: String) : OcrOutcome
}
