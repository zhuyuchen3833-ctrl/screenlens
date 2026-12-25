package com.screenlens.v2.translate

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL

data class OnlineConfig(
    val baseUrl: String,
    val apiKey: String,
    val model: String,
    val timeoutMs: Int = 30_000,
    val maxTokens: Int = 4096,
) {
    val isComplete: Boolean get() = baseUrl.isNotBlank() && apiKey.isNotBlank() && model.isNotBlank()
    val endpoint: String
        get() {
            val t = baseUrl.trim().trimEnd('/')
            return if (t.endsWith("/chat/completions")) t else "$t/chat/completions"
        }
}

class OpenAiChatClient {
    fun stream(
        config: OnlineConfig,
        systemPrompt: String,
        userText: String,
        onDelta: ((String) -> Unit)? = null,
        isCancelled: (() -> Boolean)? = null,
    ): Pair<String, Long> {
        val started = System.currentTimeMillis()
        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", systemPrompt))
            .put(JSONObject().put("role", "user").put("content", userText))
        val payload = JSONObject()
            .put("model", config.model)
            .put("stream", true)
            .put("temperature", 0.0)
            .put("max_tokens", config.maxTokens)
            .put("messages", messages)
            .toString()

        val conn = (URL(config.endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 12_000
            readTimeout = config.timeoutMs
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Authorization", "Bearer ${config.apiKey}")
            setRequestProperty("Accept", "text/event-stream")
        }
        try {
            conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                val err = runCatching { conn.errorStream?.bufferedReader()?.use { it.readText() } }
                    .getOrNull().orEmpty().take(200)
                throw IllegalStateException("HTTP $code $err")
            }
            val sb = StringBuilder()
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                while (true) {
                    if (isCancelled?.invoke() == true) break
                    val line = reader.readLine() ?: break
                    if (!line.startsWith("data:")) continue
                    val part = line.substring(5).trim()
                    if (part == "[DONE]") break
                    val delta = runCatching {
                        JSONObject(part)
                            .optJSONArray("choices")
                            ?.optJSONObject(0)
                            ?.optJSONObject("delta")
                            ?.optString("content")
                            .orEmpty()
                    }.getOrDefault("")
                    if (delta.isNotEmpty()) {
                        sb.append(delta)
                        onDelta?.invoke(delta)
                    }
                }
            }
            val text = sb.toString().trim()
            if (text.isEmpty() && isCancelled?.invoke() != true) throw IllegalStateException("空响应")
            return text to (System.currentTimeMillis() - started)
        } catch (_: SocketTimeoutException) {
            throw IllegalStateException("在线接口超时")
        } finally {
            runCatching { conn.disconnect() }
        }
    }
}
