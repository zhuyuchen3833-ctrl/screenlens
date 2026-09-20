package com.screenlens.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.screenlens.R
import com.screenlens.answer.AnswerEngine
import com.screenlens.answer.AnswerRequestGate
import com.screenlens.answer.AnswerStore
import com.screenlens.answer.QuestionDetector
import com.screenlens.ocr.OcrStore
import com.screenlens.translate.TranslationStore

/**
 * Auto-answer: an independent, off-by-default feature with a privacy gate in front of it.
 *
 * Each requirement from brief 4.5 maps to something visible here: a separate toggle, a first-enable
 * privacy notice naming the exact endpoint, a detector that explains itself with a manual override,
 * the answer rendered separately from any translation and labelled AI-generated, and a visibly
 * disabled toggle when the online engine is missing.
 */
/**
 * The answering pass settings.
 *
 * **Not reachable from the interface in this build.** It is kept because it is finished and verified -
 * the privacy notice, the question detector and the six-per-minute request gate all work - so bringing
 * it back should be a navigation entry rather than a rewrite. Nothing calls into it while it is hidden:
 * the capture path never triggers it.
 */
@Composable
fun AnswerSection() {
    val context = LocalContext.current
    val engine = remember { AnswerEngine(configProvider = { TranslationStore.onlineConfig() }) }
    val gate = remember { AnswerRequestGate() }

    var showPrivacyNotice by remember { mutableStateOf(false) }
    val onlineReady = TranslationStore.onlineConfig().isComplete
    val noTextMessage = stringResource(R.string.ocr_none)

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        BodyText(stringResource(R.string.answer_desc))

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = stringResource(
                    if (AnswerStore.enabled) R.string.answer_enabled else R.string.answer_disabled,
                ),
                style = MaterialTheme.typography.bodyLarge,
            )
            Switch(
                checked = AnswerStore.enabled,
                enabled = onlineReady,
                onCheckedChange = { wanted ->
                    if (wanted && !AnswerStore.privacyAcknowledged) {
                        showPrivacyNotice = true
                    } else {
                        AnswerStore.setEnabled(context, wanted)
                    }
                },
            )
        }

        if (!onlineReady) BodyText(stringResource(R.string.answer_needs_online))

        BodyText(AnswerStore.status)

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionButton(onClick = {
                val text = OcrStore.lastResult?.fullText.orEmpty()
                if (text.isBlank()) {
                    AnswerStore.reportError(noTextMessage)
                } else {
                    AnswerStore.recordSignal(QuestionDetector.detect(text))
                }
            }) { Text(text = stringResource(R.string.action_detect)) }

            ActionButton(
                onClick = {
                    val text = OcrStore.lastResult?.fullText.orEmpty()
                    if (text.isBlank()) {
                        AnswerStore.reportError(noTextMessage)
                    } else {
                        requestAnswer(engine, gate, text, requireStable = false)
                    }
                },
                enabled = !AnswerStore.busy && onlineReady && AnswerStore.enabled,
            ) { Text(text = stringResource(R.string.action_answer_now)) }
        }

        AnswerStore.lastSignal?.let { signal ->
            EmphasisText(
                if (signal.isQuestion) {
                    stringResource(R.string.question_is, (signal.confidence * 100f).toInt())
                } else {
                    stringResource(R.string.question_is_not)
                },
            )
            signal.reasons.forEach { reason -> BodyText("  - " + reason) }
        }

        if (AnswerStore.busy) BodyText(stringResource(R.string.answer_busy))

        if (AnswerStore.streaming.isNotEmpty()) {
            BodyText(stringResource(R.string.translation_streaming))
            BodyText(AnswerStore.streaming)
        }

        AnswerStore.lastFailure?.let { failure -> BodyText(failure) }

        val answer = AnswerStore.lastAnswer
        val question = AnswerStore.lastQuestion
        if (answer != null && question != null) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.answer_source_title),
                style = MaterialTheme.typography.titleSmall,
            )
            BodyText(question)

            Spacer(Modifier.height(6.dp))
            Text(
                text = stringResource(
                    R.string.answer_result_title,
                    AnswerStore.lastModel ?: "",
                    AnswerStore.lastLatencyMs,
                ),
                style = MaterialTheme.typography.titleSmall,
            )
            EmphasisText(stringResource(R.string.answer_caveat))
            EmphasisText(answer)

            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ActionButton(
                    onClick = {
                        requestFollowUp(engine, question, answer, "Explain more, in more detail.")
                    },
                    enabled = !AnswerStore.busy && onlineReady,
                ) { Text(text = stringResource(R.string.action_explain_more)) }

                ActionButton(
                    onClick = { requestFollowUp(engine, question, answer, "Why is that the answer?") },
                    enabled = !AnswerStore.busy && onlineReady,
                ) { Text(text = stringResource(R.string.action_why)) }
            }
        }

        BodyText(stringResource(R.string.answer_requests, AnswerStore.requestCount))
    }

    if (showPrivacyNotice) {
        AlertDialog(
            onDismissRequest = { showPrivacyNotice = false },
            title = { Text(text = stringResource(R.string.privacy_title)) },
            text = {
                Text(
                    text = stringResource(
                        R.string.privacy_body,
                        TranslationStore.baseUrl.ifBlank { "-" },
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    AnswerStore.acknowledgePrivacy(context)
                    AnswerStore.setEnabled(context, true)
                    showPrivacyNotice = false
                }) { Text(text = stringResource(R.string.privacy_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { showPrivacyNotice = false }) {
                    Text(text = stringResource(R.string.cancel))
                }
            },
        )
    }
}

private fun requestAnswer(
    engine: AnswerEngine,
    gate: AnswerRequestGate,
    text: String,
    requireStable: Boolean,
) {
    val question = text.trim()
    when (val decision = gate.tryAcquire(question, System.currentTimeMillis(), requireStable)) {
        is AnswerRequestGate.Decision.Deny -> AnswerStore.reportError(decision.reason)
        is AnswerRequestGate.Decision.Allow -> {
            AnswerStore.markBusy(true)
            engine.answer(
                question = question,
                surroundingText = question,
                targetLanguage = TranslationStore.targetLanguage,
                onDelta = { delta -> AnswerStore.appendDelta(delta) },
                callback = { outcome -> AnswerStore.publishAnswer(question, outcome) },
            )
        }
    }
}

private fun requestFollowUp(
    engine: AnswerEngine,
    question: String,
    previousAnswer: String,
    followUp: String,
) {
    AnswerStore.markBusy(true)
    engine.followUp(
        previousQuestion = question,
        previousAnswer = previousAnswer,
        followUp = followUp,
        targetLanguage = TranslationStore.targetLanguage,
        onDelta = { delta -> AnswerStore.appendDelta(delta) },
        callback = { outcome -> AnswerStore.publishAnswer(question, outcome) },
    )
}
