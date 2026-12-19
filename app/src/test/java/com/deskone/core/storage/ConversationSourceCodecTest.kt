package com.deskone.core.storage

import com.deskone.core.model.AgentBackend
import com.deskone.core.model.ChatMessage
import com.deskone.core.model.ChatThread
import com.deskone.core.model.MessageRole
import com.deskone.core.model.ModelSource
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationSourceCodecTest {
    @Test fun 会话来源字段往返并兼容旧记录() {
        val thread = ChatThread(
            id = "agent-claude/s1", projectId = "p1", title = "旧聊天", backend = AgentBackend.CLAUDE_CODE,
            messages = listOf(ChatMessage(id = "m1", role = MessageRole.ASSISTANT, content = "hi")),
            remoteSessionId = "claude/s1", modelSource = ModelSource.PROVIDER,
            modelChannelId = "relay-a", modelChannelName = "Relay A",
        )
        val decoded = ConversationCodec.decodeThreads(ConversationCodec.encodeThreads(listOf(thread))).single()
        assertEquals(ModelSource.PROVIDER, decoded.modelSource)
        assertEquals("relay-a", decoded.modelChannelId)
        assertEquals("Relay A", decoded.modelChannelName)
        assertFalse(decoded.prepared)
        assertFalse(decoded.isDraft)

        val legacy = JSONObject()
            .put("id", "legacy-1").put("projectId", "p1").put("title", "旧版")
            .put("backend", "CODEX").put("createdAt", 1L).put("updatedAt", 2L)
            .put("messages", JSONArray())
        val old = ConversationCodec.threadFromJson(legacy)
        assertNull(old.modelSource)
        assertNull(old.modelChannelId)
        assertNull(old.modelChannelName)
        assertFalse(old.prepared)
    }

    @Test fun 只有草稿或预备会话不算正式历史() {
        val draft = ChatThread(id = "draft-1", projectId = "p1", title = "新对话", backend = AgentBackend.CLAUDE_CODE)
        assertTrue(draft.isDraft)
        val prepared = draft.copy(prepared = true, remoteSessionId = "claude/temp", modelSource = ModelSource.OFFICIAL_LOGIN)
        assertTrue(prepared.isDraft)
        val sent = prepared.copy(prepared = false, messages = listOf(ChatMessage(id = "u1", role = MessageRole.USER, content = "hello")))
        assertFalse(sent.isDraft)
        val formalEmpty = ChatThread(id = "agent-codex/s2", projectId = "p1", title = "Codex", backend = AgentBackend.CODEX, remoteSessionId = "codex/s2")
        assertFalse(formalEmpty.isDraft)
    }

    @Test fun 消息后端锚点往返保留且旧记录为null() {
        val message = ChatMessage(
            id = "u:c1", role = MessageRole.USER, content = "你好", clientMessageId = "c1", nativeAnchor = "native-user-1",
        )
        val encoded = ConversationCodec.messageToJson(message)
        assertEquals("native-user-1", ConversationCodec.messageFromJson(encoded).nativeAnchor)
        val assistant = ChatMessage(id = "turn-1", role = MessageRole.ASSISTANT, content = "回复", nativeAnchor = "native-assistant-1")
        assertEquals("native-assistant-1", ConversationCodec.messageFromJson(ConversationCodec.messageToJson(assistant)).nativeAnchor)
        val legacy = JSONObject(encoded.toString()).apply { remove("nativeAnchor") }
        assertNull(ConversationCodec.messageFromJson(legacy).nativeAnchor)
    }

    @Test fun 旧的本地编辑与分叉标题前缀读取时清理() {
        val base = JSONObject().put("id", "t1").put("projectId", "p1").put("backend", "CODEX").put("messages", JSONArray())
        assertEquals("原标题", ConversationCodec.threadFromJson(JSONObject(base.toString()).put("title", "编辑 · 原标题")).title)
        assertEquals("原标题", ConversationCodec.threadFromJson(JSONObject(base.toString()).put("title", "分叉 · 原标题")).title)
        assertEquals("后端整理标题", ConversationCodec.threadFromJson(JSONObject(base.toString()).put("title", "后端整理标题")).title)
    }
}
