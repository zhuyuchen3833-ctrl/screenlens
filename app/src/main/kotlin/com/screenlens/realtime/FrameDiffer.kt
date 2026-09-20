package com.screenlens.realtime

import android.graphics.Bitmap
import android.graphics.Rect

/**
 * Detects what changed between two frames.
 *
 * The brief's real-time mode requires "re-captures the screen, detects changed text regions, and
 * OCRs only what changed". Comparing full-resolution bitmaps would cost more than the OCR it is
 * meant to save, so both frames are reduced to a coarse grayscale grid (a few thousand cells) and
 * compared there. The result is a bounding box in *source* coordinates, suitable for cropping.
 *
 * This is deliberately conservative: if too much of the screen changed, the caller should OCR the
 * whole frame rather than a box that has grown to cover almost all of it.
 */
object FrameDiffer {

    data class Diff(
        /** Axis-aligned changed region in the original frame's coordinates, or null if nothing changed. */
        val changedRegion: Rect?,
        /** Fraction of sampled cells that changed, 0..1. */
        val changedFraction: Float,
    )

    private const val GRID_WIDTH = 48
    private const val GRID_HEIGHT = 96

    /** Per-cell luma difference that counts as a change. Chosen to ignore dithering and antialiasing. */
    private const val CELL_THRESHOLD = 26

    /** Above this fraction, OCRing the whole frame is cheaper than cropping a box that big. */
    const val WHOLE_FRAME_FRACTION = 0.55f

    fun compare(previous: Grid?, current: Bitmap): Pair<Grid, Diff> {
        val grid = toGrid(current)
        if (previous == null || previous.cells.size != grid.cells.size) {
            return grid to Diff(null, 1f)
        }

        var changed = 0
        var minX = Int.MAX_VALUE
        var minY = Int.MAX_VALUE
        var maxX = -1
        var maxY = -1

        for (row in 0 until GRID_HEIGHT) {
            for (column in 0 until GRID_WIDTH) {
                val index = row * GRID_WIDTH + column
                val delta = kotlin.math.abs(grid.cells[index] - previous.cells[index])
                if (delta >= CELL_THRESHOLD) {
                    changed++
                    if (column < minX) minX = column
                    if (column > maxX) maxX = column
                    if (row < minY) minY = row
                    if (row > maxY) maxY = row
                }
            }
        }

        if (changed == 0) return grid to Diff(null, 0f)

        val fraction = changed.toFloat() / (GRID_WIDTH * GRID_HEIGHT).toFloat()
        val region = Rect(
            minX * current.width / GRID_WIDTH,
            minY * current.height / GRID_HEIGHT,
            (maxX + 1) * current.width / GRID_WIDTH,
            (maxY + 1) * current.height / GRID_HEIGHT,
        )
        return grid to Diff(region, fraction)
    }

    /** Expands a changed region by a margin so text at its edge is not cut in half. */
    fun expand(region: Rect, frameWidth: Int, frameHeight: Int, marginPercent: Int = 6): Rect {
        val marginX = frameWidth * marginPercent / 100
        val marginY = frameHeight * marginPercent / 100
        return Rect(
            (region.left - marginX).coerceAtLeast(0),
            (region.top - marginY).coerceAtLeast(0),
            (region.right + marginX).coerceAtMost(frameWidth),
            (region.bottom + marginY).coerceAtMost(frameHeight),
        )
    }

    /** Coarse grayscale representation of a frame. */
    class Grid(val cells: IntArray)

    private fun toGrid(bitmap: Bitmap): Grid {
        val cells = IntArray(GRID_WIDTH * GRID_HEIGHT)
        val scaled = Bitmap.createScaledBitmap(bitmap, GRID_WIDTH, GRID_HEIGHT, true)
        var index = 0
        for (y in 0 until GRID_HEIGHT) {
            for (x in 0 until GRID_WIDTH) {
                val pixel = scaled.getPixel(x, y)
                cells[index] = (((pixel shr 16) and 0xFF) * 299 +
                    ((pixel shr 8) and 0xFF) * 587 +
                    (pixel and 0xFF) * 114) / 1000
                index++
            }
        }
        if (scaled !== bitmap) scaled.recycle()
        return Grid(cells)
    }
}
