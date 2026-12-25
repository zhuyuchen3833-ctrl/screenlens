package com.screenlens.v2.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.text.TextPaint
import android.view.View

class InPlaceView(context: Context) : View(context) {
    private val density = context.resources.displayMetrics.density
    private val padX = (4.5f * density).coerceAtLeast(8f)
    private val cornerRadius = (6.5f * density).coerceAtLeast(12f)

    private val prepared = ArrayList<PreparedPatch>()
    private val scratch = StringBuilder(64)
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = (0.85f * density).coerceAtLeast(1.2f)
    }
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.LEFT }

    private class PreparedPatch(
        val rect: RectF,
        val bg: Int,
        val border: Int,
        val fg: Int,
        val lines: List<String>,
        val textSize: Float,
        val lineHeight: Float,
        val startBaseline: Float,
    )

    private class Fitted(val lines: List<String>, val size: Float, val lineHeight: Float, val totalHeight: Float)

    fun setPatches(patches: List<TextPatch>) {
        prepared.clear()
        for (p in patches) {
            if (p.width <= 1f || p.height <= 1f) continue
            val fitted = fitText(p)
            textPaint.textSize = fitted.size
            val baseline = p.top + (p.height - fitted.totalHeight) / 2f - textPaint.fontMetrics.top
            val dark = isDark(p.backgroundArgb)
            val glassBg = (GLASS_ALPHA shl 24) or (p.backgroundArgb and 0x00FFFFFF)
            val border = if (dark) 0x45FFFFFF else 0x22000000
            val fg = if (dark) Color.WHITE else Color.parseColor("#0F172A")
            prepared.add(
                PreparedPatch(
                    rect = RectF(p.left, p.top, p.right, p.bottom),
                    bg = glassBg,
                    border = border,
                    fg = fg,
                    lines = fitted.lines,
                    textSize = fitted.size,
                    lineHeight = fitted.lineHeight,
                    startBaseline = baseline,
                ),
            )
        }
        visibility = if (prepared.isEmpty()) GONE else VISIBLE
        invalidate()
    }

    /** Clears patches immediately in memory without destroying the underlying window surface. */
    fun clearPatches() {
        prepared.clear()
        visibility = GONE
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        for (p in prepared) {
            bgPaint.color = p.bg
            canvas.drawRoundRect(p.rect, cornerRadius, cornerRadius, bgPaint)
            borderPaint.color = p.border
            canvas.drawRoundRect(p.rect, cornerRadius, cornerRadius, borderPaint)
            textPaint.color = p.fg
            textPaint.textSize = p.textSize
            var y = p.startBaseline
            val x = p.rect.left + padX
            for (line in p.lines) {
                canvas.drawText(line, x, y, textPaint)
                y += p.lineHeight
            }
        }
    }

    private fun fitText(patch: TextPatch): Fitted {
        val usableW = (patch.width - padX * 2f).coerceAtLeast(12f)
        val paragraphs = patch.text.split('\n').map { tokenize(it) }
        var low = MIN_TEXT
        var high = patch.maxTextSizePx.coerceIn(MIN_TEXT, MAX_TEXT)
        var best: Fitted? = null
        while (high - low > 0.5f) {
            val mid = (low + high) / 2f
            val (ok, fitted) = layout(paragraphs, usableW, patch.height, mid)
            if (ok) {
                best = fitted
                low = mid
            } else {
                high = mid
            }
        }
        return best ?: layout(paragraphs, usableW, patch.height, MIN_TEXT).second
    }

    private fun layout(paragraphs: List<List<String>>, w: Float, maxH: Float, size: Float): Pair<Boolean, Fitted> {
        textPaint.textSize = size
        val lh = (textPaint.fontMetrics.bottom - textPaint.fontMetrics.top) * 1.08f
        val lines = ArrayList<String>(paragraphs.size)
        var fitsW = true
        for (tokens in paragraphs) {
            if (tokens.isEmpty()) {
                lines.add("")
                continue
            }
            if (!wrapInto(tokens, w, lines)) fitsW = false
        }
        val total = lh * lines.size
        return (fitsW && total <= maxH) to Fitted(lines, size, lh, total)
    }

    private fun wrapInto(tokens: List<String>, maxW: Float, out: MutableList<String>): Boolean {
        val cur = StringBuilder()
        var ok = true
        for (tok in tokens) {
            if (cur.isEmpty()) {
                cur.append(tok.trimStart())
                continue
            }
            scratch.setLength(0)
            scratch.append(cur).append(tok)
            if (textPaint.measureText(scratch, 0, scratch.length) <= maxW) {
                cur.append(tok)
            } else {
                val line = cur.toString().trimEnd()
                if (textPaint.measureText(line) > maxW) ok = false
                out.add(line)
                cur.setLength(0)
                cur.append(tok.trimStart())
            }
        }
        if (cur.isNotEmpty()) {
            val line = cur.toString().trimEnd()
            if (textPaint.measureText(line) > maxW) ok = false
            out.add(line)
        }
        return ok
    }

    private fun tokenize(text: String): List<String> {
        val out = ArrayList<String>()
        val buf = StringBuilder()
        for (ch in text) {
            val c = ch.code
            val cjk = c in 0x3040..0x30FF || c in 0x3400..0x4DBF ||
                c in 0x4E00..0x9FFF || c in 0xAC00..0xD7AF ||
                c in 0xF900..0xFAFF || c in 0xFF00..0xFFEF
            when {
                cjk -> {
                    if (buf.isNotEmpty()) { out.add(buf.toString()); buf.clear() }
                    out.add(ch.toString())
                }
                ch == ' ' -> {
                    buf.append(ch)
                    out.add(buf.toString())
                    buf.clear()
                }
                else -> buf.append(ch)
            }
        }
        if (buf.isNotEmpty()) out.add(buf.toString())
        return out
    }

    private fun isDark(bg: Int): Boolean {
        val luma = (Color.red(bg) * 299 + Color.green(bg) * 587 + Color.blue(bg) * 114) / 1000
        return luma < 140
    }

    companion object {
        // ~76% opacity frosted glass tint: lets original tone subtly show through while keeping text crisp.
        private const val GLASS_ALPHA = 0xC2
        private const val MIN_TEXT = 14f
        private const val MAX_TEXT = 200f
    }
}
