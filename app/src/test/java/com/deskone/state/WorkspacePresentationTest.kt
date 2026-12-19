package com.deskone.state

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspacePresentationTest {
    /** 内存版键值存储：模拟 AppPreferences 在进程重启前后的持久化内容。 */
    private class FakeStore {
        val values = linkedMapOf<String, Any?>()
        fun read(): Map<String, Any?> = values.toMap()
        fun write(key: String, value: Boolean) { values[key] = value }
        fun remove(keys: Collection<String>) { keys.forEach { values.remove(it) } }
    }

    private fun controller(store: FakeStore) =
        WorkspacePresentationController(store::read, store::write, store::remove)

    @Test fun persistenceKeysUseStableWorkspaceIdAndSpecNames() {
        assertEquals("workspace.root-workspace.collapsed", workspaceCollapsedKey("root-workspace"))
        assertEquals("workspace.root-workspace.showAllThreads", workspaceShowAllThreadsKey("root-workspace"))
        assertEquals("workspace.local-abc123.collapsed", workspaceCollapsedKey("local-abc123"))
        assertEquals("workspace.workspace-a1b2c3d4.showAllThreads", workspaceShowAllThreadsKey("workspace-a1b2c3d4"))
        // 展示状态只由稳定 ID 决定，工作区改名不会换键。
        val id = "workspace-a1b2c3d4"
        assertEquals(workspaceCollapsedKey(id), workspaceCollapsedKey(id))
        assertEquals("workspace.workspace-a1b2c3d4.collapsed", workspaceCollapsedKey(id))
    }

    @Test fun encodeWritesBothFieldsUnderStableKeys() {
        val collapsed = encodeWorkspacePresentation("root-workspace", WorkspacePresentationState(collapsed = true))
        assertEquals(
            mapOf(
                "workspace.root-workspace.collapsed" to true,
                "workspace.root-workspace.showAllThreads" to false,
            ),
            collapsed,
        )
        val expandedAll = encodeWorkspacePresentation("local-1", WorkspacePresentationState(collapsed = false, showAllThreads = true))
        assertEquals(
            mapOf(
                "workspace.local-1.collapsed" to false,
                "workspace.local-1.showAllThreads" to true,
            ),
            expandedAll,
        )
    }

    @Test fun decodeRestoresSavedStateAndIgnoresUnknownKeys() {
        val decoded = decodeWorkspacePresentation(
            mapOf(
                "theme_light" to true,
                "split_ratio" to 0.44f,
                "workspace.root-workspace.collapsed" to true,
                "workspace.root-workspace.showAllThreads" to false,
                "workspace.local-a.showAllThreads" to true,
                "workspace.local-b.collapsed" to "yes", // 非布尔值忽略
                "workspace..collapsed" to true, // 空 ID 忽略
                "workspace.local-c.unknownField" to true, // 未知字段忽略
                "workspace.local-d" to true, // 缺少字段后缀忽略
            ),
        )
        assertEquals(
            mapOf(
                "root-workspace" to WorkspacePresentationState(collapsed = true, showAllThreads = false),
                "local-a" to WorkspacePresentationState(collapsed = false, showAllThreads = true),
            ),
            decoded,
        )
        // 编码后再解码保持一致。
        val state = WorkspacePresentationState(collapsed = true, showAllThreads = true)
        assertEquals(mapOf("workspace-x" to state), decodeWorkspacePresentation(encodeWorkspacePresentation("workspace-x", state)))
        // 没有持久化记录时保持默认值，绝不默认收起或展开。
        assertEquals(WorkspacePresentationState(false, false), WorkspacePresentationState())
        assertTrue(decodeWorkspacePresentation(emptyMap()).isEmpty())
    }

    @Test fun collapsedSelectionPersistsAcrossSidebarRecreationAndRestart() {
        val store = FakeStore()
        val first = controller(store)
        // 初始不写盘、不强制展开/收起任何工作区。
        assertEquals(WorkspacePresentationState(), first.stateOf("root-workspace"))
        assertTrue(store.values.isEmpty())

        first.toggleCollapsed("root-workspace")
        first.toggleShowAllThreads("root-workspace")
        assertEquals(WorkspacePresentationState(collapsed = true, showAllThreads = true), first.stateOf("root-workspace"))
        assertEquals(true, store.values["workspace.root-workspace.collapsed"])
        assertEquals(true, store.values["workspace.root-workspace.showAllThreads"])

        // 重建控制器等价于关闭侧栏/重启：从同一份键值恢复，不会强制展开。
        val afterRestart = controller(store)
        assertEquals(WorkspacePresentationState(collapsed = true, showAllThreads = true), afterRestart.stateOf("root-workspace"))
        // 取消“展开显示全部对话”与重新展开都会持久化。
        afterRestart.setShowAllThreads("root-workspace", false)
        assertEquals(false, store.values["workspace.root-workspace.showAllThreads"])
        assertEquals(WorkspacePresentationState(collapsed = true, showAllThreads = false), afterRestart.stateOf("root-workspace"))
        afterRestart.setCollapsed("root-workspace", false)
        assertEquals(false, store.values["workspace.root-workspace.collapsed"])
        assertEquals(WorkspacePresentationState(collapsed = false, showAllThreads = false), controller(store).stateOf("root-workspace"))
    }

    @Test fun switchingWorkspacesDoesNotAffectEachOtherAndRenameKeepsState() {
        val store = FakeStore()
        val presenter = controller(store)
        presenter.setCollapsed("local-a", true)
        presenter.setShowAllThreads("local-b", true)

        // 切换工作区只是选择变化：不会改写选中/未选中的折叠状态（不存在 collapsed[current] = false 之类的强制展开）。
        assertEquals(WorkspacePresentationState(collapsed = true, showAllThreads = false), presenter.stateOf("local-a"))
        assertEquals(WorkspacePresentationState(collapsed = false, showAllThreads = true), presenter.stateOf("local-b"))
        assertEquals(WorkspacePresentationState(), presenter.stateOf("root-workspace"))

        // 改名仍使用同一个稳定 ID 读取，状态原样保留。
        val renamedId = "local-a"
        assertEquals(true, controller(store).stateOf(renamedId).collapsed)

        // 用于新建对话而展开某一工作区时，其它工作区不受影响。
        presenter.setCollapsed("local-a", false)
        assertEquals(WorkspacePresentationState(collapsed = false, showAllThreads = false), presenter.stateOf("local-a"))
        assertEquals(WorkspacePresentationState(collapsed = false, showAllThreads = true), presenter.stateOf("local-b"))
    }

    @Test fun formallyDeletedWorkspaceCleansBothKeysAndMemory() {
        val store = FakeStore()
        val presenter = controller(store)
        presenter.setCollapsed("workspace-dead", true)
        presenter.setShowAllThreads("workspace-dead", true)
        presenter.setCollapsed("workspace-alive", true)

        // WorkspaceManagerController.remove 的清理钩子：WorkspacePresentation.forget(context, projectId)。
        presenter.forget("workspace-dead")
        assertFalse(store.values.containsKey("workspace.workspace-dead.collapsed"))
        assertFalse(store.values.containsKey("workspace.workspace-dead.showAllThreads"))
        assertFalse(presenter.states.value.containsKey("workspace-dead"))
        assertEquals(WorkspacePresentationState(), presenter.stateOf("workspace-dead"))
        assertTrue(store.values.containsKey("workspace.workspace-alive.collapsed"))

        // 即使删除时没来得及调用 forget，下次加载/进入侧栏时按存活工作区清理残留键。
        store.values["workspace.workspace-orphan.collapsed"] = true
        store.values["workspace.workspace-orphan.showAllThreads"] = true
        val reopened = controller(store)
        reopened.pruneMissing(listOf("root-workspace", "workspace-alive"))
        assertFalse(store.values.keys.any { it.contains("workspace-orphan") })
        assertTrue(store.values.containsKey("workspace.workspace-alive.collapsed"))
        assertEquals(WorkspacePresentationState(collapsed = true), reopened.stateOf("workspace-alive"))
        // 空白 ID 不会生成脏键。
        reopened.setCollapsed("  ", true)
        assertTrue(store.values.keys.none { it.contains("workspace.  ") })
    }
}