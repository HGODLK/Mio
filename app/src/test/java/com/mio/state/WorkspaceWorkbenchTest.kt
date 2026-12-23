package com.mio.state

import com.mio.core.model.DeskRatio
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspaceWorkbenchTest {
    /** 内存版键值存储：模拟 AppPreferences 在切换工作区与进程重启前后的持久化内容。 */
    private class FakeStore {
        val values = linkedMapOf<String, Any?>()
        fun read(): Map<String, Any?> = values.toMap()
        fun writeString(key: String, value: String) { values[key] = value }
        fun writeBoolean(key: String, value: Boolean) { values[key] = value }
        fun writeInt(key: String, value: Int) { values[key] = value }
        fun remove(keys: Collection<String>) { keys.forEach { values.remove(it) } }
    }

    private fun controller(store: FakeStore) =
        WorkspaceWorkbenchController(store::read, store::writeString, store::remove)

    private fun presentationController(store: FakeStore) =
        WorkspacePresentationController(store::read, store::writeBoolean, store::writeInt, store::remove)

    @Test fun remembersEditorOfficeAndLayoutIndependentlyPerWorkspace() {
        val store = FakeStore()
        val workbench = controller(store)
        assertEquals(WorkspaceWorkbenchState(), workbench.stateOf("a"))
        assertTrue(store.values.isEmpty())

        workbench.rememberEditor("a", listOf("a.kt", "b.kt", "a.kt", " "), "b.kt")
        assertEquals(
            WorkspaceEditorMemory(listOf("a.kt", "b.kt"), "b.kt"),
            workbench.stateOf("a").editor,
        )
        assertEquals("workspace.a.workbench", workspaceWorkbenchKey("a"))
        assertTrue(store.values["workspace.a.workbench"] is String)

        // 选中的文件不在页签里时回退到最后一个页签。
        workbench.rememberEditor("a", listOf("a.kt"), "missing.kt")
        assertEquals(WorkspaceEditorMemory(listOf("a.kt"), "a.kt"), workbench.stateOf("a").editor)

        workbench.rememberOffice("a", "doc.pdf")
        val layoutA = WorkspaceLayoutMemory(
            panes = listOf(WorkbenchTab.CHAT, WorkbenchTab.CODE, WorkbenchTab.TERMINAL),
            activeTab = WorkbenchTab.TERMINAL,
            splitRatio = 0.6f,
            rowRatio = 0.4f,
        )
        workbench.rememberLayout("a", layoutA)

        val stateA = workbench.stateOf("a")
        assertEquals("doc.pdf", stateA.officePath)
        assertEquals(
            layoutA.copy(workbenchOpen = true, terminalOpen = true, stacked = false),
            stateA.layout,
        )

        // 修改编辑器记忆不能丢掉同一工作区已保存的文档与布局。
        workbench.rememberEditor("a", listOf("a.kt", "c.kt"), "c.kt")
        assertEquals("doc.pdf", workbench.stateOf("a").officePath)
        assertEquals(WorkbenchTab.TERMINAL, requireNotNull(workbench.stateOf("a").layout).activeTab)

        // 工作区 b 拥有完全独立的记忆，不继承 a 的页签/文档/布局。
        workbench.rememberLayout("b", WorkspaceLayoutMemory(panes = listOf(WorkbenchTab.CHAT), activeTab = WorkbenchTab.CODE))
        workbench.rememberOffice("b", "other.png")
        assertEquals(emptyList<String>(), workbench.stateOf("b").editor.openPaths)
        assertEquals("other.png", workbench.stateOf("b").officePath)
        assertEquals(WorkbenchTab.TERMINAL, workbench.stateOf("a").layout!!.activeTab)
        assertEquals("doc.pdf", workbench.stateOf("a").officePath)
        assertEquals(listOf("a.kt", "c.kt"), workbench.stateOf("a").editor.openPaths)

        // 重启后重建控制器仍按工作区恢复。
        val reopened = controller(store)
        assertEquals(workbench.stateOf("a"), reopened.stateOf("a"))
        assertEquals(workbench.stateOf("b"), reopened.stateOf("b"))
        assertEquals(WorkspaceWorkbenchState(), reopened.stateOf("never-visited"))
    }

    @Test fun ignoresMalformedRecordAndSanitizesBadLayout() {
        val store = FakeStore()
        val workbench = controller(store)
        store.values["workspace.broken.workbench"] = "{not-json"
        assertNull(workbench.stateOrNull("broken"))
        assertEquals(WorkspaceWorkbenchState(), workbench.stateOf("broken"))

        store.values["workspace.bad.workbench"] = """
            {
              "editor": {"openPaths": ["x.kt", "x.kt", ""], "selectedPath": "gone.kt"},
              "officePath": "  ",
              "layout": {
                "panes": ["CHAT", "CODE", "CODE", "TERMINAL", "BROWSER", "OFFICE"],
                "activeTab": "NOPE",
                "stacked": true,
                "splitLeft": true,
                "splitRatio": 9.0,
                "rowRatio": -3.0,
                "workbenchOpen": false,
                "terminalOpen": false
              }
            }
        """.trimIndent()
        val bad = workbench.stateOf("bad")
        assertEquals(WorkspaceEditorMemory(listOf("x.kt"), "x.kt"), bad.editor)
        assertNull(bad.officePath)
        val layout = requireNotNull(bad.layout)
        assertEquals(
            listOf(WorkbenchTab.CHAT, WorkbenchTab.CODE, WorkbenchTab.TERMINAL, WorkbenchTab.BROWSER),
            layout.panes,
        )
        assertEquals(WorkbenchTab.CODE, layout.activeTab)
        assertTrue(layout.workbenchOpen)
        assertTrue(layout.terminalOpen)
        assertFalse(layout.stacked)
        assertEquals(PANE_RATIO_MAX, layout.splitRatio, 0f)
        assertEquals(PANE_RATIO_MIN, layout.rowRatio, 0f)
    }

    @Test fun layoutAppliesToShellAndPhoneKeepsAllWindows() {
        val memory = WorkspaceLayoutMemory(
            panes = listOf(WorkbenchTab.CHAT, WorkbenchTab.CODE, WorkbenchTab.TERMINAL),
            activeTab = WorkbenchTab.TERMINAL,
            stacked = true,
            splitLeft = true,
            splitRatio = 0.6f,
            rowRatio = 0.4f,
        )
        val tablet = ShellUiState(workbenchOpen = true, settingsOpen = true).applyWorkspaceLayout(memory)
        assertEquals(listOf(WorkbenchTab.CHAT, WorkbenchTab.CODE, WorkbenchTab.TERMINAL), tablet.panes)
        assertEquals(WorkbenchTab.TERMINAL, tablet.activeTab)
        assertTrue(tablet.workbenchOpen)
        assertTrue(tablet.terminalOpen)
        assertEquals(0.6f, tablet.splitRatio, 0f)
        assertEquals(0.4f, tablet.rowRatio, 0f)
        assertTrue(tablet.stacked)
        assertTrue(tablet.settingsOpen)

        // 窄屏只显示当前工具窗，其余窗口和停靠关系保留，变宽后可以还原。
        val phone = ShellUiState(layoutRatio = DeskRatio.PHONE, settingsOpen = true).applyWorkspaceLayout(memory)
        assertEquals(tablet.panes, phone.panes)
        assertTrue(phone.toolVisible)
        assertEquals(WorkbenchTab.TERMINAL, phone.activeTab)
        assertTrue(phone.workbenchOpen)
        assertTrue(phone.terminalOpen)
        assertTrue(phone.settingsOpen)

        // 没有工具窗时手机只显示会话。
        val closed = ShellUiState(layoutRatio = DeskRatio.PHONE).applyWorkspaceLayout(WorkspaceLayoutMemory())
        assertEquals(listOf(WorkbenchTab.CHAT), closed.panes)
        assertFalse(closed.workbenchOpen)
        assertFalse(closed.terminalOpen)

        // 页签缺少会话窗时补回会话窗，激活页签回退到最后一个工具窗。
        val repaired = ShellUiState().applyWorkspaceLayout(
            WorkspaceLayoutMemory(
                panes = listOf(WorkbenchTab.CODE, WorkbenchTab.OFFICE),
                activeTab = WorkbenchTab.CHAT,
            ),
        )
        assertEquals(listOf(WorkbenchTab.CHAT, WorkbenchTab.CODE, WorkbenchTab.OFFICE), repaired.panes)
        assertEquals(WorkbenchTab.OFFICE, repaired.activeTab)

        // ShellUiState 写回布局记忆后再套回一致。
        val source = ShellUiState(
            panes = listOf(WorkbenchTab.CHAT, WorkbenchTab.BROWSER),
            activeTab = WorkbenchTab.BROWSER,
            stacked = true,
            splitLeft = true,
            splitRatio = 0.35f,
            rowRatio = 0.65f,
            workbenchOpen = true,
            terminalOpen = false,
        )
        val roundTrip = ShellUiState().applyWorkspaceLayout(source.toWorkspaceLayoutMemory())
        assertEquals(source.panes, roundTrip.panes)
        assertEquals(source.activeTab, roundTrip.activeTab)
        assertTrue(roundTrip.stacked)
        assertTrue(roundTrip.splitLeft)
        assertEquals(source.splitRatio, roundTrip.splitRatio, 0f)
        assertEquals(source.rowRatio, roundTrip.rowRatio, 0f)
        assertTrue(roundTrip.workbenchOpen)
    }

    @Test fun floatingLayoutRoundTripsAndDropsBrokenEntries() {
        val store = FakeStore()
        val workbench = controller(store)
        val box = PaneBox(40f, 60f, 420f, 360f)
        val saved = WorkspaceLayoutMemory(
            panes = listOf(WorkbenchTab.CHAT, WorkbenchTab.CODE, WorkbenchTab.SERIAL),
            floats = mapOf(WorkbenchTab.SERIAL to box, WorkbenchTab.USB to box),
            order = listOf(WorkbenchTab.USB, WorkbenchTab.SERIAL),
            minimized = setOf(WorkbenchTab.CODE, WorkbenchTab.CHAT),
        )
        workbench.rememberLayout("a", saved)
        val layout = requireNotNull(controller(store).stateOf("a").layout)
        assertEquals(mapOf(WorkbenchTab.SERIAL to box), layout.floats)
        assertEquals(listOf(WorkbenchTab.SERIAL), layout.order)
        assertEquals(setOf(WorkbenchTab.CODE), layout.minimized)
    }

    @Test fun staleLayoutIsSetAsideAndResetKeepsEditor() {
        val workbench = controller(FakeStore())
        workbench.rememberEditor("a", listOf("a.kt"), "a.kt")
        workbench.rememberLayout("a", WorkspaceLayoutMemory(panes = listOf(WorkbenchTab.CHAT, WorkbenchTab.CODE)))
        workbench.rememberLayout("a", WorkspaceLayoutMemory(epoch = 1))
        workbench.rememberLayout("a", WorkspaceLayoutMemory(splitRatio = .6f, epoch = 1))
        val state = workbench.stateOf("a")
        assertEquals(.6f, state.layout!!.splitRatio, 0f)
        assertEquals(listOf(WorkbenchTab.CHAT, WorkbenchTab.CODE), state.oldLayout!!.panes)
        workbench.forgetLayout("a")
        assertNull(workbench.stateOf("a").layout)
        assertNull(workbench.stateOf("a").oldLayout)
        assertEquals("a.kt", workbench.stateOf("a").editor.selectedPath)
    }

    @Test fun workbenchKeysStayInvisibleToPresentationAndAreCleanedOnRemoval() {
        val store = FakeStore()
        val workbench = controller(store)
        val presentation = presentationController(store)
        workbench.rememberEditor("dead", listOf("a.kt"), "a.kt")
        workbench.rememberOffice("alive", "doc.pdf")
        workbench.rememberLayout("orphan", WorkspaceLayoutMemory(panes = listOf(WorkbenchTab.CHAT, WorkbenchTab.CODE)))
        store.values["workspace.dead.collapsed"] = true

        // 侧栏展示状态忽略工作台记忆 JSON，不把它当成展示字段。
        assertTrue(decodeWorkspacePresentation(store.read()).containsKey("dead"))
        assertEquals(
            setOf("dead"),
            decodeWorkspacePresentation(store.read()).keys,
        )

        // 正式删除时展示状态控制器一并清掉同一工作区的工作台记忆键。
        presentation.forget("dead")
        assertFalse(store.values.containsKey("workspace.dead.workbench"))
        assertFalse(store.values.containsKey("workspace.dead.collapsed"))
        assertTrue(store.values.containsKey("workspace.alive.workbench"))

        // 清理孤儿工作区时也覆盖只有工作台记忆、没有展示状态的工作区。
        presentation.pruneMissing(listOf("alive"))
        assertFalse(store.values.containsKey("workspace.orphan.workbench"))
        assertTrue(store.values.containsKey("workspace.alive.workbench"))

        // 工作台控制器自己的删除/清理接口同样生效，并清掉当前选中广播。
        workbench.selectWorkspace("alive")
        workbench.forget("alive")
        assertFalse(store.values.containsKey("workspace.alive.workbench"))
        assertNull(workbench.selectedWorkspace.value)
        workbench.rememberOffice("stale", "a.pdf")
        workbench.pruneMissing(emptyList())
        assertFalse(store.values.containsKey("workspace.stale.workbench"))
    }
}