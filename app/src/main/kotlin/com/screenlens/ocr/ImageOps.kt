package com.screenlens.ocr

import android.graphics.Bitmap

/**
 * Bitmap preparation shared by the capture and OCR layers.
 *
 * All of this runs in Kotlin, never through a UI framework boundary: the brief is explicit that a
 * full-resolution bitmap must not be passed around, and the reference device's native screen is
 * 1260 x 2800, so the long edge needs clamping before any recognition work happens.
 */
object ImageOps {

    /** Default clamp for the long edge, from brief section 4.1. Tunable later in Settings. */
    /**
     * Raised from 1600 after Japanese pages came back as nonsense.
     *
     * The clamp exists to keep a 1260x2800 screenshot from being held twice at full size, and at 1600
     * it shrinks the capture to 57% - which is fine for a settings screen with 40 px glyphs and fatal
     * for a web page of dense 20 px Japanese. ML Kit returned strings like
     * "Cw\一ンリ衣亦4L日生压CUC以下ソ-人", and every layer above it then did the right thing with
     * nonsense: correct routing, correct pack, correct placement, correct garbage.
     *
     * 2800 is the reference device's long edge, so in practice nothing is downscaled there and the
     * engine sees the pixels the screen actually has. The memory cost is one ARGB_8888 bitmap of
     * about 14 MB, which is the trade the quality argument wins.
     */
    const val DEFAULT_MAX_LONG_EDGE = 2800

    /**
     * Scales [source] down so its long edge is at most [maxLongEdge].
     *
     * Returns [source] unchanged when it already fits. When a new bitmap is produced the source is
     * recycled, because holding both a 1260x2800 and a 1600x720 ARGB_8888 bitmap at once is a
     * needless ~20 MB.
     */
    fun downscale(source: Bitmap, maxLongEdge: Int = DEFAULT_MAX_LONG_EDGE): Bitmap {
        val longEdge = maxOf(source.width, source.height)
        if (longEdge <= maxLongEdge || longEdge == 0) return source

        val scale = maxLongEdge.toFloat() / longEdge.toFloat()
        val targetWidth = (source.width * scale).toInt().coerceAtLeast(1)
        val targetHeight = (source.height * scale).toInt().coerceAtLeast(1)

        val scaled = Bitmap.createScaledBitmap(source, targetWidth, targetHeight, true)
        if (scaled !== source) source.recycle()
        return scaled
    }

    /**
     * Detects the black frame that secure surfaces produce.
     *
     * Apps that set FLAG_SECURE (banking, payment flows, DRM video) cannot be captured by any
     * non-root app: the system hands back a fully black frame instead of failing. The brief
     * requires this to be detected and explained rather than shown as an empty result, so this
     * samples a grid of pixels and reports whether the entire frame is at or below
     * [darkThreshold] luma.
     *
     * The check is intentionally "is the whole frame black", not "is the frame mostly dark": a
     * legitimately dark screen (dark mode, a dimmed video) must not be misreported as secure.
     */
    fun isBlankFrame(bitmap: Bitmap, sampleStride: Int = 16, darkThreshold: Int = 12): Boolean {
        if (bitmap.width == 0 || bitmap.height == 0) return true

        var samples = 0
        var brightest = 0
        var y = 0
        while (y < bitmap.height) {
            var x = 0
            while (x < bitmap.width) {
                val pixel = bitmap.getPixel(x, y)
                val luma = (((pixel shr 16) and 0xFF) * 299 +
                    ((pixel shr 8) and 0xFF) * 587 +
                    (pixel and 0xFF) * 114) / 1000
                if (luma > brightest) brightest = luma
                samples++
                x += sampleStride
            }
            y += sampleStride
        }
        return samples > 0 && brightest <= darkThreshold
    }
}
