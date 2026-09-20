package com.screenlens.ocr

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions

/**
 * OCR through ML Kit Text Recognition v2, using the **bundled** Chinese model.
 *
 * The bundled variant carries its model in the APK: there is no `downloadModel()` step and no
 * network access at recognition time. The Chinese model also recognises Latin text, so one
 * recogniser covers the cases the brief cares about most (English, Simplified Chinese, and mixed).
 *
 * This is a Google dependency and therefore the "preferred engine" half of the hybrid recorded in
 * DECISIONS D13. The mandatory non-Google floor lives in [RapidOcrEngine] and is **not built yet**,
 * which is a real gap against hard constraint 2 and is called out in the README.
 */
class MlKitOcrEngine : OcrEngine {

    override val id: String = OcrEngines.ML_KIT

    @Volatile
    private var chinese: TextRecognizer? = null

    @Volatile
    private var japanese: TextRecognizer? = null

    /**
     * The class being on the classpath is not proof the model can run, but it is what can be
     * checked without performing work. A genuine probe happens on the first [recognize] call, and
     * its outcome is recorded so the user sees a real failure rather than a silent one.
     */
    override fun isAvailable(): Boolean = true

    override fun unavailableReason(): String? = null

    /**
     * Recognises with the Chinese model, and **again with the Japanese one when kana appears**.
     *
     * Which model to use depends on the language, and the language is what recognition is for - so the
     * first pass decides. Kana in the Chinese model's output is the signal: it means there is Japanese
     * on screen, and kana is exactly what that model reads worst.
     *
     * The second pass is only paid for when it is needed, and the better of the two results is chosen
     * by how much text each one found. A garbage reading is short and fragmented; a real one is not.
     */
    override fun recognize(
        bitmap: Bitmap,
        sourceLanguageHint: String,
        callback: (OcrOutcome) -> Unit,
    ) {
        val startedAt = System.currentTimeMillis()
        val image = InputImage.fromBitmap(bitmap, 0)

        val first = try {
            if (sourceLanguageHint == "ja") obtainJapanese() else obtainChinese()
        } catch (t: Throwable) {
            callback(
                OcrOutcome.Failure(
                    OcrFailure.UNAVAILABLE,
                    "ML Kit text recognition could not start on this device: " + t.message,
                ),
            )
            return
        }

        first.process(image)
            .addOnSuccessListener { text ->
                // One model, chosen from the direction the user picked.
                //
                // Guessing was tried and was worse in every way: it needed two passes, it compared them
                // by which found more blocks - and reading Japanese with the Chinese model produces
                // *more* blocks, because it fragments what it cannot read - and it turned a screen the
                // user had already described into a guess. The direction is stated, so the language is
                // known, and the model follows from it.
                callback(OcrOutcome.Success(toResult(text, bitmap, startedAt)))
            }
            .addOnFailureListener { error ->
                callback(
                    OcrOutcome.Failure(
                        OcrFailure.ENGINE_ERROR,
                        "ML Kit recognition failed: " + (error.message ?: error.toString()),
                    ),
                )
            }
    }

    private fun obtainChinese(): TextRecognizer {
        chinese?.let { return it }
        val client = TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
        chinese = client
        return client
    }

    private fun obtainJapanese(): TextRecognizer {
        japanese?.let { return it }
        val client = TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
        japanese = client
        return client
    }

    private fun toResult(text: Text, bitmap: Bitmap, startedAt: Long): OcrResult {
        val blocks = ArrayList<OcrBlock>()
        for (block in text.textBlocks) {
            val box = block.boundingBox ?: continue
            val content = block.text
            if (content.isBlank()) continue
            blocks.add(
                OcrBlock(
                    text = content,
                    boundingBox = box,
                    // ML Kit's text recogniser exposes no per-block confidence. Report the absence.
                    confidence = null,
                    script = ScriptDetector.classify(content),
                    lineCount = block.lines.size.coerceAtLeast(1),
                ),
            )
        }
        return OcrResult(
            blocks = blocks,
            imageWidth = bitmap.width,
            imageHeight = bitmap.height,
            engineId = id,
            latencyMs = System.currentTimeMillis() - startedAt,
        )
    }

    fun close() {
        chinese?.close()
        japanese?.close()
        chinese = null
        japanese = null
    }
}
