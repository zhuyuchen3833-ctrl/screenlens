package com.screenlens.v2.translate

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class UnigramTokenizerTest {
    private fun tokenizer(): UnigramTokenizer {
        val m = UnigramTokenizer.METASPACE
        val pieces = listOf("<unk>", "</s>", m + "hello", m, "h", "e", "l", "o", m + "world")
        val scores = floatArrayOf(-100f, 0f, -1.0f, -5.0f, -6.0f, -6.0f, -6.0f, -6.0f, -1.1f)
        val types = IntArray(pieces.size) { SentencePieceModel.TYPE_NORMAL }
        return UnigramTokenizer(SentencePieceModel(pieces, scores, types))
    }

    @Test
    fun encodesPiecesWithEosAndDecodesCleanly() {
        val tok = tokenizer()
        val pieces = tok.encodePieces("hello world")
        assertArrayEquals(arrayOf("\u2581hello", "\u2581world", "</s>"), pieces)
        assertEquals("hello world", tok.decodePieces(pieces))
    }

    @Test
    fun treatsEmojiSurrogatePairAsSingleUnk() {
        val tok = tokenizer()
        val pieces = tok.encodePieces("\uD83D\uDE00")
        assertArrayEquals(arrayOf("\u2581", "<unk>", "</s>"), pieces)
    }
}
