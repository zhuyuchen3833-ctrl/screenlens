package com.screenlens.ocr

import android.graphics.Bitmap

/**
 * The mandatory non-Google OCR floor: RapidOCR / PaddleOCR PP-OCR models through ONNX Runtime.
 *
 * **Deliberately not implemented, and it fails loudly rather than silently.**
 *
 * Why it is a stub right now: it needs ONNX Runtime plus converted, int8-quantised PaddleOCR
 * models, and building those packs is milestone M5 (and needs a Python toolchain this machine does
 * not yet have). The brief's section 4.3 also lists Tesseract as an easier fallback, but that would
 * be a second engine to maintain, so it is not being started until M5 decides the pack format.
 *
 * This is the single biggest outstanding gap in the project and it is stated in plain words in the
 * README: **until this engine exists, OCR requires Google Play Services**, which contradicts hard
 * constraint 2. Reporting that honestly is more useful than pretending the floor is in place.
 */
class RapidOcrEngine : OcrEngine {

    override val id: String = OcrEngines.RAPID_OCR

    override fun isAvailable(): Boolean = false

    override fun unavailableReason(): String =
        "The on-device RapidOCR/PaddleOCR engine is not implemented yet. It needs ONNX Runtime and " +
            "converted model packs, which is milestone M5. Until then OCR requires ML Kit, which is " +
            "a known gap against the no-Google floor."

    override fun recognize(
        bitmap: Bitmap,
        sourceLanguageHint: String,
        callback: (OcrOutcome) -> Unit,
    ) {
        callback(OcrOutcome.Failure(OcrFailure.UNAVAILABLE, unavailableReason()))
    }
}
