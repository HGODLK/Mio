package com.deskone.core.model

import org.junit.Assert.assertEquals
import org.junit.Test

class ModelLabelsTest {
    @Test fun gatewayCombinationIsParsedButSendingIdIsNotModified() {
        val raw = "[\"deskone-gateway\",\"deepseek-v4.1-flash-1214\"]"
        assertEquals("deepseek-v4.1-flash-1214", ModelLabels.extractModelId(raw))
        assertEquals("DeepSeek V4.1 Flash 1214", ModelLabels.display(raw))
    }

    @Test fun configuredDisplayNameWins() {
        val names = mapOf("deepseek-v4.1-flash-1214" to "DeepSeek Flash")
        assertEquals("DeepSeek Flash", ModelLabels.display("[\"deskone-gateway\",\"deepseek-v4.1-flash-1214\"]", names))
    }

    @Test fun plainModelIdIsPrettyPrinted() {
        assertEquals("Claude Sonnet 4.5", ModelLabels.pretty("claude-sonnet-4.5"))
        assertEquals("GPT 4.1", ModelLabels.pretty("gpt-4.1"))
        assertEquals("", ModelLabels.display(""))
    }

    @Test fun commonPermissionModesAreChinese() {
        assertEquals("只读计划", ModelLabels.modeTitle("plan", "Plan"))
        assertEquals("完全访问", ModelLabels.modeTitle("full-access", "Full Access"))
        assertEquals("跳过权限确认", ModelLabels.modeTitle("bypassPermissions", "Bypass Permissions"))
        assertEquals("每次询问", ModelLabels.modeTitle("ask-before-edit", "Ask before edit"))
    }
}
