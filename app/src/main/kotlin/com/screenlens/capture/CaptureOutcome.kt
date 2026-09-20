package com.screenlens.capture

import android.graphics.Bitmap

/**
 * Everything the rest of the app is allowed to know about a capture attempt.
 *
 * A bitmap is held here only in memory. Per the brief's privacy rule, screenshots are never
 * persisted unless the user has explicitly turned on debug frame saving.
 */
sealed interface CaptureOutcome {

    data class Success(
        val bitmap: Bitmap,
        val sourceId: String,
        val capturedAtMs: Long,
        val latencyMs: Long,
        val originalWidth: Int,
        val originalHeight: Int,
    ) : CaptureOutcome {
        val width: Int get() = bitmap.width
        val height: Int get() = bitmap.height
        val wasDownscaled: Boolean get() = width != originalWidth || height != originalHeight
    }

    data class Failure(
        val reason: CaptureFailure,
        val message: String,
    ) : CaptureOutcome
}

/**
 * Failure reasons are deliberately specific. The brief requires explicit failure over silent
 * fallback, so every reason has to be explainable to the user in plain language.
 */
enum class CaptureFailure {
    /** No capture implementation is usable on this device right now. */
    UNAVAILABLE,

    /** API level is too low for this source, or the accessibility service is not enabled. */
    SERVICE_NOT_RUNNING,

    /** The system refused the request; on API 30+ this is the accessibility-access error. */
    PERMISSION_DENIED,

    /** The system rate limits screenshots to roughly one per 0.3 s. */
    RATE_LIMITED,

    /** The source never called back. Treated as an explicit failure rather than a hang. */
    TIMEOUT,

    /** The frame came back entirely black, which is what FLAG_SECURE surfaces produce. */
    SECURE_WINDOW,

    UNKNOWN,
}
