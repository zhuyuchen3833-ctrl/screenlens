package com.screenlens.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.screenlens.ocr.OcrBlock
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Draws a captured frame with the OCR bounding boxes overlaid.
 *
 * The brief requires per-block boxes to be visible - they are what the later in-place overlay
 * rendering depends on - so this is the M4 proof that the geometry is real and correctly scaled.
 * The bitmap is letterboxed to fit and the boxes are transformed with the same scale and offset,
 * so a mismatch between text and box would be immediately visible.
 */
@Composable
fun BoxedPreview(bitmap: Bitmap, blocks: List<OcrBlock>, modifier: Modifier = Modifier) {
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    val boxColor = Color(0xFF1A73E8)

    Canvas(modifier = modifier) {
        if (bitmap.width == 0 || bitmap.height == 0) return@Canvas

        val scale = min(size.width / bitmap.width, size.height / bitmap.height)
        val dx = (size.width - bitmap.width * scale) / 2f
        val dy = (size.height - bitmap.height * scale) / 2f

        drawImage(
            image = image,
            dstOffset = IntOffset(dx.roundToInt(), dy.roundToInt()),
            dstSize = IntSize(
                (bitmap.width * scale).roundToInt(),
                (bitmap.height * scale).roundToInt(),
            ),
        )

        for (block in blocks) {
            val box = block.boundingBox
            drawRect(
                color = boxColor,
                topLeft = Offset(dx + box.left * scale, dy + box.top * scale),
                size = Size(box.width() * scale, box.height() * scale),
                style = Stroke(width = 3f),
            )
        }
    }
}
