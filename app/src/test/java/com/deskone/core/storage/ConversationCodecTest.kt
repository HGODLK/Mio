package com.deskone.core.storage

import com.deskone.core.model.ChatMessage
import com.deskone.core.model.ChatThread
import com.deskone.core.model.MessageRole
import com.deskone.core.model.ReasoningBlock
import com.deskone.core.model.SendState
import com.deskone.core.model.TextBlock
import com.deskone.core.model.ToolCallBlock
import com.deskone.core.model.ToolCallState
import com.deskone.core.model.ToolCallStatus
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationCodecTest {
    @Test fun legacyRecordLoadsWithThinkingToolsTextCompatibilityOrder() {
        val legacy = JSONObject()
            .put("id", "thread-old").put("projectId", "root-workspace").put("title", "旧会话")
            .put("backend", "DSH").put("createdAt", 1L).put("updatedAt", 2L)
            .put("messages", JSONArray()
                .put(JSONObject().put("id", "turn-1").put("role", "ASSISTANT")
                    .put("content", "正文").put("thinking", "旧思考").put("thinkingDurationMs", 1200L)
                    .put("modelId", "[\"deskone-gateway\",\"deepseek-v4.1-flash-1214\"]")
                    .put("toolCalls", JSONArray().put(JSONObject().put("id", "c1").put("name", "other")
                        .put("argumentsJson", JSONObject().put("command", "ls").toString())
                        .put("status", "SUCCESS").put("result", "a.txt")))))
        val loaded = ConversationCodec.decodeThreads(JSONArray().put(legacy).toString())
        val message = loaded.single().messages.single()
        assertEquals(3, message.blocks.size)
        assertTrue(message.blocks[0] is ReasoningBlock)
        assertTrue(message.blocks[1] is ToolCallBlock)
        assertTrue(message.blocks[2] is TextBlock)
        assertEquals(1200L, (message.blocks[0] as ReasoningBlock).durationMs)
        assertFalse(message.streaming)
        assertFalse(message.toolCalls.single().resultTruncated)
    }

    @Test fun newRecordKeepsInterleavedOrderAndPendingStateBecomesUnknownAfterRestart() {
        val message = ChatMessage(
            id = "turn-1", role = MessageRole.ASSISTANT,
            blocks = listOf(
                ReasoningBlock("r:a1:1", "思考", durationMs = 300L, startedAtMs = 10L),
                ToolCallBlock("tool:c1", ToolCallState("c1", "bash", "{\"command\":\"ls\"}", ToolCallStatus.SUCCESS, result = "ok", resultTruncated = true, startedAtMs = 100L, endedAtMs = 150L, durationMs = 50L)),
                TextBlock("t:a2:1", "最终"),
            ),
            toolCalls = listOf(ToolCallState("c1", "bash", "{\"command\":\"ls\"}", ToolCallStatus.SUCCESS)),
            modelId = "model-id", inputTokens = 123L, outputTokens = 45L, durationMs = 900L,
        )
        val user = ChatMessage("u:1", MessageRole.USER, "问题", clientMessageId = "1", sendState = SendState.SENDING)
        val thread = ChatThread("t1", "root-workspace", "标题", messages = listOf(user, message))
        val decoded = ConversationCodec.decodeThreads(ConversationCodec.encodeThreads(listOf(thread))).single()
        val restored = decoded.messages[1]
        assertEquals(listOf("r:a1:1", "tool:c1", "t:a2:1"), restored.blocks.map { it.id })
        assertEquals(123L, restored.inputTokens)
        assertEquals(45L, restored.outputTokens)
        assertEquals(ToolCallStatus.SUCCESS, (restored.blocks[1] as ToolCallBlock).tool.status)
        assertTrue((restored.blocks[1] as ToolCallBlock).tool.resultTruncated)
        assertEquals(SendState.UNKNOWN, decoded.messages[0].sendState)
        assertEquals("1", decoded.messages[0].clientMessageId)
    }

    @Test fun corruptStoreReturnsEmptyInsteadOfCrashing() {
        assertEquals(emptyList<ChatThread>(), ConversationCodec.decodeThreads("{bad json"))
        assertEquals(emptyList<ChatThread>(), ConversationCodec.decodeThreads(null))
    }

    @Test fun nullErrorAndClientIdDoNotDecodeAsLiteralNullString() {
        val message = ChatMessage(id = "turn-ok", role = MessageRole.ASSISTANT, content = "OK.", error = null)
        val thread = ChatThread("t-null", "root-workspace", "测试", messages = listOf(message))
        val decoded = ConversationCodec.decodeThreads(ConversationCodec.encodeThreads(listOf(thread))).single()
        val restored = decoded.messages.single()
        assertEquals(null, restored.error)
        assertEquals(null, restored.clientMessageId)
        assertEquals(null, decoded.remoteSessionId)

        val polluted = JSONObject()
            .put("id", "t-polluted").put("projectId", "root-workspace").put("title", "旧记录")
            .put("backend", "DSH").put("remoteSessionId", JSONObject.NULL)
            .put("messages", JSONArray().put(
                JSONObject().put("id", "m1").put("role", "ASSISTANT").put("content", "OK.")
                    .put("error", "null").put("clientMessageId", JSONObject.NULL),
            ))
        val cleaned = ConversationCodec.decodeThreads(JSONArray().put(polluted).toString()).single()
        assertEquals(null, cleaned.remoteSessionId)
        assertEquals(null, cleaned.messages.single().error)
        assertEquals(null, cleaned.messages.single().clientMessageId)
    }
}
