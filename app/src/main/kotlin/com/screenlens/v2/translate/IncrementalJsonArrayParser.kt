package com.screenlens.v2.translate

/**
 * Incrementally extracts completed string elements from a streaming JSON array (`["a", "b", ...]`)
 * so each translated block can render on screen the moment it arrives instead of waiting for [DONE].
 */
internal class IncrementalJsonArrayParser(
    private val onElement: (index: Int, value: String) -> Unit,
) {
    private var started = false
    private var finished = false
    private var inString = false
    private var escaping = false
    private var unicodeRemaining = 0
    private val unicodeBuf = StringBuilder(4)
    private val current = StringBuilder()
    private var index = 0

    fun feed(chunk: String) {
        for (ch in chunk) {
            if (finished) return
            if (!started) {
                if (ch == '[') started = true
                continue
            }
            if (!inString) {
                when (ch) {
                    '"' -> {
                        inString = true
                        current.setLength(0)
                    }
                    ']' -> finished = true
                }
                continue
            }
            if (unicodeRemaining > 0) {
                unicodeBuf.append(ch)
                unicodeRemaining--
                if (unicodeRemaining == 0) {
                    val code = unicodeBuf.toString().toIntOrNull(16)
                    if (code != null) current.append(code.toChar())
                    unicodeBuf.setLength(0)
                }
                continue
            }
            if (escaping) {
                escaping = false
                when (ch) {
                    '"', '\\', '/' -> current.append(ch)
                    'n' -> current.append('\n')
                    'r' -> current.append('\r')
                    't' -> current.append('\t')
                    'b' -> current.append('\b')
                    'f' -> current.append('\u000C')
                    'u' -> {
                        unicodeRemaining = 4
                        unicodeBuf.setLength(0)
                    }
                    else -> current.append(ch)
                }
                continue
            }
            when (ch) {
                '\\' -> escaping = true
                '"' -> {
                    inString = false
                    onElement(index++, current.toString())
                }
                else -> current.append(ch)
            }
        }
    }
}
