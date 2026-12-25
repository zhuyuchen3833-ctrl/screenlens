package com.screenlens.v2.translate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BlockTranslatorTest {
    private val bt = BlockTranslator()

    @Test
    fun stripsEchoedNumberingButKeepsOriginalNumbers() {
        val reply = """["1. 隐私政策", "2. 设置"]"""
        val out = bt.parse(reply, 2, listOf("1. Privacy Policy", "Settings"))
        assertEquals(listOf("1. 隐私政策", "设置"), out)
    }

    @Test
    fun rejectsMismatchedCount() {
        assertNull(bt.parse("""["only one"]""", 2))
    }
}
