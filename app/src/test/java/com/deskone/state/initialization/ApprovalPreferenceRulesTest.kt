package com.deskone.state.initialization

import com.deskone.dsh.AgentOption
import com.deskone.state.ApprovalPreference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ApprovalPreferenceRulesTest {
    private val claudeModes = listOf(
        AgentOption("default", "默认"),
        AgentOption("acceptEdits", "自动接受编辑"),
        AgentOption("plan", "计划"),
        AgentOption("bypassPermissions", "跳过权限"),
    )
    private val dshModes = listOf(
        AgentOption("read-only", "仅可查看"),
        AgentOption("workspace-write", "工作区内修改"),
        AgentOption("danger-full-access", "完全权限"),
    )

    @Test fun 权限模式恢复必须同时满足已保存且当前平台提供() {
        assertEquals("bypassPermissions", ApprovalPreference.restorable("bypassPermissions", claudeModes))
        assertEquals("acceptEdits", ApprovalPreference.restorable(" acceptEdits ", claudeModes))
        assertNull(ApprovalPreference.restorable("bypassPermissions", claudeModes.filterNot { it.id == "bypassPermissions" }))
        assertNull(ApprovalPreference.restorable(null, claudeModes))
        assertNull(ApprovalPreference.restorable("   ", claudeModes))
        // 后端完全不报告模式列表时，不发送任何旧值，回退平台默认。
        assertNull(ApprovalPreference.restorable("bypassPermissions", emptyList()))
        // 不同后端的模式 id 互不套用。
        assertEquals("danger-full-access", ApprovalPreference.restorable("danger-full-access", dshModes))
        assertNull(ApprovalPreference.restorable("bypassPermissions", dshModes))
        assertNull(ApprovalPreference.restorable("danger-full-access", claudeModes))
        // 初始化最终校验与恢复计划共用同一套规则。
        assertEquals("bypassPermissions", SessionOptionRules.restorableMode("bypassPermissions", claudeModes))
        assertNull(SessionOptionRules.restorableMode("bypassPermissions", dshModes))
    }

    @Test fun 恢复计划区分首次_需恢复_已生效_不再支持() {
        val first = ApprovalPreference.plan(null, "default", claudeModes)
        assertNull(first.target)
        assertFalse(first.unsupported)

        val restore = ApprovalPreference.plan("bypassPermissions", "default", claudeModes)
        assertEquals("bypassPermissions", restore.target)
        assertFalse(restore.unsupported)

        val same = ApprovalPreference.plan("bypassPermissions", "bypassPermissions", claudeModes)
        assertNull(same.target)
        assertFalse(same.unsupported)
        assertEquals("bypassPermissions", same.saved)

        val unsupported = ApprovalPreference.plan("bypassPermissions", "default", claudeModes.filterNot { it.id == "bypassPermissions" })
        assertNull(unsupported.target)
        assertTrue(unsupported.unsupported)
        assertEquals("bypassPermissions", unsupported.saved)

        // 当前值缺失（null）但保存模式仍受支持时依旧下发。
        assertEquals("acceptEdits", ApprovalPreference.plan("acceptEdits", null, claudeModes).target)
        // 平台没有任何可选模式时只能回退默认，且不标记为“需要下发”。
        val noModes = ApprovalPreference.plan("bypassPermissions", "default", emptyList())
        assertNull(noModes.target)
        assertTrue(noModes.unsupported)
    }

    @Test fun 主机代确认与未确认的实际模式不写入偏好() {
        assertNull(ApprovalPreference.confirmedSelection("bypassPermissions", "bypassPermissions", claudeModes, synthetic = true))
        assertNull(ApprovalPreference.confirmedSelection("bypassPermissions", "default", claudeModes))
        assertNull(ApprovalPreference.confirmedSelection("dontAsk", "dontAsk", claudeModes))
        assertNull(ApprovalPreference.confirmedSelection(" ", " ", claudeModes))
        assertNull(ApprovalPreference.confirmedSelection(null, "default", claudeModes))
        assertEquals("default", ApprovalPreference.confirmedSelection("default", "default", claudeModes))
        assertEquals("bypassPermissions", ApprovalPreference.confirmedSelection("bypassPermissions", "bypassPermissions", claudeModes))
        assertEquals("danger-full-access", ApprovalPreference.confirmedSelection("danger-full-access", "danger-full-access", dshModes))
        // 请求的是 Claude 模式，但当前平台是 DSH：不记录。
        assertNull(ApprovalPreference.confirmedSelection("bypassPermissions", "bypassPermissions", dshModes))
    }

    @Test fun 原生模式切换忽略代确认且只接受当前平台模式() {
        assertEquals("acceptEdits", ApprovalPreference.confirmedNativeChange("acceptEdits", claudeModes))
        assertNull(ApprovalPreference.confirmedNativeChange("bypassPermissions", claudeModes, synthetic = true))
        assertNull(ApprovalPreference.confirmedNativeChange("dontAsk", claudeModes))
        assertNull(ApprovalPreference.confirmedNativeChange(null, claudeModes))
        assertNull(ApprovalPreference.confirmedNativeChange("", claudeModes))
        assertEquals("workspace-write", ApprovalPreference.confirmedNativeChange("workspace-write", dshModes))
        assertNull(ApprovalPreference.confirmedNativeChange("plan", dshModes))
    }
}