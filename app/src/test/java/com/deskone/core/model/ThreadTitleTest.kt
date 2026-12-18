package com.deskone.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThreadTitleTest {
    @Test fun usesFirstValidUserLineAsConciseTitle() {
        assertEquals("请帮我制作一份关于高效沟通的 PPT", ThreadTitle.fromUserMessage("\n  \n  请帮我制作一份关于高效沟通的 PPT\n第二行"))
        assertEquals("标题", ThreadTitle.fromUserMessage("# 标题\n正文"))
        assertNull(ThreadTitle.fromUserMessage("   \n "))
    }

    @Test fun longInputIsTruncatedByCodePointsAndKeepsEmojiIntact() {
        val title = ThreadTitle.fromUserMessage("😀".repeat(30), maxCodePoints = 10).orEmpty()
        assertTrue(title.endsWith("…"))
        assertEquals(11, title.codePointCount(0, title.length))
        assertFalse(Character.isHighSurrogate(title.dropLast(1).last()))
    }

    @Test fun onlyDefaultTitlesCanBeReplacedByDerivedSummary() {
        assertTrue(ThreadTitle.isDefault("新对话"))
        assertTrue(ThreadTitle.isDefault(""))
        assertFalse(ThreadTitle.isDefault("用户自定义标题"))
        assertFalse(ThreadTitle.isDefault("你能做什么？"))
    }
}
