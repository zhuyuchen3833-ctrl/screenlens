package com.screenlens.realtime

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Measured numbers from the real-time loop.
 *
 * The brief demands "measurable FPS and a battery impact number reported honestly" and explicitly
 * says not to describe real-time as live subtitling. Everything here is measured, never a target.
 */
object RealtimeStats {

    var iterations: Int by mutableStateOf(0)
        private set

    var lastFrameMs: Long by mutableStateOf(0L)
        private set

    var averageFrameMs: Long by mutableStateOf(0L)
        private set

    var measuredFps: Float by mutableStateOf(0f)
        private set

    var lastChangedFraction: Float by mutableStateOf(0f)
        private set

    var lastOcrBlocks: Int by mutableStateOf(0)
        private set

    var lastSkipped: Boolean by mutableStateOf(false)
        private set

    /**
     * Iterations that actually produced a recognition.
     *
     * Reported separately from [iterations] because they are not the same thing: the system rate
     * limits accessibility screenshots to roughly one per 0.3 s, so at a 5 fps target a meaningful
     * share of iterations are skipped. Quoting only the loop rate would overstate what the user
     * gets.
     */
    var usefulIterations: Int by mutableStateOf(0)
        private set

    var measuredUsefulFps: Float by mutableStateOf(0f)
        private set

    var lastNote: String by mutableStateOf("Not started.")
        private set

    var running: Boolean by mutableStateOf(false)
        private set

    private var totalFrameMs = 0L
    private var firstIterationAtMs = 0L

    fun onIteration(
        frameMs: Long,
        changedFraction: Float,
        blocks: Int,
        skipped: Boolean,
        note: String,
    ) {
        val now = SystemClock.elapsedRealtime()
        if (iterations == 0) firstIterationAtMs = now
        iterations++
        lastFrameMs = frameMs
        totalFrameMs += frameMs
        averageFrameMs = if (iterations > 0) totalFrameMs / iterations else 0L

        // The loop rate, not the frame-processing rate. An earlier version reported
        // 1000 / frameMs, which is how fast a frame is *processed* and says nothing about how often
        // the loop actually runs - it read 5.1 fps while the loop was genuinely doing 2 fps.
        if (!skipped) usefulIterations++

        val elapsed = now - firstIterationAtMs
        measuredFps = if (elapsed > 0L && iterations > 1) {
            (iterations - 1) * 1000f / elapsed.toFloat()
        } else {
            0f
        }
        measuredUsefulFps = if (elapsed > 0L && usefulIterations > 1) {
            (usefulIterations - 1) * 1000f / elapsed.toFloat()
        } else {
            0f
        }
        lastChangedFraction = changedFraction
        lastOcrBlocks = blocks
        lastSkipped = skipped
        lastNote = note
    }

    fun markRunning(value: Boolean) {
        running = value
        if (value) reset()
    }

    fun reset() {
        iterations = 0
        usefulIterations = 0
        measuredUsefulFps = 0f
        lastFrameMs = 0L
        averageFrameMs = 0L
        measuredFps = 0f
        lastChangedFraction = 0f
        lastOcrBlocks = 0
        lastSkipped = false
        totalFrameMs = 0L
        firstIterationAtMs = 0L
        lastNote = "Running."
    }
}
