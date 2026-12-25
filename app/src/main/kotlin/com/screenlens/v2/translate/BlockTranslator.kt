package com.screenlens.v2.translate

import org.json.JSONArray

class BlockTranslator(private val client: OpenAiChatClient = OpenAiChatClient()) {

    fun translateSync(
        config: OnlineConfig,
        blocks: List<String>,
        sourceLanguage: String,
        targetLanguage: String,
        onElement: ((index: Int, translated: String) -> Unit)? = null,
        isCancelled: (() -> Boolean)? = null,
    ): Pair<List<String>, Long> {
        val usableIndices = ArrayList<Int>(blocks.size)
        val usable = ArrayList<String>(blocks.size)
        blocks.forEachIndexed { idx, raw ->
            val t = raw.trim()
            if (t.isNotEmpty()) {
                usableIndices.add(idx)
                usable.add(t)
            }
        }
        if (usable.isEmpty()) return List(blocks.size) { "" } to 0L

        val numbered = usable.mapIndexed { i, text ->
            "${i + 1}. ${text.replace("\n", " ")}"
        }.joinToString("\n")
        val directionClause = if (sourceLanguage == "auto") {
            "into $targetLanguage (auto-detect source language)"
        } else {
            "from $sourceLanguage into $targetLanguage"
        }
        val prompt = "Translate each numbered line $directionClause. " +
            "Reply ONLY with a JSON array of ${usable.size} strings in the exact same order. " +
            "No notes, no markdown fences."

        val emittedCount = intArrayOf(0)
        val parser = if (onElement != null) {
            IncrementalJsonArrayParser { elemIdx, value ->
                if (elemIdx in usableIndices.indices) {
                    val cleaned = stripEchoedNumbering(value.trim(), elemIdx + 1, usable[elemIdx])
                    if (cleaned.isNotEmpty()) {
                        emittedCount[0]++
                        onElement(usableIndices[elemIdx], cleaned)
                    }
                }
            }
        } else {
            null
        }

        val (reply, latencyMs) = client.stream(
            config = config,
            systemPrompt = prompt,
            userText = numbered,
            onDelta = parser?.let { p -> { chunk: String -> p.feed(chunk) } },
            isCancelled = isCancelled,
        )
        if (isCancelled?.invoke() == true) return List(blocks.size) { "" } to latencyMs

        val parsed = parse(reply, usable.size, usable)
            ?: throw IllegalStateException("返回数组数量与文本块数量不匹配")

        val aligned = MutableList(blocks.size) { "" }
        usableIndices.forEachIndexed { pos, originalIdx -> aligned[originalIdx] = parsed[pos] }
        return aligned to latencyMs
    }

    internal fun parse(reply: String, expected: Int, originals: List<String>? = null): List<String>? {
        val trimmed = reply.trim()
        val s = trimmed.indexOf('[')
        val e = trimmed.lastIndexOf(']')
        if (s >= 0 && e > s) {
            val arr = runCatching {
                val json = JSONArray(trimmed.substring(s, e + 1))
                (0 until json.length()).map { idx ->
                    stripEchoedNumbering(json.optString(idx).trim(), idx + 1, originals?.getOrNull(idx))
                }
            }.getOrNull()
            if (arr != null && arr.size == expected) return arr
        }
        val lines = trimmed.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && it != "[" && it != "]" && !it.startsWith("```") }
            .map { it.trimEnd(',').trim().removeSurrounding("\"") }
            .filter { it.isNotEmpty() }
            .mapIndexed { idx, line ->
                stripEchoedNumbering(line, idx + 1, originals?.getOrNull(idx))
            }
        return if (lines.size == expected) lines else null
    }

    private fun stripEchoedNumbering(line: String, expectedNum: Int, original: String?): String {
        val match = NUMBERING.find(line) ?: return line
        if (match.groupValues[1].toIntOrNull() != expectedNum) return line
        if (original != null) {
            val origMatch = NUMBERING.find(original.trimStart())
            if (origMatch != null && origMatch.groupValues[1].toIntOrNull() == expectedNum) {
                return line
            }
        }
        return line.substring(match.value.length).trim()
    }

    companion object {
        private val NUMBERING = Regex("^(\\d+)[.)]\\s*")
    }
}
