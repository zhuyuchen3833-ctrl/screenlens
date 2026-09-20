package com.screenlens.capture

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.io.FileOutputStream

/**
 * Process-wide holder for the most recent capture, so the overlay service can produce a result and
 * the Compose UI can render it without the bitmap ever crossing a component boundary.
 *
 * Debug frame saving is **off by default**. The brief makes "screenshots are processed in memory
 * and never persisted" a hard rule, not a comment, so persisting is only ever done when the user
 * has explicitly switched it on for debugging.
 */
object CaptureStore {

    var lastOutcome: CaptureOutcome? by mutableStateOf(null)
        private set

    /** Counts capture attempts, which is what makes the M3 acceptance test measurable. */
    var attemptCount: Int by mutableStateOf(0)
        private set

    var debugSaveEnabled: Boolean by mutableStateOf(false)

    var lastDebugFramePath: String? by mutableStateOf(null)
        private set

    fun publish(outcome: CaptureOutcome, context: Context) {
        attemptCount++
        lastOutcome = outcome

        if (debugSaveEnabled && outcome is CaptureOutcome.Success) {
            lastDebugFramePath = runCatching {
                val dir = File(context.filesDir, "debug_frames").apply { mkdirs() }
                val file = File(dir, "frame_" + outcome.capturedAtMs + ".png")
                FileOutputStream(file).use { stream ->
                    outcome.bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
                }
                file.absolutePath
            }.getOrNull()
        }
    }

    fun reset() {
        lastOutcome = null
        attemptCount = 0
        lastDebugFramePath = null
    }
}
