package com.mio.ui

import android.view.KeyEvent
import com.mio.state.WorkbenchTab
import com.mio.ui.command.*
import org.junit.Assert.*
import org.junit.Test

class CommandTest {
    private fun command(id: String, title: String, alias: String = "", key: Int = 0, shift: Boolean = false, shortcut: String = "", tab: WorkbenchTab? = null) =
        Command(id, title, "Git", alias, key, shift, shortcut, tab) {}
    private val all = listOf(
        command("files", "快速打开文件", "quick open", KeyEvent.KEYCODE_P, shortcut = "Ctrl P"),
        command("palette", "命令面板", "command", KeyEvent.KEYCODE_P, true, "Ctrl Shift P"),
        command("review", "审查 Git 变更", "review diff", KeyEvent.KEYCODE_G, shortcut = "Ctrl G", tab = WorkbenchTab.GIT),
        command("web", "浏览器", "browser web", KeyEvent.KEYCODE_2, shortcut = "Ctrl 2"),
    )

    @Test fun 中文英文与快捷键都能检索() {
        assertEquals("review", rankCommands(all, "变更").first().id)
        assertEquals("web", rankCommands(all, "brow").first().id)
        assertEquals("files", rankCommands(all, "ctrl+p").first().id)
        assertEquals("palette", rankCommands(all, "Ctrl Shift P").first().id)
        assertEquals("review", rankCommands(all, "git diff").first().id)
        assertTrue(rankCommands(all, "不存在").isEmpty())
    }

    @Test fun 最近使用与当前窗口优先且不重复() {
        val list = suggestCommands(all, listOf("web", "已删除"), WorkbenchTab.GIT)
        assertEquals(listOf("web", "review"), list.take(2).map { it.second.id })
        assertEquals(all.size, list.map { it.second.id }.distinct().size)
    }

    @Test fun 组合键区分Shift且不抢终端() {
        assertEquals("files", shortcutFor(all, KeyEvent.KEYCODE_P, false, false)?.id)
        assertEquals("palette", shortcutFor(all, KeyEvent.KEYCODE_P, true, true)?.id)
        assertNull(shortcutFor(all, KeyEvent.KEYCODE_P, false, true))
        assertEquals("web", shortcutFor(all, KeyEvent.KEYCODE_2, false, true)?.id)
    }
}
