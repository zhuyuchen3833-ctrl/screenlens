package com.screenlens.v2.overlay

import android.graphics.Bitmap
import android.graphics.Rect

object PatchColorSampler {
    private const val QUANTISE_SHIFT = 3
    private const val BUCKETS = 32 * 32 * 32
    const val FALLBACK_ARGB: Int = 0xFFFFFFFF.toInt()

    private val histogramBuf = ThreadLocal.withInitial { IntArray(BUCKETS) }
    private val rowBuf = ThreadLocal<IntArray>()

    fun sample(bitmap: Bitmap, box: Rect): Int {
        if (bitmap.isRecycled) return FALLBACK_ARGB
        val left = box.left.coerceIn(0, bitmap.width - 1)
        val top = box.top.coerceIn(0, bitmap.height - 1)
        val right = box.right.coerceIn(left + 1, bitmap.width)
        val bottom = box.bottom.coerceIn(top + 1, bitmap.height)
        val width = right - left
        val height = bottom - top
        if (width < 2 || height < 2) return FALLBACK_ARGB

        val histogram = histogramBuf.get()!!
        histogram.fill(0)
        var row = rowBuf.get()
        if (row == null || row.size < width) {
            row = IntArray(width)
            rowBuf.set(row)
        }

        val strideX = (width / 48).coerceAtLeast(1)
        val strideY = (height / 48).coerceAtLeast(1)
        var samples = 0
        var y = top
        while (y < bottom) {
            bitmap.getPixels(row, 0, width, left, y, width, 1)
            var x = 0
            while (x < width) {
                val p = row[x]
                val idx = (((p shr 16) and 0xFF) shr QUANTISE_SHIFT shl 10) or
                    (((p shr 8) and 0xFF) shr QUANTISE_SHIFT shl 5) or
                    ((p and 0xFF) shr QUANTISE_SHIFT)
                histogram[idx]++
                samples++
                x += strideX
            }
            y += strideY
        }
        if (samples == 0) return FALLBACK_ARGB
        var bestIdx = -1
        var bestCount = 0
        for (i in histogram.indices) {
            if (histogram[i] > bestCount) {
                bestCount = histogram[i]
                bestIdx = i
            }
        }
        if (bestIdx < 0) return FALLBACK_ARGB
        val half = 1 shl (QUANTISE_SHIFT - 1)
        val r = ((((bestIdx shr 10) and 0x1F) shl QUANTISE_SHIFT) or half).coerceAtMost(255)
        val g = ((((bestIdx shr 5) and 0x1F) shl QUANTISE_SHIFT) or half).coerceAtMost(255)
        val b = (((bestIdx and 0x1F) shl QUANTISE_SHIFT) or half).coerceAtMost(255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
}
