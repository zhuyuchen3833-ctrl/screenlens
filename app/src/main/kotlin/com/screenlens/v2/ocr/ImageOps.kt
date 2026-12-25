package com.screenlens.v2.ocr

import android.graphics.Bitmap

object ImageOps {
    // Balanced default for fast OCR + small CJK glyph clarity; 2000px cuts pixel count nearly in half vs 2800px.
    const val DEFAULT_MAX_LONG_EDGE = 2000

    fun downscale(source: Bitmap, maxLongEdge: Int = DEFAULT_MAX_LONG_EDGE): Bitmap {
        val longEdge = maxOf(source.width, source.height)
        if (longEdge <= maxLongEdge || longEdge == 0) return source
        val scale = maxLongEdge.toFloat() / longEdge.toFloat()
        val w = (source.width * scale).toInt().coerceAtLeast(1)
        val h = (source.height * scale).toInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(source, w, h, true)
        if (scaled !== source) source.recycle()
        return scaled
    }

    fun isBlankFrame(bitmap: Bitmap, sampleStride: Int = 16, darkThreshold: Int = 12): Boolean {
        if (bitmap.width == 0 || bitmap.height == 0) return true
        val row = IntArray(bitmap.width)
        var samples = 0
        var brightest = 0
        var y = 0
        while (y < bitmap.height) {
            bitmap.getPixels(row, 0, bitmap.width, 0, y, bitmap.width, 1)
            var x = 0
            while (x < bitmap.width) {
                val p = row[x]
                val luma = (((p shr 16) and 0xFF) * 299 + ((p shr 8) and 0xFF) * 587 + (p and 0xFF) * 114) / 1000
                if (luma > brightest) brightest = luma
                samples++
                x += sampleStride
            }
            y += sampleStride
        }
        return samples > 0 && brightest <= darkThreshold
    }
}
