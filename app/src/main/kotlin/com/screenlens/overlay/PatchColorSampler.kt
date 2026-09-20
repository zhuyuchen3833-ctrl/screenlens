package com.screenlens.overlay

import android.graphics.Bitmap
import android.graphics.Rect

/**
 * Picks the colour a patch should be filled with, by looking at what it covers.
 *
 * Filling every box with one colour makes the screen look like it was gone over with a highlighter.
 * Instead each patch takes the colour of the original text's background.
 *
 * Averaging the box is the obvious approach and the wrong one: the box contains the text itself, so
 * a black-on-white paragraph averages to a muddy grey. What is wanted is the *background* colour,
 * and text is a minority of the pixels, so the most frequent colour in a coarse histogram estimates
 * it better than the mean. Quantising to 5 bits per channel keeps the histogram small enough to be
 * cheap while still separating the handful of flat colours real interfaces use.
 */
object PatchColorSampler {

    private const val QUANTISE_SHIFT = 3
    private const val BUCKETS = 32 * 32 * 32

    /** Used when the region cannot be sampled. */
    const val FALLBACK_ARGB: Int = 0xFFFFFFFF.toInt()

    fun sample(bitmap: Bitmap, box: Rect): Int {
        if (bitmap.isRecycled) return FALLBACK_ARGB

        val left = box.left.coerceIn(0, bitmap.width - 1)
        val top = box.top.coerceIn(0, bitmap.height - 1)
        val right = box.right.coerceIn(left + 1, bitmap.width)
        val bottom = box.bottom.coerceIn(top + 1, bitmap.height)
        if (right - left < 2 || bottom - top < 2) return FALLBACK_ARGB

        val histogram = IntArray(BUCKETS)
        var samples = 0

        // A stride keeps this cheap on large boxes; identifying a background colour does not need
        // every pixel.
        val strideX = ((right - left) / 48).coerceAtLeast(1)
        val strideY = ((bottom - top) / 48).coerceAtLeast(1)

        var y = top
        while (y < bottom) {
            var x = left
            while (x < right) {
                val pixel = bitmap.getPixel(x, y)
                val index = (((pixel shr 16) and 0xFF) shr QUANTISE_SHIFT shl 10) or
                    (((pixel shr 8) and 0xFF) shr QUANTISE_SHIFT shl 5) or
                    ((pixel and 0xFF) shr QUANTISE_SHIFT)
                histogram[index]++
                samples++
                x += strideX
            }
            y += strideY
        }

        if (samples == 0) return FALLBACK_ARGB

        var bestIndex = -1
        var bestCount = 0
        for (index in histogram.indices) {
            if (histogram[index] > bestCount) {
                bestCount = histogram[index]
                bestIndex = index
            }
        }
        if (bestIndex < 0) return FALLBACK_ARGB

        // Reconstruct the centre of the winning bucket.
        val half = 1 shl (QUANTISE_SHIFT - 1)
        val r = ((((bestIndex shr 10) and 0x1F) shl QUANTISE_SHIFT) or half).coerceAtMost(255)
        val g = ((((bestIndex shr 5) and 0x1F) shl QUANTISE_SHIFT) or half).coerceAtMost(255)
        val b = (((bestIndex and 0x1F) shl QUANTISE_SHIFT) or half).coerceAtMost(255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
}
