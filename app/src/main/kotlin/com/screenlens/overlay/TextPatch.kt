package com.screenlens.overlay

/**
 * One in-place replacement: the text to draw and where to draw it.
 *
 * Coordinates are in the overlay view's own space. The overlay view is sized to the display and
 * positioned at the origin, so whether these coincide with capture coordinates is exactly what the
 * calibration step measures.
 */
data class TextPatch(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val text: String,
    /** Fill colour for the patch. Callers sample it from the original text region. */
    val backgroundArgb: Int,
    /** Explicit text colour, or null to derive black/white from the background's luminance. */
    val explicitTextColorArgb: Int? = null,
    /** Upper bound for auto-sizing, e.g. estimated from the original text. Null derives it from the box. */
    val maxTextSizePx: Float? = null,
    /** Lines in the original block, used only to sanity-check the estimated size. */
    val sourceLineCount: Int = 1,
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
}
