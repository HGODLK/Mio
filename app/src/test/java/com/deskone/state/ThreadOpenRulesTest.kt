package com.deskone.state

import com.deskone.core.model.AgentBackend
import com.deskone.core.model.ChatMessage
import com.deskone.core.model.ChatThread
import com.deskone.core.model.MessageRole
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThreadOpenRulesTest {
    private fun formal(id: String = "t1", backend: AgentBackend = AgentBackend.CODEX) = ChatThread(
        id = id,
        projectId = "root-workspace",
        title = "测试",
        backend = backend,
        modelSource = null,
        messages = listOf(ChatMessage(id = "u1", role = MessageRole.USER, content = "hi")),
    )

    private fun draft(backend: AgentBackend = AgentBackend.CODEX) = ChatThread(
        id = "draft-1",
        projectId = "root-workspace",
        title = "新对话",
        backend = backend,
        prepared = true,
    )

    @Test fun formalThreadNeedsLoadWhenNotReadyOrMissingState() {
        val thread = formal()
        assertTrue(ThreadOpenRules.shouldAutoLoad(thread, ready = true, hostConnected = true, hasRuntime = false, hasCapabilities = false, preparing = false, switching = false))
        // 重连后只有 runtime 或只有缺 capabilities 时也应补齐。
        assertTrue(ThreadOpenRules.shouldAutoLoad(thread, ready = true, hostConnected = true, hasRuntime = true, hasCapabilities = false, preparing = false, switching = false))
        assertTrue(ThreadOpenRules.shouldAutoLoad(thread, ready = true, hostConnected = true, hasRuntime = false, hasCapabilities = true, preparing = false, switching = false))
    }

    @Test fun alreadyOpenedFormalThreadIsSkipped() {
        assertFalse(ThreadOpenRules.shouldAutoLoad(formal(), ready = true, hostConnected = true, hasRuntime = true, hasCapabilities = true, preparing = false, switching = false))
    }

    @Test fun draftThreadIsHandledByDraftPreparationNotAutoLoad() {
        assertFalse(ThreadOpenRules.shouldAutoLoad(draft(), ready = true, hostConnected = true, hasRuntime = false, hasCapabilities = false, preparing = false, switching = false))
    }

    @Test fun preconditionsAndConcurrencyGuardsBlockAutoLoad() {
        val thread = formal()
        assertFalse(ThreadOpenRules.shouldAutoLoad(null, true, true, false, false, false, false))
        assertFalse(ThreadOpenRules.shouldAutoLoad(thread, ready = false, hostConnected = true, hasRuntime = false, hasCapabilities = false, preparing = false, switching = false))
        assertFalse(ThreadOpenRules.shouldAutoLoad(thread, ready = true, hostConnected = false, hasRuntime = false, hasCapabilities = false, preparing = false, switching = false))
        assertFalse(ThreadOpenRules.shouldAutoLoad(thread, ready = true, hostConnected = true, hasRuntime = false, hasCapabilities = false, preparing = true, switching = false))
        assertFalse(ThreadOpenRules.shouldAutoLoad(thread, ready = true, hostConnected = true, hasRuntime = false, hasCapabilities = false, preparing = false, switching = true))
        assertFalse(ThreadOpenRules.shouldAutoLoad(formal(backend = AgentBackend.NONE), true, true, false, false, false, false))
    }

    @Test fun allRealBackendsFollowTheSameRule() {
        listOf(AgentBackend.CODEX, AgentBackend.CLAUDE_CODE, AgentBackend.ANTIGRAVITY, AgentBackend.DSH).forEach { backend ->
            assertTrue(
                "${backend.wire} 切到未打开的旧对话应自动 attach",
                ThreadOpenRules.shouldAutoLoad(formal(backend = backend), ready = true, hostConnected = true, hasRuntime = false, hasCapabilities = false, preparing = false, switching = false),
            )
        }
    }
}
