package com.screenlens.v2.translate

import org.junit.Assert.assertEquals
import org.junit.Test

class IncrementalJsonArrayParserTest {

    @Test
    fun emitsEachElementAsSoonAsItClosesAcrossArbitraryChunks() {
        val got = mutableListOf<Pair<Int, String>>()
        val parser = IncrementalJsonArrayParser { idx, value -> got.add(idx to value) }

        parser.feed("```json\n[\"你")
        assertEquals(0, got.size)
        parser.feed("好\", \"设置")
        assertEquals(listOf(0 to "你好"), got)
        parser.feed("\", \"Line\\n\\\"2\\\"\\u0021\"]```")
        assertEquals(
            listOf(
                0 to "你好",
                1 to "设置",
                2 to "Line\n\"2\"!",
            ),
            got,
        )
    }
}
