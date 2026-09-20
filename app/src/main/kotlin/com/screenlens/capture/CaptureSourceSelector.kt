package com.screenlens.capture

import android.content.Context
import com.screenlens.service.ScreenLensAccessibilityService

/**
 * Chooses the capture backend from the measured API level, exactly as the brief requires.
 *
 * The user override lives in Settings and arrives in M9; for now the automatic choice is the only
 * behaviour, and it is reported in diagnostics so the user can always see what ran.
 */
object CaptureSourceSelector {

    fun accessibility(): CaptureSource =
        AccessibilityCaptureSource { ScreenLensAccessibilityService.current() }

    fun mediaProjection(): CaptureSource = MediaProjectionCaptureSource()

    /**
     * Returns the best available source, or null when none can run, together with the reason.
     */
    fun select(context: Context): Selection {
        val candidates = listOf(accessibility(), mediaProjection())
        candidates.firstOrNull { it.isAvailable() }?.let { return Selection(it, null) }
        val reasons = candidates.mapNotNull { source ->
            source.unavailableReason()?.let { source.id + ": " + it }
        }
        return Selection(null, reasons.joinToString(" "))
    }

    data class Selection(val source: CaptureSource?, val unavailableReason: String?)
}
