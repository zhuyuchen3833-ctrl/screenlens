package com.screenlens.answer

import com.screenlens.translate.ChatFailure
import com.screenlens.translate.OpenAiChatClient
import com.screenlens.translate.OnlineConfig
import com.screenlens.translate.TranslationFailure
import java.util.concurrent.Executors

sealed interface AnswerOutcome {
    data class Success(val answer: String, val modelLabel: String, val latencyMs: Long) : AnswerOutcome

    /** Reuses the translation failure taxonomy; the causes are identical (auth, rate, network). */
    data class Failure(val reason: TranslationFailure, val message: String) : AnswerOutcome
}

/**
 * The second pass: answer a question found on screen.
 *
 * Brief 4.5 requires this to be a separate pass rather than folded into translation, so it is a
 * separate call with a different system prompt. It is only ever invoked when the user has switched
 * the feature on, and the gate in [AnswerRequestGate] decides whether a given request is allowed.
 *
 * The prompt is written to push back on risk R7(d) - answers can simply be wrong, especially for
 * maths and for questions whose context was partly off screen. It instructs the model to name what
 * is missing instead of guessing, and the UI labels the output as AI-generated and keeps the source
 * text beside it, because the model's confidence is not evidence.
 */
class AnswerEngine(
    private val configProvider: () -> OnlineConfig,
    private val client: OpenAiChatClient = OpenAiChatClient(),
) {

    fun answer(
        question: String,
        surroundingText: String,
        targetLanguage: String,
        onDelta: (String) -> Unit = {},
        callback: (AnswerOutcome) -> Unit,
    ) {
        val config = configProvider()
        if (!config.isComplete) {
            callback(
                AnswerOutcome.Failure(
                    TranslationFailure.UNAVAILABLE,
                    "Answering needs the online engine, which is not configured.",
                ),
            )
            return
        }

        val context = surroundingText.trim().let {
            if (it.length > MAX_CONTEXT_CHARS) it.substring(0, MAX_CONTEXT_CHARS) else it
        }

        executor.execute {
            run(question, context, targetLanguage, config, onDelta, callback)
        }
    }

    fun followUp(
        previousQuestion: String,
        previousAnswer: String,
        followUp: String,
        targetLanguage: String,
        onDelta: (String) -> Unit = {},
        callback: (AnswerOutcome) -> Unit,
    ) {
        val config = configProvider()
        if (!config.isComplete) {
            callback(
                AnswerOutcome.Failure(
                    TranslationFailure.UNAVAILABLE,
                    "Answering needs the online engine, which is not configured.",
                ),
            )
            return
        }
        val question = "Original question:\n" + previousQuestion +
            "\n\nYour previous answer:\n" + previousAnswer +
            "\n\nFollow-up request: " + followUp
        executor.execute { run(question, "", targetLanguage, config, onDelta, callback) }
    }

    private fun run(
        question: String,
        surroundingText: String,
        targetLanguage: String,
        config: OnlineConfig,
        onDelta: (String) -> Unit,
        callback: (AnswerOutcome) -> Unit,
    ) {
        val userText = if (surroundingText.isEmpty()) {
            question
        } else {
            "Text found on the screen:\n" + surroundingText + "\n\nThe question to answer:\n" + question
        }
        try {
            val chat = client.stream(
                config = config,
                systemPrompt = systemPrompt(targetLanguage),
                userText = userText,
                onDelta = onDelta,
            )
            callback(AnswerOutcome.Success(chat.text, config.model, chat.latencyMs))
        } catch (t: ChatFailure) {
            callback(AnswerOutcome.Failure(t.reason, t.message ?: "Request failed."))
        } catch (t: Throwable) {
            callback(
                AnswerOutcome.Failure(
                    TranslationFailure.NETWORK,
                    "Request failed: " + (t.message ?: t.toString()),
                ),
            )
        }
    }

    private fun systemPrompt(targetLanguage: String): String =
        "Answer the user's question directly in " + targetLanguage + ". Be concise. " +
            "Do not translate the screen text and do not restate the question. " +
            "If the question cannot be answered without information that is not present, say " +
            "plainly what is missing instead of guessing. Do not claim certainty you do not have."

    companion object {
        private const val MAX_CONTEXT_CHARS = 800
        private val executor = Executors.newSingleThreadExecutor()
    }
}
