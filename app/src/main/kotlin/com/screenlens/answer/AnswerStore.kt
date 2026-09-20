package com.screenlens.answer

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Observable state for the auto-answer feature.
 *
 * Two properties of the brief are enforced here rather than in the UI, so they cannot be bypassed by
 * a future screen:
 *  - the feature is **off unless the user turned it on**, and
 *  - it cannot be turned on until the privacy notice has been explicitly acknowledged.
 * Both are persisted, and both default to off/absent for a fresh install.
 */
object AnswerStore {

    var enabled: Boolean by mutableStateOf(false)
        private set

    var privacyAcknowledged: Boolean by mutableStateOf(false)
        private set

    var status: String by mutableStateOf("Off. Screen text is not sent anywhere for answering.")
        private set

    var busy: Boolean by mutableStateOf(false)
        private set

    var streaming: String by mutableStateOf("")
        private set

    var lastQuestion: String? by mutableStateOf(null)
        private set

    var lastAnswer: String? by mutableStateOf(null)
        private set

    var lastSignal: QuestionSignal? by mutableStateOf(null)
        private set

    var lastFailure: String? by mutableStateOf(null)
        private set

    var lastModel: String? by mutableStateOf(null)
        private set

    var lastLatencyMs: Long by mutableStateOf(0L)
        private set

    /** Counts requests actually sent, which is what makes the rate gate verifiable rather than claimed. */
    var requestCount: Int by mutableStateOf(0)
        private set

    fun load(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        privacyAcknowledged = prefs.getBoolean(KEY_ACK, false)
        enabled = prefs.getBoolean(KEY_ENABLED, false) && privacyAcknowledged
        status = when {
            !privacyAcknowledged -> "Off. The privacy notice has not been accepted yet."
            enabled -> "On. Questions found on screen can be sent to the configured endpoint."
            else -> "Off. Screen text is not sent anywhere for answering."
        }
    }

    fun acknowledgePrivacy(context: Context) {
        privacyAcknowledged = true
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_ACK, true)
            .apply()
    }

    fun setEnabled(context: Context, value: Boolean) {
        // Guard rather than trust the caller: enabling without acknowledgement would be exactly the
        // silent enable the brief forbids.
        if (value && !privacyAcknowledged) {
            status = "Accept the privacy notice before turning this on."
            return
        }
        enabled = value
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_ENABLED, value)
            .apply()
        status = if (value) {
            "On. Questions found on screen can be sent to the configured endpoint."
        } else {
            "Off. Screen text is not sent anywhere for answering."
        }
    }

    fun markBusy(value: Boolean) {
        busy = value
        if (value) {
            streaming = ""
            lastFailure = null
        }
    }

    fun appendDelta(delta: String) {
        streaming = streaming + delta
    }

    fun recordSignal(signal: QuestionSignal) {
        lastSignal = signal
    }

    fun publishAnswer(question: String, outcome: AnswerOutcome) {
        busy = false
        when (outcome) {
            is AnswerOutcome.Success -> {
                requestCount++
                lastQuestion = question
                lastAnswer = outcome.answer
                lastModel = outcome.modelLabel
                lastLatencyMs = outcome.latencyMs
                lastFailure = null
                status = "Answered by " + outcome.modelLabel + " in " +
                    outcome.latencyMs.toString() + " ms. AI-generated - verify before relying on it."
            }
            is AnswerOutcome.Failure -> {
                lastFailure = outcome.message
                status = outcome.message
            }
        }
    }

    fun reportError(message: String) {
        status = message
        busy = false
    }

    private const val PREFS = "screenlens_answer"
    private const val KEY_ACK = "privacy_acknowledged"
    private const val KEY_ENABLED = "enabled"
}
