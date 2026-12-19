package com.deskone.ui.chat

import com.deskone.core.model.ChatMessage
import com.deskone.core.model.MessageRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 对话目录纯逻辑测试：仅收录用户提问并按顺序编号、摘要折叠空白与截断、纯图片与空白消息处理，
 * 以及长对话入口门槛和弹层在手机 / 平板 / 界面缩放下的尺寸约束。
 */
class ChatOutlineTest {

    private fun user(id: String, content: String = "", images: List<String> = emptyList()) =
        ChatMessage(id = id, role = MessageRole.USER, content = content, imageIds = images)

    private fun assistant(id: String, content: String = "回答") =
        ChatMessage(id = id, role = MessageRole.ASSISTANT, content = content)

    @Test fun outlineContainsOnlyUserQuestionsInOrderWithSequentialNumbers() {
        val messages = listOf(
            assistant("a0", "欢迎"),
            user("u1", "第一个问题"),
            assistant("a1", "回答一"),
            user("u2", "第二个问题"),
            user("u3", "   "),
            user("u4", images = listOf("img-1")),
            assistant("a2", "回答二"),
        )
        val outline = buildChatOutline(messages)
        assertEquals(listOf("u1", "u2", "u4"), outline.map { it.messageId })
        assertEquals(listOf(1, 2, 3), outline.map { it.number })
        assertEquals(listOf("第一个问题", "第二个问题", "图片消息"), outline.map { it.label })
        assertTrue(chatOutlineAvailable(outline))
    }

    @Test fun labelNormalizesWhitespaceAndTruncatesLongQuestion() {
        val multiline = user("u1", "  第一行  \n\n  第二行\t内容  ")
        assertEquals("第一行 第二行 内容", chatOutlineLabel(multiline))
        // 刚好等于上限不截断
        assertEquals("abcdef", chatOutlineLabel(user("u2", "abcdef"), maxChars = 6))
        // 超出上限截断并补省略号，截断处尾部空白去掉
        assertEquals("abcde…", chatOutlineLabel(user("u3", "abcdefg"), maxChars = 5))
        assertEquals("abc…", chatOutlineLabel(user("u4", "abc   def"), maxChars = 4))
        // 空白且无图的消息不生成条目；只有一轮问答时目录入口不显示
        assertEquals("", chatOutlineLabel(user("u5", " \n ")))
        assertFalse(chatOutlineAvailable(buildChatOutline(listOf(user("u1", "只有一个提问"), assistant("a1")))))
    }

    @Test fun popupSizeAdaptsToPhoneTabletAndUiScale() {
        // 平板宽屏封顶 360dp；手机按屏幕宽度留出两侧边距
        assertEquals(360, chatOutlinePopupWidthDp(screenWidthDp = 1280, uiScalePercent = 100))
        assertEquals(336, chatOutlinePopupWidthDp(screenWidthDp = 360, uiScalePercent = 100))
        // 界面放大后按缩放后的可用宽度收窄，不超出屏幕
        assertTrue(chatOutlinePopupWidthDp(360, 130) <= 253)
        assertTrue(chatOutlinePopupWidthDp(360, 130) < chatOutlinePopupWidthDp(360, 100))
        // 列表最大高度受屏幕与缩放约束，横竖屏都保留上下空间
        assertTrue(chatOutlineListHeightDp(360, 100) >= 150)
        assertTrue(chatOutlineListHeightDp(800, 100) <= 360)
        assertTrue(chatOutlineListHeightDp(640, 130) < chatOutlineListHeightDp(640, 100))
    }
}