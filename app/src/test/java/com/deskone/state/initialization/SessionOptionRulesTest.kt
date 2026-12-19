package com.deskone.state.initialization

import com.deskone.core.model.ModelSource
import com.deskone.dsh.AgentOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionOptionRulesTest {
    private val modes = listOf(AgentOption("default", "默认"), AgentOption("acceptEdits", "自动接受编辑"), AgentOption("bypassPermissions", "跳过权限"))
    private val levels = listOf(AgentOption("low", "低"), AgentOption("medium", "中"), AgentOption("high", "高"))

    @Test fun 首次解包与普通启动超时不同() {
        assertEquals(180_000L, SessionOptionRules.runtimeTimeout(firstRun = true))
        assertEquals(30_000L, SessionOptionRules.runtimeTimeout(firstRun = false))
    }

    @Test fun 权限模式只接受后端真实报告的选项() {
        assertTrue(SessionOptionRules.permissionSupported("default", modes))
        assertTrue(SessionOptionRules.permissionSupported("bypassPermissions", modes))
        assertFalse(SessionOptionRules.permissionSupported("plan", modes))
        assertFalse(SessionOptionRules.permissionSupported(null, modes))
        assertFalse(SessionOptionRules.permissionSupported("", modes))
        // 平台没有报告可选列表时，允许展示平台当前模式本身。
        assertTrue(SessionOptionRules.permissionSupported("default", emptyList()))
    }

    @Test fun 不支持的推理等级不会被恢复() {
        assertEquals("high", SessionOptionRules.restorableEffort("high", levels))
        assertNull(SessionOptionRules.restorableEffort("xhigh", levels))
        assertNull(SessionOptionRules.restorableEffort(null, levels))
        assertNull(SessionOptionRules.restorableEffort("", levels))
        assertFalse(SessionOptionRules.reasoningSupported("xhigh", levels))
        // 后端没有报告推理档位时，也不应发送任何档位。
        assertNull(SessionOptionRules.restorableEffort("high", emptyList()))
    }

    @Test fun 模型只能恢复到当前能力里存在的ID() {
        val options = listOf(AgentOption("deepseek-v4.1-flash-1214", "deepseek-v4.1-flash-1214"), AgentOption("gpt-6.1-sol", "gpt-6.1-sol"))
        assertEquals("gpt-6.1-sol", SessionOptionRules.restorableModel("gpt-6.1-sol", options))
        assertNull(SessionOptionRules.restorableModel("gpt-6.2-sol", options))
        assertNull(SessionOptionRules.restorableModel(" ", options))
    }

    @Test fun 已解析选项保留真实模型与来源信息() {
        val options = ResolvedSessionOptions(
            backendId = "claude", providerId = "relay-a", modelId = "deepseek-v4.1-flash-1214",
            modelDisplayName = "deepseek-v4.1-flash-1214", availableModels = emptyList(),
            permissionModes = modes, selectedPermission = "default", reasoningLevels = levels,
            selectedReasoning = "high", supportsImages = true, sessionKey = "claude/s1",
            modelSource = ModelSource.PROVIDER, modelChannelId = "relay-a", modelChannelName = "Relay A",
        )
        assertEquals("deepseek-v4.1-flash-1214", options.modelDisplayName)
        assertEquals(ModelSource.PROVIDER, options.modelSource)
        assertEquals("relay-a", options.providerId)
        assertEquals("claude/s1", options.sessionKey)
    }
}
