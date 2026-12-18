package com.deskone.core.model

import com.deskone.dsh.AgentSessionCapabilities
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ConversationBranchTest {
    @Test fun onlyCommittedVisibleTextUpToAnchor() {
        val messages = listOf(
            ChatMessage("1", MessageRole.USER, "start"),
            ChatMessage("2", MessageRole.USER, "failed", sendState = SendState.UNKNOWN),
            ChatMessage("3", MessageRole.ASSISTANT, "old", thinking = "hidden",
                blocks = listOf(TextBlock("t", "answer"), ReasoningBlock("r", "secret"))),
            ChatMessage("4", MessageRole.USER, "later"),
        )
        val draft = branchDraft(messages, "3")!!
        assertTrue(draft.contains("start") && draft.contains("answer"))
        listOf("old", "hidden", "secret", "later", "failed").forEach { assertFalse(draft.contains(it)) }
        assertNull(branchDraft(messages, "missing"))
    }

    @Test fun clipsLongHistoryAtUnicodeBoundary() {
        val draft = branchDraft(listOf(ChatMessage("1", MessageRole.USER, "🙂".repeat(15000) + "z")), "1")!!
        assertTrue(draft.length < 24100 && draft.contains("截去") && draft.contains("z"))
        assertEquals(draft, String(draft.toByteArray()))
    }

    @Test fun forkRequiresCapability() {
        assertFalse(AgentSessionCapabilities.fromJson(JSONObject()).fork)
        assertTrue(AgentSessionCapabilities.fromJson(JSONObject().put("fork", true)).fork)
    }
}
