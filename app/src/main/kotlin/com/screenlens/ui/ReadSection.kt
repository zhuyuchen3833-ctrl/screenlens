package com.screenlens.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import com.screenlens.R
import com.screenlens.capture.CaptureOutcome
import com.screenlens.capture.CaptureStore
import com.screenlens.ocr.OcrStore

/**
 * What the app last saw and last read: the capture, the recognition, the boxes, and the debug-frame
 * switch. All of it is measured output rather than settings, which is why it lives in one card.
 */
@Composable
fun ReadSection() {
    val capture = CaptureStore.lastOutcome

    BodyText(stringResource(R.string.capture_attempts, CaptureStore.attemptCount))

    when (capture) {
        null -> BodyText(stringResource(R.string.capture_none))

        is CaptureOutcome.Failure -> {
            EmphasisText(stringResource(R.string.failed_with_reason, capture.reason.name))
            BodyText(capture.message)
        }

        is CaptureOutcome.Success -> {
            EmphasisText(
                if (capture.wasDownscaled) {
                    stringResource(
                        R.string.capture_dims,
                        capture.width,
                        capture.height,
                        capture.originalWidth,
                        capture.originalHeight,
                    )
                } else {
                    stringResource(R.string.capture_dims_plain, capture.width, capture.height)
                },
            )
            BodyText(stringResource(R.string.capture_meta, capture.sourceId, capture.latencyMs))
        }
    }

    Spacer(Modifier.height(2.dp))
    BodyText(stringResource(R.string.ocr_attempts, OcrStore.attemptCount))

    val failure = OcrStore.lastFailure
    val result = OcrStore.lastResult

    if (failure != null) {
        EmphasisText(stringResource(R.string.failed_with_reason, failure.reason.name))
        BodyText(failure.message)
    }

    if (result == null) {
        if (failure == null) BodyText(stringResource(R.string.ocr_none))
        DebugFrameRow()
        return
    }

    EmphasisText(
        stringResource(R.string.ocr_summary, result.blocks.size, result.engineId, result.latencyMs),
    )

    if (capture is CaptureOutcome.Success) {
        Spacer(Modifier.height(4.dp))
        BoxedPreview(
            bitmap = capture.bitmap,
            blocks = result.blocks,
            modifier = Modifier
                .fillMaxWidth()
                .height(360.dp),
        )
        Spacer(Modifier.height(4.dp))
        Image(
            bitmap = capture.bitmap.asImageBitmap(),
            contentDescription = null,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 1.dp),
            contentScale = ContentScale.Fit,
        )
    }

    if (result.blocks.isEmpty()) {
        BodyText(stringResource(R.string.ocr_no_text))
    } else {
        result.blocks.take(10).forEach { block ->
            BodyText("[" + block.script.name + "] " + block.text.replace("\n", " "))
        }
        if (result.blocks.size > 10) {
            BodyText(stringResource(R.string.ocr_more, result.blocks.size - 10))
        }
    }

    DebugFrameRow()
}

@Composable
private fun DebugFrameRow() {
    Spacer(Modifier.height(2.dp))
    androidx.compose.foundation.layout.Row(
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
    ) {
        Text(text = stringResource(R.string.debug_save_frames))
        Switch(
            checked = CaptureStore.debugSaveEnabled,
            onCheckedChange = { enabled -> CaptureStore.debugSaveEnabled = enabled },
        )
    }
    BodyText(stringResource(R.string.debug_frames_note))
    CaptureStore.lastDebugFramePath?.let { path ->
        BodyText(stringResource(R.string.debug_saved_path, path))
    }
}
