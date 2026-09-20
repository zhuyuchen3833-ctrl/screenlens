package com.screenlens.capture

/**
 * Capture through MediaProjection + VirtualDisplay + ImageReader.
 *
 * **Deliberately not implemented yet, and it fails loudly rather than silently.**
 *
 * The reference device is API 36, where the accessibility source is always preferred. At API >= 34
 * a mediaProjection-type foreground service needs FOREGROUND_SERVICE_MEDIA_PROJECTION *and* a
 * fresh user consent for every capture session, which would break the one-tap long-press flow
 * outright. It is only genuinely required for API < 30 devices, which v1 does not target.
 *
 * Shipping an explicit "not implemented" here is the brief's requirement ("prefer explicit failure
 * over silent fallback"): if the selector ever falls through to this source, the user is told
 * exactly why nothing happened instead of seeing an empty result.
 */
class MediaProjectionCaptureSource : CaptureSource {

    override val id: String = ID

    override fun isAvailable(): Boolean = false

    override fun unavailableReason(): String =
        "The MediaProjection backend is not implemented in v1. The accessibility backend is " +
            "used instead, which needs Android 11 (API 30) or newer."

    override fun capture(callback: (CaptureOutcome) -> Unit) {
        callback(
            CaptureOutcome.Failure(CaptureFailure.UNAVAILABLE, unavailableReason()),
        )
    }

    companion object {
        const val ID = "media_projection"
    }
}
