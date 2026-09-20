package com.screenlens.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.text.TextPaint
import android.view.View

/**
 * Draws every translation patch in one pass.
 *
 * Design notes, several of which come from reading how the open-source overlay-translator project
 * solves the same problem (see docs/THIRD_PARTY.md):
 *
 *  - **One view, one window.** A window per block would mean dozens of overlay windows on a busy
 *    screen; a single full-screen non-touchable view draws them all with one surface.
 *  - **The patch takes the colour of what it covers.** Filling every box with the same colour looks
 *    like a highlighter pen over the UI. The caller samples the average colour of the original text
 *    region, so the patch sits on the screen the way the original text did.
 *  - **Text colour follows the background.** Black or white is chosen from the background's
 *    luminance rather than fixed, because sampled backgrounds range from white settings pages to
 *    dark games.
 *  - **Font size is binary-searched, not stepped.** Stepping down by a fixed ratio is slower and
 *    lands on a worse fit; searching for the largest size that still fits is what the framework's own
 *    auto-size does.
 */
class InPlaceView(context: Context) : View(context) {

    private val patches = ArrayList<TextPatch>()

    private val backgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.LEFT
    }

    fun setPatches(newPatches: List<TextPatch>) {
        patches.clear()
        patches.addAll(newPatches)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        for (patch in patches) drawPatch(canvas, patch)
    }

    private fun drawPatch(canvas: Canvas, patch: TextPatch) {
        if (patch.width <= 1f || patch.height <= 1f) return

        backgroundPaint.color = patch.backgroundArgb
        canvas.drawRect(RectF(patch.left, patch.top, patch.right, patch.bottom), backgroundPaint)

        textPaint.color = patch.explicitTextColorArgb ?: readableTextColour(patch.backgroundArgb)

        val fitted = fitText(patch)
        textPaint.textSize = fitted.textSize
        var baseline = patch.top + (patch.height - fitted.totalHeight) / 2f - textPaint.fontMetrics.top
        for (line in fitted.lines) {
            canvas.drawText(line, patch.left + HORIZONTAL_PADDING, baseline, textPaint)
            baseline += fitted.lineHeight
        }
    }

    private class FittedText(
        val lines: List<String>,
        val textSize: Float,
        val lineHeight: Float,
        val totalHeight: Float,
    )

    private class Attempt(val fits: Boolean, val fitted: FittedText)

    private fun fitText(patch: TextPatch): FittedText {
        val usableWidth = (patch.width - HORIZONTAL_PADDING * 2f).coerceAtLeast(MIN_USABLE_WIDTH)
        val upper = (patch.maxTextSizePx ?: (patch.height * START_SIZE_RATIO))
            .coerceIn(MIN_TEXT_SIZE, MAX_TEXT_SIZE)

        // Binary search for the largest size that still fits, exactly as TextView auto-size does.
        var low = MIN_TEXT_SIZE
        var high = upper
        var best: FittedText? = null
        while (high - low > SIZE_SEARCH_EPSILON) {
            val candidate = (low + high) / 2f
            val attempt = layoutAt(patch.text, usableWidth, patch.height, candidate)
            if (attempt.fits) {
                best = attempt.fitted
                low = candidate
            } else {
                high = candidate
            }
        }
        if (best != null) return best

        // Nothing fits even at the floor; return the floor layout so the caller can decide whether to
        // draw the box at all or enlarge it.
        return layoutAt(patch.text, usableWidth, patch.height, MIN_TEXT_SIZE).fitted
    }

    private fun layoutAt(text: String, usableWidth: Float, maxHeight: Float, size: Float): Attempt {
        textPaint.textSize = size
        val lineHeight = (textPaint.fontMetrics.bottom - textPaint.fontMetrics.top) * LINE_SPACING
        val lines = wrap(text, usableWidth)
        val total = lineHeight * lines.size
        val withinWidth = lines.all { textPaint.measureText(it) <= usableWidth }
        return Attempt(
            fits = withinWidth && total <= maxHeight,
            fitted = FittedText(lines, size, lineHeight, total),
        )
    }

    /**
     * Wraps text to [maxWidth].
     *
     * Breaking on spaces alone is correct for Latin text and completely wrong for Chinese, Japanese
     * and Korean: those have no spaces, so an entire paragraph is a single "word" that cannot be
     * broken. The binary size search then finds nothing that fits and the text is drawn as one line
     * running far outside its box. CJK is therefore broken between characters.
     */
    private fun wrap(text: String, maxWidth: Float): List<String> {
        val lines = ArrayList<String>()
        var current = StringBuilder()

        for (token in tokenize(text)) {
            if (current.isEmpty()) {
                current.append(token.trimStart())
                continue
            }
            if (textPaint.measureText(current.toString() + token) <= maxWidth) {
                current.append(token)
            } else {
                lines.add(current.toString().trimEnd())
                current = StringBuilder(token.trimStart())
            }
        }
        if (current.isNotEmpty()) lines.add(current.toString().trimEnd())
        return if (lines.isEmpty()) listOf(text) else lines
    }

    /**
     * Splits text into breakable units: a Latin word together with its trailing space, or one CJK
     * character. A unit larger than the box is kept whole rather than dropped - there is nothing
     * better to do with a single character that does not fit.
     */
    private fun tokenize(text: String): List<String> {
        val tokens = ArrayList<String>()
        val buffer = StringBuilder()
        for (character in text) {
            when {
                isCjk(character) -> {
                    if (buffer.isNotEmpty()) {
                        tokens.add(buffer.toString())
                        buffer.clear()
                    }
                    tokens.add(character.toString())
                }
                character == ' ' -> {
                    buffer.append(character)
                    tokens.add(buffer.toString())
                    buffer.clear()
                }
                else -> buffer.append(character)
            }
        }
        if (buffer.isNotEmpty()) tokens.add(buffer.toString())
        return tokens
    }

    private fun isCjk(character: Char): Boolean {
        val code = character.code
        return (code in 0x3040..0x30FF) ||   // kana
            (code in 0x3400..0x4DBF) ||       // CJK extension A
            (code in 0x4E00..0x9FFF) ||       // CJK unified
            (code in 0xAC00..0xD7AF) ||       // hangul syllables
            (code in 0xF900..0xFAFF) ||       // CJK compatibility
            (code in 0xFF00..0xFFEF)          // fullwidth forms
    }

    private fun readableTextColour(background: Int): Int {
        val luma = (Color.red(background) * 299 + Color.green(background) * 587 +
            Color.blue(background) * 114) / 1000
        return if (luma < 140) Color.WHITE else Color.BLACK
    }

    companion object {
        private const val HORIZONTAL_PADDING = 6f
        private const val MIN_USABLE_WIDTH = 12f
        private const val START_SIZE_RATIO = 1.15f
        private const val LINE_SPACING = 1.08f
        private const val SIZE_SEARCH_EPSILON = 0.5f
        const val MIN_TEXT_SIZE = 14f
        const val MAX_TEXT_SIZE = 220f
    }
}
