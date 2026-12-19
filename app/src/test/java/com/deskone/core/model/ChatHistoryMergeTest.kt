package com.deskone.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatHistoryMergeTest {
    private fun user(id: String, text: String, state: SendState = SendState.SENT) =
        ChatMessage(id, MessageRole.USER, text, sendState = state, clientMessageId = id.removePrefix("u:").takeIf { id != "old" })
    private fun assistant(id: String, content: String, createdAt: Long = 1L) =
        ChatMessage(id, MessageRole.ASSISTANT, content, createdAt = createdAt)

    @Test fun partialHostReplayNeverShortensLocalHistory() {
        val existing = listOf(user("u:old1", "你好呀"), assistant("turn-1", "旧回复"), user("u:old2", "写PPT"), assistant("turn-2", "旧PPT回复"))
        val incoming = listOf(user("u:new", "新问题", SendState.SENDING))
        val merged = ChatHistoryMerge.merge(existing, incoming)
        assertEquals(listOf("u:old1", "turn-1", "u:old2", "turn-2", "u:new"), merged.map { it.id })
        assertTrue(merged.last().sendState == SendState.SENDING)
    }

    @Test fun optimisticUserMergesAndHostEchoReplacesItInPlace() {
        val optimistic = user("u:client1", "问题", SendState.ACCEPTED)
        val existing = listOf(user("u:old", "旧"), assistant("turn-1", "旧回复"), optimistic)
        val echoed = user("u:client1", "问题")
        val merged = ChatHistoryMerge.merge(existing, listOf(echoed, assistant("turn-1", "新回复", createdAt = 9L)))
        assertEquals(listOf("u:old", "turn-1", "u:client1", "turn-1:9"), merged.map { it.id })
        assertEquals("旧回复", merged[1].content)
        assertEquals("新回复", merged.last().content)
        assertEquals(SendState.SENT, merged[2].sendState)
    }

    @Test fun replayUpdatesMatchingAssistantInPlaceWithoutDuplicates() {
        val existing = listOf(user("u:1", "问题"), assistant("turn-1", "流式片段"))
        val incoming = listOf(user("u:1", "问题"), assistant("turn-1", "完整回复"))
        val merged = ChatHistoryMerge.merge(existing, incoming)
        assertEquals(listOf("u:1", "turn-1"), merged.map { it.id })
        assertEquals("完整回复", merged[1].content)
    }

    @Test fun replayedOldTurnDoesNotOverwriteNewTurnWithSameOrdinal() {
        val existing = listOf(
            user("u:old", "旧问题"), assistant("turn-1:100", "旧回复"),
            user("u:new", "新问题"), assistant("turn-1", "新回复", createdAt = 200L),
        )
        val incoming = listOf(user("u:old", "旧问题"), assistant("turn-1", "旧回复最终稿", createdAt = 100L))
        val merged = ChatHistoryMerge.merge(existing, incoming)
        assertEquals(listOf("u:old", "turn-1:100", "u:new", "turn-1"), merged.map { it.id })
        assertEquals("旧回复最终稿", merged[1].content)
        assertEquals("新回复", merged[3].content)
    }

    @Test fun 主机回放带来后端锚点且不会抹掉已持久化的锚点() {
        val existing = listOf(ChatMessage("u:c1", MessageRole.USER, "问题", clientMessageId = "c1", sendState = SendState.SENDING))
        val incoming = listOf(ChatMessage("u:c1", MessageRole.USER, "问题", clientMessageId = "c1", nativeAnchor = "native-user-1"))
        val echoed = ChatHistoryMerge.merge(existing, incoming).single()
        assertEquals("native-user-1", echoed.nativeAnchor)
        assertEquals(SendState.SENT, echoed.sendState)
        // 旧主机回放不带锚点时不能覆盖本地已经记下的后端定位。
        val replay = listOf(ChatMessage("u:c1", MessageRole.USER, "问题", clientMessageId = "c1", nativeAnchor = null))
        assertEquals("native-user-1", ChatHistoryMerge.merge(listOf(echoed), replay).single().nativeAnchor)
    }
}
