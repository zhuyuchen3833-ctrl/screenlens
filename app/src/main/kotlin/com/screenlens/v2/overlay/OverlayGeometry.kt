package com.screenlens.v2.overlay

import android.graphics.Rect
import android.graphics.RectF

data class OverlayMapping(
    val captureWidth: Int,
    val captureHeight: Int,
    val displayWidth: Int,
    val displayHeight: Int,
    val viewOriginX: Int,
    val viewOriginY: Int,
    val viewWidth: Int,
    val viewHeight: Int,
) {
    fun toView(captureBox: Rect): RectF? {
        if (captureWidth <= 0 || captureHeight <= 0 || displayWidth <= 0 || displayHeight <= 0) return null
        val scaleX = displayWidth.toFloat() / captureWidth.toFloat()
        val scaleY = displayHeight.toFloat() / captureHeight.toFloat()
        val r = RectF(
            captureBox.left * scaleX - viewOriginX,
            captureBox.top * scaleY - viewOriginY,
            captureBox.right * scaleX - viewOriginX,
            captureBox.bottom * scaleY - viewOriginY,
        )
        if (r.right <= 0f || r.bottom <= 0f || r.left >= viewWidth.toFloat() || r.top >= viewHeight.toFloat()) {
            return null
        }
        return r
    }
}
