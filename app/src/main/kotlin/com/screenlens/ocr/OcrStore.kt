package com.screenlens.ocr

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Process-wide holder for the most recent OCR outcome, so the overlay service can produce a result
 * and the Compose UI can render it.
 */
object OcrStore {

    var lastResult: OcrResult? by mutableStateOf(null)
        private set

    var lastFailure: OcrOutcome.Failure? by mutableStateOf(null)
        private set

    var attemptCount: Int by mutableStateOf(0)
        private set

    fun publish(outcome: OcrOutcome) {
        attemptCount++
        when (outcome) {
            is OcrOutcome.Success -> {
                lastResult = outcome.result
                lastFailure = null
            }
            is OcrOutcome.Failure -> {
                lastResult = null
                lastFailure = outcome
            }
        }
    }

    fun reset() {
        lastResult = null
        lastFailure = null
        attemptCount = 0
    }
}
