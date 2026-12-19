package com.deskone.data.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BrowserShortcutsTest {
    @Test
    fun `Ctrl 加减零控制缩放`() {
        assertEquals(BrowserShortcut.ZOOM_IN, BrowserShortcuts.resolve(BrowserShortcuts.KEY_EQUALS, ctrl = true))
        assertEquals(BrowserShortcut.ZOOM_IN, BrowserShortcuts.resolve(BrowserShortcuts.KEY_PLUS, ctrl = true, shift = true))
        assertEquals(BrowserShortcut.ZOOM_IN, BrowserShortcuts.resolve(BrowserShortcuts.KEY_NUMPAD_ADD, ctrl = true))
        assertEquals(BrowserShortcut.ZOOM_OUT, BrowserShortcuts.resolve(BrowserShortcuts.KEY_MINUS, ctrl = true))
        assertEquals(BrowserShortcut.ZOOM_OUT, BrowserShortcuts.resolve(BrowserShortcuts.KEY_NUMPAD_SUBTRACT, ctrl = true))
        assertEquals(BrowserShortcut.RESET_ZOOM, BrowserShortcuts.resolve(BrowserShortcuts.KEY_0, ctrl = true))
        assertEquals(BrowserShortcut.RESET_ZOOM, BrowserShortcuts.resolve(BrowserShortcuts.KEY_NUMPAD_0, ctrl = true))
    }

    @Test
    fun `Ctrl R 刷新 Ctrl L 聚焦地址栏`() {
        assertEquals(BrowserShortcut.RELOAD, BrowserShortcuts.resolve(BrowserShortcuts.KEY_R, ctrl = true))
        assertEquals(BrowserShortcut.FOCUS_ADDRESS, BrowserShortcuts.resolve(BrowserShortcuts.KEY_L, ctrl = true))
    }

    @Test
    fun `没有 Ctrl 或带 Alt 不触发内置快捷键`() {
        assertNull(BrowserShortcuts.resolve(BrowserShortcuts.KEY_R, ctrl = false))
        assertNull(BrowserShortcuts.resolve(BrowserShortcuts.KEY_L, ctrl = false))
        assertNull(BrowserShortcuts.resolve(BrowserShortcuts.KEY_EQUALS, ctrl = false))
        assertNull(BrowserShortcuts.resolve(BrowserShortcuts.KEY_R, ctrl = true, alt = true))
        assertNull(BrowserShortcuts.resolve(BrowserShortcuts.KEY_L, ctrl = true, alt = true))
        assertNull(BrowserShortcuts.resolve(BrowserShortcuts.KEY_EQUALS, ctrl = true, alt = true))
    }

    @Test
    fun `复制粘贴全选等按键不被拦截`() {
        // A=29 C=31 V=50 X=52 Z=54：保留 WebView/输入框原生行为，解析器必须返回 null
        for (keyCode in listOf(29, 31, 50, 52, 54)) {
            assertNull(BrowserShortcuts.resolve(keyCode, ctrl = true))
        }
        assertNull(BrowserShortcuts.resolve(BrowserShortcuts.KEY_R, ctrl = false, alt = false))
    }

    @Test
    fun `键码常量与 Android KeyEvent 公开数值一致`() {
        // JVM 单测里的 android.jar 是空桩，不能读取静态字段，这里直接核对 Android KeyEvent 的公开常量值。
        assertEquals(7, BrowserShortcuts.KEY_0)
        assertEquals(40, BrowserShortcuts.KEY_L)
        assertEquals(46, BrowserShortcuts.KEY_R)
        assertEquals(66, BrowserShortcuts.KEY_EQUALS)
        assertEquals(69, BrowserShortcuts.KEY_MINUS)
        assertEquals(81, BrowserShortcuts.KEY_PLUS)
        assertEquals(144, BrowserShortcuts.KEY_NUMPAD_0)
        assertEquals(160, BrowserShortcuts.KEY_NUMPAD_SUBTRACT)
        assertEquals(161, BrowserShortcuts.KEY_NUMPAD_ADD)
    }
}
