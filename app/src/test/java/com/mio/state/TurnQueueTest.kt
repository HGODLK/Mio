package com.mio.state

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class TurnQueueTest {
    @Test fun editAndRemoveKeepOrderAndThreadIsolation() {
        val queue = TurnQueue()
        val first = WaitingInput("一", emptyList())
        val second = WaitingInput("二", emptyList())
        queue.add("a", first)
        queue.add("a", second)
        queue.add("b", first)
        queue.edit("a", second.id, "修改")
        queue.edit("a", first.id, " ")
        assertEquals(listOf(first, second.copy(text = "修改")), queue.items("a"))
        queue.remove("a", first.id)
        assertEquals(second.id, queue.items("a").single().id)
        queue.clear("a")
        assertTrue(queue.items("a").isEmpty())
        assertEquals(first, queue.items("b").single())
    }

    @Test fun onlyHideVersionNotices() {
        val event = JSONObject().put("type", "notice").put("text", "Claude Agent SDK 0.3.353 与验证版本 0.3.346 不一致，继续运行")
        assertTrue(isAgentDiagnostic(event))
        event.put("text", "Claude CLI 2.1.353 未经本版 dsh-tui 验证（已验证：2.1.346），继续运行")
        assertTrue(isAgentDiagnostic(event))
        event.put("text", "We're changing auto mode to no longer charge for classifier requests in Claude Code. " +
            "https://code.claude.com/docs/en/auto-mode-classifier-billing")
        assertTrue(isAgentDiagnostic(event))
        assertFalse(isAgentDiagnostic(event.put("type", "user.message")))
        assertFalse(isAgentDiagnostic(event.put("type", "notice").put("level", "error")))
    }
}
