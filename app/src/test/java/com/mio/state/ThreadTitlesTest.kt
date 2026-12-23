package com.mio.state

import com.mio.core.model.*
import org.junit.Assert.*
import org.junit.Test

class ThreadTitlesTest {
    private fun thread(title: String = "新对话", prompt: String = "帮我看看登录后为什么还提示需要凭据，日志在 docs 目录", kind: TitleKind? = null) = ChatThread(
        id = "t", projectId = "p", title = title, titleKind = kind, backend = AgentBackend.CODEX,
        messages = listOf(ChatMessage("u", MessageRole.USER, prompt), ChatMessage("a", MessageRole.ASSISTANT, "提示没有撤销")))

    @Test fun 占位先显示原文预览再被模型标题替换() {
        val preview = thread().withPreviewTitle()
        assertEquals(TitleKind.PREVIEW, preview.titleState)
        assertTrue(preview.titlePending)
        val titled = preview.withHostTitle("修复 Codex 登录误报")
        assertEquals("修复 Codex 登录误报", titled.title)
        assertFalse(titled.titlePending)
    }

    @Test fun 后端回传的原文不算模型标题() {
        val source = thread()
        val prompt = source.messages.first().content
        assertTrue(source.withHostTitle(prompt).titlePending)
        assertTrue(source.withHostTitle(prompt.take(24) + "…").titlePending)
        assertEquals("已有标题", thread("已有标题", kind = TitleKind.MODEL).withHostTitle(prompt).title)
    }

    @Test fun 手改与分支名不被晚到的标题覆盖() {
        assertEquals("我的标题", thread("我的标题", kind = TitleKind.MANUAL).withHostTitle("模型标题").title)
        assertEquals("修复(1)", thread("修复(1)").withHostTitle("模型标题").title)
        assertEquals("上下文", thread("上下文", kind = TitleKind.BRANCH).withHostTitle("模型标题").title)
    }

    @Test fun 旧记录按内容推断来源() {
        val prompt = thread().messages.first().content
        assertEquals(TitleKind.PLACEHOLDER, thread().titleState)
        assertEquals(TitleKind.PREVIEW, thread(prompt.take(48)).titleState)
        assertEquals(TitleKind.MODEL, thread("登录排查").titleState)
    }

    @Test fun 摘要只含首轮可见内容并去掉凭据() {
        val text = thread(prompt = "用 sk-abcdefghijklmnopqrstuvwxyz123456 登录").titleExcerpt()!!
        assertFalse(text, text.contains("abcdefghijklmnopqrstuvwxyz"))
        assertTrue(text.contains("提示没有撤销"))
        assertNull(thread().copy(messages = thread().messages.take(1)).titleExcerpt())
    }

    @Test fun 缺少凭据的旧提示可识别且不误伤引用() {
        val text = "Codex 需要凭据：用 /login 登录"
        assertTrue(isAuthNotice(ChatMessage("n12", MessageRole.ASSISTANT, text)))
        assertFalse(isAuthNotice(ChatMessage("m1", MessageRole.ASSISTANT, text)))
        assertFalse(isAuthNotice(ChatMessage("n12", MessageRole.USER, text)))
    }
}
