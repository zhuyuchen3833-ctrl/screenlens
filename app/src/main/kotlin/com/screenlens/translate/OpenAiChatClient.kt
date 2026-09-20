package com.screenlens.translate

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL

data class ChatResult(val text: String, val latencyMs: Long)

/** Carries a mapped failure reason out of a chat request. */
class ChatFailure(
    val reason: TranslationFailure,
    message: String,
) : Exception(message)

/**
 * One OpenAI-compatible chat completions call, streamed over SSE.
 *
 * Extracted from the translation engine when M7 needed the same wire behaviour for a second prompt.
 * Keeping a single copy matters because the interesting parts here are the ones that are easy to get
 * subtly wrong twice: the `data:` framing, the `[DONE]` sentinel, mapping HTTP status to a reason
 * the user can act on, and never trusting the response body before the status code is checked.
 *
 * Blocking and synchronous by design; callers run it on a worker thread.
 */
class OpenAiChatClient {

    fun stream(
        config: OnlineConfig,
        systemPrompt: String,
        userText: String,
        onDelta: (String) -> Unit = {},
    ): ChatResult {
        val startedAt = System.currentTimeMillis()

        // Built with the plain Android org.json API: it has no putJSONArray helper.
        val messages = JSONArray()
        messages.put(JSONObject().put("role", "system").put("content", systemPrompt))
        messages.put(JSONObject().put("role", "user").put("content", userText))

        val payload = JSONObject().apply {
            put("model", config.model)
            put("stream", true)
            put("temperature", config.temperature)
            put("max_tokens", config.maxTokens)
            put("messages", messages)
        }.toString()

        val connection = (URL(config.endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 15_000
            readTimeout = config.timeoutMs
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Authorization", "Bearer " + config.apiKey)
            setRequestProperty("Accept", "text/event-stream")
        }

        try {
            connection.outputStream.use { out -> out.write(payload.toByteArray(Charsets.UTF_8)) }

            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                val body = runCatching {
                    connection.errorStream?.bufferedReader()?.use { it.readText() }
                }.getOrNull().orEmpty()
                throw ChatFailure(mapHttp(code), describeHttp(code, body))
            }

            val builder = StringBuilder()
            connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    if (!line.startsWith(DATA_PREFIX)) continue
                    val part = line.substring(DATA_PREFIX.length).trim()
                    if (part == DONE) break
                    val delta = runCatching {
                        JSONObject(part)
                            .optJSONArray("choices")
                            ?.optJSONObject(0)
                            ?.optJSONObject("delta")
                            ?.optString("content")
                            .orEmpty()
                    }.getOrDefault("")
                    if (delta.isNotEmpty()) {
                        builder.append(delta)
                        onDelta(delta)
                    }
                }
            }

            val text = builder.toString().trim()
            if (text.isEmpty()) {
                throw ChatFailure(TranslationFailure.ENGINE_ERROR, "The endpoint returned an empty reply.")
            }
            return ChatResult(text, System.currentTimeMillis() - startedAt)
        } catch (t: SocketTimeoutException) {
            throw ChatFailure(TranslationFailure.TIMEOUT, "The endpoint did not respond in time.")
        } finally {
            runCatching { connection.disconnect() }
        }
    }

    private fun mapHttp(code: Int): TranslationFailure = when {
        code == 401 || code == 403 -> TranslationFailure.AUTH
        code == 429 -> TranslationFailure.RATE_LIMITED
        code >= 500 -> TranslationFailure.ENGINE_ERROR
        else -> TranslationFailure.ENGINE_ERROR
    }

    private fun describeHttp(code: Int, body: String): String {
        val hint = when (code) {
            401 -> "The API key was rejected. Check the key, then save again."
            403 -> "The endpoint refused the request (403)."
            404 -> "The endpoint path was not found. The base URL usually needs to end at /v1."
            429 -> "The endpoint is rate limiting. Wait and try again."
            else -> "The endpoint returned HTTP " + code.toString() + "."
        }
        val detail = body.trim().let { if (it.length > 200) it.substring(0, 200) else it }
        return if (detail.isEmpty()) hint else hint + " " + detail
    }

    companion object {
        private const val DATA_PREFIX = "data:"
        private const val DONE = "[DONE]"
    }
}
