package com.screenlens.overlay

import android.graphics.Rect
import android.graphics.RectF

/**
 * Converts recognition boxes into overlay view coordinates.
 *
 * Three coordinate spaces are involved, and confusing them is the classic way to render every patch
 * in the wrong place:
 *
 *  1. **capture space** - the downscaled bitmap OCR ran on (e.g. 720 x 1600). Boxes from the OCR
 *     engine are in this space and nowhere else.
 *  2. **screen space** - the real display (e.g. 1260 x 2800).
 *  3. **view space** - the overlay window's own coordinates.
 *
 * The second to third step was measured rather than assumed: the overlay window is inset by the
 * status bar, so its origin is (0, 126) on the reference device and its height is correspondingly
 * smaller. See docs/DEVICE_NOTES.md. No scaling is involved between screen and view - the window is
 * 1:1 with the display and merely shifted - so the conversion is a translation.
 */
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

    /**
     * Maps a capture-space box to view space, or null when it cannot be drawn.
     *
     * A box that lands partly above the window origin is clipped rather than discarded - losing a
     * whole patch because two of its pixels are under the status bar would be worse - but a box that
     * ends up entirely outside is dropped.
     */
    fun toView(captureBox: Rect): RectF? {
        if (captureWidth <= 0 || captureHeight <= 0 || displayWidth <= 0 || displayHeight <= 0) {
            return null
        }
        val scaleX = displayWidth.toFloat() / captureWidth.toFloat()
        val scaleY = displayHeight.toFloat() / captureHeight.toFloat()

        val viewRect = RectF(
            captureBox.left * scaleX - viewOriginX,
            captureBox.top * scaleY - viewOriginY,
            captureBox.right * scaleX - viewOriginX,
            captureBox.bottom * scaleY - viewOriginY,
        )

        if (viewRect.right <= 0f || viewRect.bottom <= 0f ||
            viewRect.left >= viewWidth.toFloat() || viewRect.top >= viewHeight.toFloat()
        ) {
            return null
        }
        return viewRect
    }
}
