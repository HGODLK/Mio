package com.deskone.state

import com.deskone.core.model.ChatMessage
import com.deskone.core.model.MessageRole
import com.deskone.core.model.SendState
import com.deskone.core.model.TextBlock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** 主机已加载窗口的 id 收集与 UI 可见消息筛选（窗口 ∪ 本地乐观/错误条；无窗口状态回退本地全量）。 */
class ChatWindowStateTest {
    private fun user(id: String, text: String, state: SendState = SendState.SENT, clientId: String? = null) =
        ChatMessage(id, MessageRole.USER, text, sendState = state, clientMessageId = clientId)

    private fun assistant(id: String, content: String, createdAt: Long = 1L, error: String? = null) =
        ChatMessage(id, MessageRole.ASSISTANT, content = content, createdAt = createdAt, error = error)

    @Test fun 无窗口状态时原样返回本地全量() {
        val local = listOf(user("u:c1", "问"), assistant("turn-1", "答"), user("u:c2", "问2"), assistant("turn-2", "答2"))
        assertSame(local, visibleMessagesForWindow(local, null))
        assertEquals(4, visibleMessagesForWindow(local, null).size)
    }

    @Test fun 按窗口只渲染窗口内消息并保留本地乐观用户与agent_error错误条() {
        val local = listOf(
            user("u:old", "本地更早的旧问题"),
            assistant("turn-9", "本地更早的旧回答"),
            user("u:c1", "窗口内问题"),
            assistant("turn-1", "窗口内回答"),
            user("u:client-2", "正在提交", SendState.SENDING, "client-2"),
            user("u:client-3", "已受理", SendState.ACCEPTED, "client-3"),
            user("u:client-4", "失败待重试", SendState.FAILED, "client-4"),
            user("u:client-5", "结果未知", SendState.UNKNOWN, "client-5"),
            assistant("agent-error-123", "", error = "打开 Agent 会话失败：超时"),
            user("u:client-6", "已确认发送", SendState.SENT, "client-6"),
            assistant("turn-2", "窗口外新回答"),
        )
        val window = linkedSetOf("u:c1", "turn-1", "u:client-2", "turn-1:extra")
        val visible = visibleMessagesForWindow(local, window)
        assertEquals(
            listOf("u:c1", "turn-1", "u:client-2", "u:client-3", "u:client-4", "u:client-5", "agent-error-123"),
            visible.map { it.id },
        )
        assertEquals(0, visible.count { it.id == "u:old" || it.id == "u:client-6" || it.id == "turn-2" })
    }

    @Test fun 合并后窗口id包含turn撞车后缀与主机回显的乐观消息id() {
        // 本地：旧问题 + 旧回答(turn-1:100)，新问题 + 新回答(turn-1, createdAt=200)，以及一条本地乐观消息。
        val existing = listOf(
            user("u:old", "旧问题"), assistant("turn-1:100", "旧回复", createdAt = 100L),
            user("u:new", "新问题"), assistant("turn-1", "新回复", createdAt = 200L),
            user("u:client-9", "刚发出", SendState.ACCEPTED, "client-9"),
        )
        // 主机窗口：回放更早的旧问题+旧回答，加上新问题与主机回显的“刚发出”（id 与本地乐观消息一致）。
        val incoming = listOf(
            user("u:old", "旧问题"), assistant("turn-1", "旧回复最终稿", createdAt = 100L),
            user("u:new", "新问题"), user("u:client-9", "刚发出", SendState.SENT, "client-9"),
        )
        val windowIds = LinkedHashSet<String>()
        val merged = mergeWindowedHistory(existing, incoming, windowIds)
        // 撞车的新回放使用稳定后缀 id；窗口 id 必须记录合并后的实际 id。
        assertEquals(setOf("u:old", "turn-1:100", "u:new", "u:client-9"), windowIds)
        assertEquals(listOf("u:old", "turn-1:100", "u:new", "turn-1", "u:client-9"), merged.map { it.id })
        assertEquals("旧回复最终稿", merged[1].content)

        val visible = visibleMessagesForWindow(merged, windowIds)
        // turn-1:100 在窗口中显示；本地那条 createdAt=200 的 turn-1（不在窗口）被窗口过滤隐藏。
        assertEquals(listOf("u:old", "turn-1:100", "u:new", "u:client-9"), visible.map { it.id })
        assertEquals("旧回复最终稿", visible[1].content)
    }

