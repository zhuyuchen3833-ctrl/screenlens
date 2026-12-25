package com.screenlens.v2.capture

import android.graphics.Bitmap

enum class CaptureFailure {
    SERVICE_NOT_RUNNING,
    PERMISSION_DENIED,
    RATE_LIMITED,
    SECURE_WINDOW,
    TIMEOUT,
    UNKNOWN,
}

sealed interface CaptureOutcome {
    data class Success(
        val bitmap: Bitmap,
        val latencyMs: Long,
        val originalWidth: Int,
        val originalHeight: Int,
    ) : CaptureOutcome

    data class Failure(
        val reason: CaptureFailure,
        val message: String,
    ) : CaptureOutcome
}
