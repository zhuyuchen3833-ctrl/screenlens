package com.screenlens.capture

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Display
import androidx.annotation.RequiresApi
import com.screenlens.service.ScreenLensAccessibilityService

/**
 * Capture through AccessibilityService.takeScreenshot(), available since API 30.
 *
 * This is the primary path on the reference device (API 36). It shows no consent dialog and is
 * rate limited by the system to roughly one call per 0.3 s, which suits long-press capture and
 * caps real-time mode at low frame rates.
 */
class AccessibilityCaptureSource(
    private val serviceProvider: () -> ScreenLensAccessibilityService?,
) : CaptureSource {

    override val id: String = ID

    override fun isAvailable(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && serviceProvider() != null

    override fun unavailableReason(): String? = when {
        Build.VERSION.SDK_INT < Build.VERSION_CODES.R ->
            "Accessibility screenshots need Android 11 (API 30) or newer; this device is API " +
                Build.VERSION.SDK_INT + "."
        serviceProvider() == null ->
            "The ScreenLens accessibility service is not enabled. Turn it on in Settings, " +
                "then come back."
        else -> null
    }

    override fun capture(callback: (CaptureOutcome) -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            callback(
                CaptureOutcome.Failure(
                    CaptureFailure.SERVICE_NOT_RUNNING,
                    unavailableReason() ?: "Unsupported API level",
                ),
            )
            return
        }
        captureOnR(callback)
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun captureOnR(callback: (CaptureOutcome) -> Unit) {
        val service = serviceProvider()
        if (service == null) {
            callback(
                CaptureOutcome.Failure(
                    CaptureFailure.SERVICE_NOT_RUNNING,
                    unavailableReason() ?: "Service not running",
                ),
            )
            return
        }

        val startedAt = System.currentTimeMillis()
        val handler = Handler(Looper.getMainLooper())
        var delivered = false

        // Defensive timeout: "the callback never arrives" must surface as an explicit failure
        // rather than a UI that silently does nothing.
        val timeout = Runnable {
            if (!delivered) {
                delivered = true
                callback(
                    CaptureOutcome.Failure(
                        CaptureFailure.TIMEOUT,
                        "No screenshot result within " + (TIMEOUT_MS / 1000) + " s.",
                    ),
                )
            }
        }
        handler.postDelayed(timeout, TIMEOUT_MS)

        val takeCallback = object : AccessibilityService.TakeScreenshotCallback {
            override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                if (delivered) {
                    runCatching { result.hardwareBuffer.close() }
                    return
                }
                delivered = true
                handler.removeCallbacks(timeout)

                val outcome = try {
                    val buffer = result.hardwareBuffer
                    // The wrapped bitmap is hardware-backed: it must be copied into a software
                    // bitmap before the buffer is closed, or pixel access (and the thumbnail)
                    // fails later.
                    val bitmap = Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)
                        ?.copy(Bitmap.Config.ARGB_8888, false)
                    buffer.close()
                    if (bitmap == null) {
                        CaptureOutcome.Failure(
                            CaptureFailure.UNKNOWN,
                            "The screenshot buffer could not be decoded.",
                        )
                    } else {
                        CaptureOutcome.Success(
                            bitmap = bitmap,
                            sourceId = ID,
                            capturedAtMs = System.currentTimeMillis(),
                            latencyMs = System.currentTimeMillis() - startedAt,
                            originalWidth = bitmap.width,
                            originalHeight = bitmap.height,
                        )
                    }
                } catch (t: Throwable) {
                    CaptureOutcome.Failure(
                        CaptureFailure.UNKNOWN,
                        "Screenshot decode failed: " + t.message,
                    )
                }
                callback(outcome)
            }

            override fun onFailure(errorCode: Int) {
                if (delivered) return
                delivered = true
                handler.removeCallbacks(timeout)
                callback(CaptureOutcome.Failure(mapError(errorCode), describeError(errorCode)))
            }
        }

        try {
            service.takeScreenshot(Display.DEFAULT_DISPLAY, handler::post, takeCallback)
        } catch (t: Throwable) {
            if (!delivered) {
                delivered = true
                handler.removeCallbacks(timeout)
                callback(
                    CaptureOutcome.Failure(
                        CaptureFailure.UNKNOWN,
                        "takeScreenshot threw: " + t.message,
                    ),
                )
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun mapError(errorCode: Int): CaptureFailure = when (errorCode) {
        AccessibilityService.ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS ->
            CaptureFailure.PERMISSION_DENIED
        AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT ->
            CaptureFailure.RATE_LIMITED
        AccessibilityService.ERROR_TAKE_SCREENSHOT_INVALID_DISPLAY ->
            CaptureFailure.UNAVAILABLE
        else -> CaptureFailure.UNKNOWN
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun describeError(errorCode: Int): String = when (errorCode) {
        AccessibilityService.ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS ->
            "The system denied the screenshot: the accessibility service lost its access."
        AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT ->
            "The system rate limits screenshots to about one every 0.3 s. Try again in a moment."
        AccessibilityService.ERROR_TAKE_SCREENSHOT_INVALID_DISPLAY ->
            "The requested display is not valid for a screenshot."
        AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR ->
            "The system reported an internal screenshot error."
        else -> "Screenshot failed with system error code " + errorCode + "."
    }

    companion object {
        const val ID = "accessibility"
        private const val TIMEOUT_MS = 5_000L
    }
}