    @Test fun 普通追加与空基线时窗口id就是主机消息id() {
        val existing = listOf(user("u:1", "问"), assistant("turn-1", "答"))
        val incoming = listOf(user("u:1", "问"), assistant("turn-1", "答新"), user("u:2", "问2"), assistant("turn-2", "答2"))
        val ids = LinkedHashSet<String>()
        val merged = mergeWindowedHistory(existing, incoming, ids)
        assertEquals(listOf("u:1", "turn-1", "u:2", "turn-2"), ids.toList())
        assertEquals(merged.map { it.id }, visibleMessagesForWindow(merged, ids).map { it.id })

        // 本地为空（新设备/首次合并）：窗口 id 为 incoming 全部 id。
        val fresh = LinkedHashSet<String>()
        mergeWindowedHistory(emptyList(), incoming, fresh)
        assertEquals(incoming.map { it.id }, fresh.toList())

        // 空主机窗口：不产生任何 id（调用方据此移除窗口状态，回退本地全量）。
        val empty = LinkedHashSet<String>()
        mergeWindowedHistory(existing, emptyList(), empty)
        assertTrue(empty.isEmpty())
    }

    @Test fun 旧Claude过时提示从窗口与合并结果中剔除其它消息保留() {
        val legacyTextZh = "上次的「跳过权限」不会带到新会话，本会话照常审批；可用 /permission 重新开启"
        val legacyTextEn = "Bypass permissions from the last session is not carried into a new one; approvals are on. Turn it back on with /permission"
        val legacyZh = ChatMessage(id = "n1", role = MessageRole.ASSISTANT, content = legacyTextZh, createdAt = 0L)
        val legacyEn = ChatMessage(id = "n2", role = MessageRole.ASSISTANT, content = "  $legacyTextEn  ", createdAt = 0L)
        val normalNotice = ChatMessage(id = "n3", role = MessageRole.ASSISTANT, content = "已压缩上下文", createdAt = 0L)
        val textContains = ChatMessage(
            id = "turn-1", role = MessageRole.ASSISTANT, content = "助手正文里引用原句：$legacyTextZh",
            blocks = listOf(TextBlock("t:a:1", "助手正文里引用原句：$legacyTextZh")),
        )
        val incoming = listOf(user("u:c1", "问"), legacyZh, legacyEn, normalNotice, textContains)
        val cleaned = withoutLegacyClaudeNotices(incoming)
        // 只过滤旧提示纯文本消息：普通通知与含原句的助手正文保留。
        assertEquals(listOf("u:c1", "n3", "turn-1"), cleaned.map { it.id })
        assertEquals(listOf("u:c1", "n3", "turn-1"), visibleMessagesForWindow(cleaned, cleaned.map { it.id }.toSet()).map { it.id })

        // 本地旧记录里已落盘的旧提示在打开会话时同样被清掉；窗口 id 不包含它们，UI 不会显示。
        val existing = listOf(user("u:c1", "问"), legacyZh, legacyEn, normalNotice)
        val ids = LinkedHashSet<String>()
        val merged = withoutLegacyClaudeNotices(mergeWindowedHistory(existing, cleaned, ids))
        assertEquals(listOf("u:c1", "n3", "turn-1"), merged.map { it.id })
        assertTrue("n1" !in ids && "n2" !in ids)
        assertEquals(listOf("u:c1", "n3", "turn-1"), visibleMessagesForWindow(merged, ids).map { it.id })
    }
}
