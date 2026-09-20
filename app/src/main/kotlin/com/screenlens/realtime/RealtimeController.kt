package com.screenlens.realtime

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.screenlens.capture.CaptureOutcome
import com.screenlens.capture.CaptureSource
import com.screenlens.diagnostics.LongPressRecorder
import com.screenlens.ocr.ImageOps
import com.screenlens.ocr.OcrBlock
import com.screenlens.ocr.OcrEngine
import com.screenlens.ocr.OcrOutcome
import com.screenlens.ocr.OcrResult

/**
 * The real-time loop.
 *
 * Design constraints, all from the brief and from measurement:
 *  - **It is self-pacing, not a fixed timer.** The next iteration is scheduled only after the
 *    previous one completes, so slow frames never pile up on top of each other. A fixed timer would
 *    queue work the device cannot do and would report a frame rate that is not real.
 *  - **It is throttled.** The brief caps the rate at 5 FPS; the achievable rate is far lower once
 *    capture and OCR are counted, and [RealtimeStats] reports what actually happened.
 *  - **It only OCRs what changed.** Frames are compared on a coarse grayscale grid and only the
 *    changed box is recognised, unless so much changed that the whole frame is cheaper.
 *
 * The OCR runs through the same [OcrEngine] abstraction the manual path uses, so the engine badge in
 * a result stays honest about which engine produced it.
 */
class RealtimeController(
    private val context: Context,
    private val captureSourceProvider: () -> CaptureSource?,
    private val ocrEngineProvider: () -> OcrEngine?,
    private val onResult: (OcrResult) -> Unit,
) {

    private val handler = Handler(Looper.getMainLooper())
    private var running = false
    private var previousGrid: FrameDiffer.Grid? = null

    val isRunning: Boolean get() = running

    fun start(intervalMs: Long) {
        if (running) return
        running = true
        previousGrid = null
        RealtimeStats.markRunning(true)
        LongPressRecorder.record(context, "realtime_started interval=" + intervalMs.toString() + "ms")
        handler.postDelayed({ iterate(intervalMs) }, 0L)
    }

    fun stop(note: String) {
        if (!running) return
        running = false
        handler.removeCallbacksAndMessages(null)
        RealtimeStats.markRunning(false)
        RealtimeStats.onIteration(0L, 0f, 0, true, note)
        RealtimeStats.markRunning(false)
        LongPressRecorder.record(context, "realtime_stopped " + note)
    }

    private fun iterate(intervalMs: Long) {
        if (!running) return

        val source = captureSourceProvider()
        if (source == null || !source.isAvailable()) {
            stop("stopped: no capture source (" + (source?.unavailableReason() ?: "none") + ")")
            return
        }

        val startedAt = SystemClock.elapsedRealtime()
        source.capture { outcome ->
            if (!running) return@capture

            when (outcome) {
                is CaptureOutcome.Failure -> {
                    // A black frame is normal in real-time mode (the user opened a secure app), so it
                    // is recorded and the loop continues rather than tearing the session down.
                    RealtimeStats.onIteration(
                        SystemClock.elapsedRealtime() - startedAt,
                        0f,
                        0,
                        true,
                        "skipped: " + outcome.reason.name,
                    )
                    scheduleNext(startedAt, intervalMs)
                }

                is CaptureOutcome.Success -> handleFrame(outcome.bitmap, startedAt, intervalMs)
            }
        }
    }

    private fun handleFrame(bitmap: Bitmap, startedAt: Long, intervalMs: Long) {
        val scaled = ImageOps.downscale(bitmap)
        val (grid, diff) = FrameDiffer.compare(previousGrid, scaled)
        previousGrid = grid

        if (diff.changedRegion == null) {
            if (scaled !== bitmap) scaled.recycle()
            RealtimeStats.onIteration(
                SystemClock.elapsedRealtime() - startedAt,
                0f,
                0,
                true,
                "skipped: nothing changed",
            )
            scheduleNext(startedAt, intervalMs)
            return
        }

        val region: Rect? = if (diff.changedFraction >= FrameDiffer.WHOLE_FRAME_FRACTION) {
            null
        } else {
            FrameDiffer.expand(diff.changedRegion, scaled.width, scaled.height)
        }

        val target = if (region == null) {
            scaled
        } else {
            Bitmap.createBitmap(scaled, region.left, region.top, region.width(), region.height())
        }

        val engine = ocrEngineProvider()
        if (engine == null) {
            if (target !== scaled) target.recycle()
            if (scaled !== bitmap) scaled.recycle()
            stop("stopped: no OCR engine available")
            return
        }

        engine.recognize(target) { ocrOutcome ->
            val frameMs = SystemClock.elapsedRealtime() - startedAt
            val note = if (region == null) {
                "whole frame (change " + percent(diff.changedFraction) + ")"
            } else {
                "region " + region.width().toString() + "x" + region.height().toString() +
                    " (change " + percent(diff.changedFraction) + ")"
            }

            when (ocrOutcome) {
                is OcrOutcome.Success -> {
                    // Boxes come back in crop coordinates; translate them into frame coordinates so
                    // every consumer sees one consistent space.
                    val mapped = if (region == null) {
                        ocrOutcome.result
                    } else {
                        ocrOutcome.result.copy(
                            blocks = ocrOutcome.result.blocks.map { block ->
                                OcrBlock(
                                    text = block.text,
                                    boundingBox = Rect(
                                        block.boundingBox.left + region.left,
                                        block.boundingBox.top + region.top,
                                        block.boundingBox.right + region.left,
                                        block.boundingBox.bottom + region.top,
                                    ),
                                    confidence = block.confidence,
                                    script = block.script,
                                )
                            },
                            imageWidth = scaled.width,
                            imageHeight = scaled.height,
                        )
                    }
                    RealtimeStats.onIteration(
                        frameMs,
                        diff.changedFraction,
                        mapped.blocks.size,
                        false,
                        note,
                    )
                    if (mapped.blocks.isNotEmpty()) onResult(mapped)
                }

                is OcrOutcome.Failure -> RealtimeStats.onIteration(
                    frameMs,
                    diff.changedFraction,
                    0,
                    true,
                    "ocr failed: " + ocrOutcome.reason.name,
                )
            }

            if (target !== scaled) target.recycle()
            if (scaled !== bitmap) scaled.recycle()
            scheduleNext(startedAt, intervalMs)
        }
    }

    /**
     * Schedules the next iteration from *the start of this one*, so the configured rate is honoured
     * when frames are fast and naturally degrades when they are not. It never schedules with a
     * negative delay, which is what would otherwise make the loop spin at full speed.
     */
    private fun scheduleNext(startedAt: Long, intervalMs: Long) {
        if (!running) return
        val elapsed = SystemClock.elapsedRealtime() - startedAt
        val delay = (intervalMs - elapsed).coerceAtLeast(0L)
        handler.postDelayed({ iterate(intervalMs) }, delay)
    }

    /** One decimal place: rounding to whole percent hid a real 0.4% change as "0%". */
    private fun percent(fraction: Float): String =
        String.format("%.1f%%", (fraction * 100f).toDouble())
}
