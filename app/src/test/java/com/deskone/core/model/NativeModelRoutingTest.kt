package com.deskone.core.model

import org.junit.Assert.assertEquals
import org.junit.Test

class NativeModelRoutingTest {
    @Test fun claudeSlotsFollowProviderModelOrderWithDefaultFallback() {
        assertEquals(
            mapOf("default" to "qwen3.8-flash", "sonnet" to "qwen3.8-max", "opus" to "deepseek-v4.1-flash-1214", "haiku" to "qwen3.8-flash"),
            NativeModelRouting.claudeSlotMap(listOf("qwen3.8-flash", "qwen3.8-max", "deepseek-v4.1-flash-1214")),
        )
        assertEquals(emptyMap<String, String>(), NativeModelRouting.claudeSlotMap(listOf(" ")))
    }

    @Test fun onlyClaudeMapsProviderModelsToSlotsAndOthersKeepRealIds() {
        val models = listOf("flash", "max", "deepseek")
        assertEquals("default", NativeModelRouting.sessionModelId(AgentBackend.CLAUDE_CODE, "flash", models))
        assertEquals("sonnet", NativeModelRouting.sessionModelId(AgentBackend.CLAUDE_CODE, "max", models))
        assertEquals("opus", NativeModelRouting.sessionModelId(AgentBackend.CLAUDE_CODE, "deepseek", models))
        assertEquals("deepseek", NativeModelRouting.sessionModelId(AgentBackend.CODEX, "deepseek", models))
        assertEquals("deepseek", NativeModelRouting.sessionModelId(AgentBackend.DSH, "deepseek", models))
    }
}
