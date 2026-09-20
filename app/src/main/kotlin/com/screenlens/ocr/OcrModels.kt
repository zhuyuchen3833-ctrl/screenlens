package com.screenlens.ocr

import android.graphics.Rect

/**
 * Script families the app distinguishes.
 *
 * Deliberately coarse: it exists to drive target-language selection and to label a result, not to
 * be a full language identifier.
 */
enum class ScriptKind {
    HAN,
    LATIN,
    JAPANESE,
    KOREAN,
    MIXED,
    UNKNOWN,
}

/**
 * One recognised block.
 *
 * The brief requires the text, an axis-aligned bounding box, a confidence score and the detected
 * script. Confidence is nullable on purpose: ML Kit's text recogniser does not report a per-block
 * confidence, and inventing a number would be worse than admitting there isn't one.
 */
data class OcrBlock(
    val text: String,
    val boundingBox: Rect,
    val confidence: Float?,
    val script: ScriptKind,
    /**
     * How many text lines the engine found in this block.
     *
     * Needed to estimate the original font size: a block's height covers all its lines, so the
     * glyph size is roughly height / lineCount. Using the raw height makes a three-line paragraph
     * look like one enormous line.
     */
    val lineCount: Int = 1,
)

data class OcrResult(
    val blocks: List<OcrBlock>,
    val imageWidth: Int,
    val imageHeight: Int,
    val engineId: String,
    val latencyMs: Long,
) {
    val fullText: String get() = blocks.joinToString("\n") { it.text }
}

sealed interface OcrOutcome {
    data class Success(val result: OcrResult) : OcrOutcome
    data class Failure(val reason: OcrFailure, val message: String) : OcrOutcome
}

enum class OcrFailure {
    /** No OCR implementation can run on this device. */
    UNAVAILABLE,

    /** The engine was reachable but failed while processing. */
    ENGINE_ERROR,

    /** The engine never called back. */
    TIMEOUT,
}
