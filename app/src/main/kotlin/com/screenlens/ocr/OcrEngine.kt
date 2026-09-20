package com.screenlens.ocr

import android.graphics.Bitmap

/**
 * One OCR backend.
 *
 * The brief requires the engine to be swappable behind a single interface so the app can run on a
 * Google-free ROM. [isAvailable] must be honest: it is what lets the selector fall through to the
 * next engine, and what the diagnostics screen reports to the user.
 */
interface OcrEngine {

    val id: String

    fun isAvailable(): Boolean

    /** Human-readable explanation of why [isAvailable] is false, or null when it is true. */
    fun unavailableReason(): String?

    /** Runs recognition. [callback] is invoked exactly once, on the main thread. */
    /**
     * [sourceLanguageHint] is the language the user said the screen is in, and engines use it to pick
     * a model. Engines that have only one model ignore it, which is why it is a hint rather than a
     * requirement.
     */
    fun recognize(
        bitmap: Bitmap,
        sourceLanguageHint: String = "auto",
        callback: (OcrOutcome) -> Unit,
    )
}

object OcrEngines {
    const val ML_KIT = "mlkit_text_recognition"
    const val RAPID_OCR = "rapidocr_onnx"
}
