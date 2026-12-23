package com.mio.state.permission

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PermissionCenterTest {
    private class Memory : PermissionCenter.Store {
        val values = HashMap<String, String>()
        override fun read(key: String) = values[key]
        override fun write(key: String, value: String?) { if (value == null) values.remove(key) else values[key] = value }
    }

    private val store = Memory()
    private val center = PermissionCenter(store)
    private fun subject(kind: PermissionKind, thread: String = "a", target: String = "", workspace: String = "w") =
        PermissionSubject(workspace, thread, kind, target)

    @Test fun `默认全部询问`() {
        PermissionKind.entries.forEach { assertFalse(center.allows(subject(it, target = "x"))) }
    }

    @Test fun `分项明确选择优先于全局`() {
        center.setGlobal(PermissionChoice.ALWAYS)
        assertTrue(center.allows(subject(PermissionKind.MCP)))
        center.setChoice(PermissionKind.MCP, PermissionChoice.ASK)
        assertFalse(center.allows(subject(PermissionKind.MCP)))
        center.setChoice(PermissionKind.MCP, PermissionChoice.FOLLOW)
        assertTrue(center.allows(subject(PermissionKind.MCP)))
    }

    @Test fun `会话授权按工作区会话能力和设备隔离`() {
        center.grant(subject(PermissionKind.BROWSER))
        assertTrue(center.allows(subject(PermissionKind.BROWSER)))
        assertFalse(center.allows(subject(PermissionKind.BROWSER, thread = "b")))
        assertFalse(center.allows(subject(PermissionKind.BROWSER, workspace = "v")))
        assertFalse(center.allows(subject(PermissionKind.MCP)))
        center.grant(subject(PermissionKind.SERIAL, target = "one"))
        assertFalse(center.allows(subject(PermissionKind.SERIAL, target = "two")))
        assertFalse(center.allows(subject(PermissionKind.USB, target = "one")))
    }

    @Test fun `没有目标的设备请求不能获得长期授权`() {
        center.grant(subject(PermissionKind.USB))
        center.trust(PermissionKind.USB, "", "未知")
        assertFalse(center.allows(subject(PermissionKind.USB)))
        assertTrue(center.state.value.trusted.isEmpty())
    }

    @Test fun `接管和会话删除会清理临时授权`() {
        center.grant(subject(PermissionKind.BROWSER))
        center.grant(subject(PermissionKind.MCP))
        center.revoke("a", PermissionKind.BROWSER)
        assertFalse(center.allows(subject(PermissionKind.BROWSER)))
        assertTrue(center.allows(subject(PermissionKind.MCP)))
        center.forgetThread("a")
        assertTrue(center.state.value.grants.isEmpty())
    }

    @Test fun `重启保留策略和设备信任但不保留会话授权`() {
        center.setChoice(PermissionKind.BROWSER, PermissionChoice.ALWAYS)
        center.trust(PermissionKind.SERIAL, "1a86:7523:SN1", "CH340\t串口")
        center.grant(subject(PermissionKind.MCP))
        val again = PermissionCenter(store)
        assertTrue(again.allows(subject(PermissionKind.BROWSER, thread = "z")))
        assertTrue(again.allows(subject(PermissionKind.SERIAL, target = "1a86:7523:SN1")))
        assertFalse(again.allows(subject(PermissionKind.USB, target = "1a86:7523:SN1")))
        assertFalse(again.allows(subject(PermissionKind.MCP)))
    }

    @Test fun `重置恢复默认并清空存储`() {
        center.setGlobal(PermissionChoice.ALWAYS)
        center.trust(PermissionKind.USB, "id", "名称")
        center.reset()
        assertTrue(store.values.isEmpty())
        assertEquals(PermissionSnapshot(), center.state.value)
    }

    @Test fun `损坏的信任记录会被忽略`() {
        assertTrue(PermissionCenter.decodeTrusted("坏数据\nAGENT\tx\ty\nUSB\t\t空").isEmpty())
    }
}
