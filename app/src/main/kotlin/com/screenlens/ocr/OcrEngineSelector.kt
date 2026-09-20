package com.screenlens.ocr

/**
 * Chooses an OCR backend, preferring the better-quality engine and falling through to the
 * non-Google one.
 *
 * Engines are held as singletons: ML Kit's recogniser is expensive to construct and holds a native
 * model, so building a new one per capture would be wasteful.
 */
object OcrEngineSelector {

    val mlKitEngine: OcrEngine by lazy { MlKitOcrEngine() }
    val rapidOcrEngine: OcrEngine by lazy { RapidOcrEngine() }

    fun select(): Selection {
        val candidates = listOf(mlKitEngine, rapidOcrEngine)
        candidates.firstOrNull { it.isAvailable() }?.let { return Selection(it, null) }
        val reasons = candidates.mapNotNull { engine ->
            engine.unavailableReason()?.let { engine.id + ": " + it }
        }
        return Selection(null, reasons.joinToString(" "))
    }

    data class Selection(val engine: OcrEngine?, val unavailableReason: String?)
}
