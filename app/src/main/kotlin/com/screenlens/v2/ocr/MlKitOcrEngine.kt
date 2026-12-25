package com.screenlens.v2.ocr

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions

object MlKitOcrEngine {
    @Volatile
    private var chinese: TextRecognizer? = null
    @Volatile
    private var japanese: TextRecognizer? = null

    fun recognize(bitmap: Bitmap, sourceLanguageHint: String = "auto", callback: (OcrOutcome) -> Unit) {
        val startedAt = System.currentTimeMillis()
        val image = InputImage.fromBitmap(bitmap, 0)
        val recognizer = try {
            if (sourceLanguageHint == "ja") obtainJapanese() else obtainChinese()
        } catch (t: Throwable) {
            callback(OcrOutcome.Failure("ML Kit init failed: ${t.message}"))
            return
        }
        recognizer.process(image)
            .addOnSuccessListener { text -> callback(OcrOutcome.Success(toResult(text, bitmap, startedAt))) }
            .addOnFailureListener { e -> callback(OcrOutcome.Failure("OCR failed: ${e.message ?: e}")) }
    }

    @Synchronized
    private fun obtainChinese(): TextRecognizer =
        chinese ?: TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build()).also { chinese = it }

    @Synchronized
    private fun obtainJapanese(): TextRecognizer =
        japanese ?: TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build()).also { japanese = it }

    private fun toResult(text: Text, bitmap: Bitmap, startedAt: Long): OcrResult {
        val blocks = ArrayList<OcrBlock>(text.textBlocks.size)
        for (block in text.textBlocks) {
            val box = block.boundingBox ?: continue
            val content = block.text
            if (content.isBlank()) continue
            blocks.add(
                OcrBlock(
                    text = content,
                    boundingBox = box,
                    script = ScriptDetector.classify(content),
                    lineCount = block.lines.size.coerceAtLeast(1),
                ),
            )
        }
        return OcrResult(
            blocks = blocks,
            imageWidth = bitmap.width,
            imageHeight = bitmap.height,
            latencyMs = System.currentTimeMillis() - startedAt,
        )
    }
}
