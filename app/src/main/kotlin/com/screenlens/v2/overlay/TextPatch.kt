package com.screenlens.v2.overlay

data class TextPatch(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val text: String,
    val backgroundArgb: Int,
    val maxTextSizePx: Float,
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
}
