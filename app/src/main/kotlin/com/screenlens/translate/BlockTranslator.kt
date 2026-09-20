package com.screenlens.translate

import org.json.JSONArray
import java.util.concurrent.Executors

sealed interface BlockTranslationOutcome {
    data class Success(
        val translations: List<String>,
        val engineLabel: String,
        val latencyMs: Long,
    ) : BlockTranslationOutcome

    data class Failure(
        val reason: TranslationFailure,
        val message: String,
    ) : BlockTranslationOutcome
}

/**
 * Translates a screen's text **block by block**, keeping the correspondence between each input block
 * and its translation.
 *
 * The whole-screen translator cannot support in-place rendering: it returns one blob of text with no
 * way to know which sentence belongs in which box. Doing one request per block would be correct but
 * would multiply the user's token spend by the number of blocks.
 *
 * So the blocks are numbered, sent together in a single request, and the model is asked for a JSON
 * array of the same length. If the model ignores the format, the reply is split on line breaks as a
 * fallback - but a length mismatch is reported as a failure, because pairing a translation with the
 * wrong box is worse than drawing nothing at all.
 */
class BlockTranslator(
    private val configProvider: () -> OnlineConfig,
    private val client: OpenAiChatClient = OpenAiChatClient(),
) {

    fun translateBlocks(
        blocks: List<String>,
        sourceLanguage: String,
        targetLanguage: String,
        callback: (BlockTranslationOutcome) -> Unit,
    ) {
        val config = configProvider()
        if (!config.isComplete) {
            callback(
                BlockTranslationOutcome.Failure(
                    TranslationFailure.UNAVAILABLE,
                    "The online engine needs a base URL, an API key and a model name.",
                ),
            )
            return
        }
        val usable = blocks.map { it.trim() }.filter { it.isNotEmpty() }
        if (usable.isEmpty()) {
            callback(BlockTranslationOutcome.Success(emptyList(), config.model, 0L))
            return
        }

        // A whole screen is many blocks, and the reply is a JSON array of them, so the 256-token
        // budget that suits a single-string translation is far too small here. Exceeding it made the
        // server close the stream mid-reply, which surfaced as a network error rather than as
        // truncation - a misleading failure for a limit that is ours to set.
        val blockConfig = config.copy(maxTokens = BLOCK_MAX_TOKENS)

        executor.execute {
            // The outcome is computed first and delivered afterwards on purpose. When the callback was
            // invoked from inside the try, an exception thrown by the *caller's* handler - rendering
            // the overlay, for instance - was caught here and reported as a network failure, sending
            // the reader after the endpoint instead of after the real bug.
            val outcome: BlockTranslationOutcome = try {
                val numbered = usable.mapIndexed { index, text ->
                    (index + 1).toString() + ". " + text.replace("\n", " ")
                }.joinToString("\n")

                val chat = client.stream(
                    config = blockConfig,
                    systemPrompt = systemPrompt(sourceLanguage, targetLanguage, usable.size),
                    userText = numbered,
                )
                val translations = parse(chat.text, usable.size)
                if (translations == null) {
                    BlockTranslationOutcome.Failure(
                        TranslationFailure.ENGINE_ERROR,
                        "The endpoint returned " + describeShape(chat.text).toString() +
                            " for " + usable.size.toString() +
                            " blocks, so translations cannot be matched to their boxes. RAW: " +
                            chat.text.replace("\n", " \\n ").take(260),
                    )
                } else {
                    BlockTranslationOutcome.Success(translations, config.model, chat.latencyMs)
                }
            } catch (t: ChatFailure) {
                BlockTranslationOutcome.Failure(t.reason, t.message ?: "Request failed.")
            } catch (t: Throwable) {
                BlockTranslationOutcome.Failure(
                    TranslationFailure.NETWORK,
                    "Request failed: " + (t.message ?: t.toString()),
                )
            }
            callback(outcome)
        }
    }

    private fun systemPrompt(sourceLanguage: String, targetLanguage: String, expected: Int): String =
        "You translate text captured from a phone screen. The user sends numbered lines. " +
            (if (sourceLanguage == "auto") {
                "Detect each line's language, then translate it into "
            } else {
                "The lines are in " + sourceLanguage + ". Translate each line into "
            }) + targetLanguage + ". " +
            "Reply with ONLY a JSON array of " + expected.toString() +
            " strings: element 1 is the translation of line 1, and so on. " +
            "Keep the same order and the same number of elements. " +
            "If a line is already in " + targetLanguage + ", copy it through unchanged. " +
            "No notes, no explanations, no markdown fences."

    /** Accepts a bare JSON array, a fenced one, or plain lines. Returns null on a length mismatch. */
    private fun parse(reply: String, expected: Int): List<String>? {
        val trimmed = reply.trim()

        val jsonStart = trimmed.indexOf('[')
        val jsonEnd = trimmed.lastIndexOf(']')
        if (jsonStart >= 0 && jsonEnd > jsonStart) {
            val parsed = runCatching {
                val array = JSONArray(trimmed.substring(jsonStart, jsonEnd + 1))
                // The model reliably echoes the numbering back inside each element ("1. ..."), so
                // every element is un-numbered here. Without this every patch would read "1. ...".
                (0 until array.length()).map { stripNumbering(array.optString(it)).trim() }
            }.getOrNull()
            if (parsed != null && parsed.size == expected) return parsed
        }

        // Fallback for replies that are JSON-shaped but not valid JSON, or that are a numbered list
        // of quoted strings. Bracket-only and fence lines are structural noise, not translations.
        val lines = trimmed.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .filter { it != "[" && it != "]" && !it.startsWith("```") }
            .map { stripNumbering(it) }
            .map { it.trimEnd(',').trim() }
            .map { it.removeSurrounding("\"") }
            .filter { it.isNotEmpty() }
        return if (lines.size == expected) lines else null
    }

    private fun stripNumbering(line: String): String {
        val match = Regex("^\\d+[.)]\\s*").find(line)
        return if (match != null) line.substring(match.value.length).trim() else line
    }

    /**
     * Describes the reply's shape for the failure message.
     *
     * Counting non-empty lines was the wrong metric and produced a useless "1 lines for 24 blocks"
     * when the model answered with a single-line JSON array. What matters is how many elements the
     * array holds, and how many lines there are if it is not an array.
     */
    private fun describeShape(reply: String): String {
        val trimmed = reply.trim()
        val start = trimmed.indexOf('[')
        val end = trimmed.lastIndexOf(']')
        if (start >= 0 && end > start) {
            val size = runCatching { JSONArray(trimmed.substring(start, end + 1)).length() }
                .getOrDefault(-1)
            if (size >= 0) return "a JSON array of " + size.toString() + " elements"
        }
        return trimmed.lines().count { it.trim().isNotEmpty() }.toString() + " lines"
    }

    companion object {
        /** Enough for a full screen of blocks; see the note where it is applied. */
        private const val BLOCK_MAX_TOKENS = 4096

        private val executor = Executors.newSingleThreadExecutor()
    }
}
