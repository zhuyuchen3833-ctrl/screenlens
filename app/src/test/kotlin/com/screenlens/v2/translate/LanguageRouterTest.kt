package com.screenlens.v2.translate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LanguageRouterTest {
    @Test
    fun normalizesAliasesAndLocales() {
        assertEquals("ja", LanguageRouter.normalize("jp"))
        assertEquals("zh", LanguageRouter.normalize("zh-CN"))
        assertEquals("en", LanguageRouter.normalize("English"))
        assertEquals("fr", LanguageRouter.normalize("法语"))
    }

    @Test
    fun detectsScriptsAccurately() {
        assertTrue(LanguageRouter.looksLike("打开设置", "zh"))
        assertTrue(LanguageRouter.looksLike("これは設定です", "ja"))
        assertTrue(LanguageRouter.looksLike("Hello world", "en"))
        assertTrue(LanguageRouter.looksLike("Привет мир", "ru"))
        assertFalse(LanguageRouter.looksLike("これは設定です", "zh"))
    }

    @Test
    fun needsTranslationSelectsOnlyForeignBlocks() {
        // English -> Chinese: skip Chinese, mixed-Chinese, numbers, single letters
        assertTrue(LanguageRouter.needsTranslation("Open Settings", "en", "zh"))
        assertTrue(LanguageRouter.needsTranslation("Privacy Policy", "en", "zh"))
        assertFalse(LanguageRouter.needsTranslation("打开设置", "en", "zh"))
        assertFalse(LanguageRouter.needsTranslation("已连接 Wi-Fi", "en", "zh"))
        assertFalse(LanguageRouter.needsTranslation("12:30", "en", "zh"))
        assertFalse(LanguageRouter.needsTranslation("A", "en", "zh"))

        // Japanese -> Chinese: translate Japanese kana, skip Simplified Chinese
        assertTrue(LanguageRouter.needsTranslation("次へ", "ja", "zh"))
        assertTrue(LanguageRouter.needsTranslation("設定を開く", "ja", "zh"))
        assertFalse(LanguageRouter.needsTranslation("打开设置", "ja", "zh"))
        assertFalse(LanguageRouter.needsTranslation("12:30", "ja", "zh"))

        // Auto -> Chinese: translate English, Japanese, Korean, Russian; skip Chinese
        assertTrue(LanguageRouter.needsTranslation("Hello world", "auto", "zh"))
        assertTrue(LanguageRouter.needsTranslation("おはようございます", "auto", "zh"))
        assertTrue(LanguageRouter.needsTranslation("안녕하세요", "auto", "zh"))
        assertTrue(LanguageRouter.needsTranslation("Привет", "auto", "zh"))
        assertFalse(LanguageRouter.needsTranslation("系统设置", "auto", "zh"))

        // Explicit online pairs
        assertTrue(LanguageRouter.needsTranslation("打开设置", "zh", "en"))
        assertFalse(LanguageRouter.needsTranslation("Google", "zh", "en"))
        assertTrue(LanguageRouter.needsTranslation("Open Settings", "en", "fr"))
        assertFalse(LanguageRouter.needsTranslation("100%", "en", "fr"))
    }
}
