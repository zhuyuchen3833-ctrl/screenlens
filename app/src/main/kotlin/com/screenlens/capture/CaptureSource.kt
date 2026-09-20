package com.screenlens.capture

/**
 * One capture backend.
 *
 * The brief requires a single abstraction with more than one implementation, selected
 * automatically from the measured API level with a user override in Settings. Output is always an
 * [CaptureOutcome]; a raw Bitmap must never cross a component boundary.
 */
interface CaptureSource {

    /** Stable identifier, surfaced in diagnostics so the user can see which backend ran. */
    val id: String

    /** Whether this source can be used right now. */
    fun isAvailable(): Boolean

    /** Human-readable explanation of why [isAvailable] is false, or null when it is true. */
    fun unavailableReason(): String?

    /** Runs one capture. [callback] is invoked exactly once, on the main thread. */
    fun capture(callback: (CaptureOutcome) -> Unit)
}
