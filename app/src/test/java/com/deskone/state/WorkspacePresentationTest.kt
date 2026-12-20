package com.deskone.state

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspacePresentationTest {
    /** 内存版键值存储：模拟 AppPreferences 在进程重启前后的持久化内容。 */
    private class FakeStore {
        val values = linkedMapOf<String, Any?>()
        fun read(): Map<String, Any?> = values.toMap()
        fun writeBoolean(key: String, value: Boolean) { values[key] = value }
        fun writeInt(key: String, value: Int) { values[key] = value }
        fun remove(keys: Collection<String>) { keys.forEach { values.remove(it) } }
    }

    private fun controller(store: FakeStore) =
        WorkspacePresentationController(store::read, store::writeBoolean, store::writeInt, store::remove)

    @Test fun defaultsShowFiveThreadsWithZeroBatchesAndNoButton() {
        val state = WorkspacePresentationState()
        assertFalse(state.collapsed)
        assertEquals(0, state.expandedBatches)
        assertEquals(5, THREADS_PER_PROJECT)
        assertEquals(15, THREADS_PER_EXPAND_BATCH)

        // 总数不超过 5 条：全部显示，不出现展开/收起按钮。
        listOf(-3, 0, 1, 4, 5).forEach { total ->
            assertNull(threadExpansionActionLabel(total, 0))
            assertEquals(0, remainingThreadCount(total, 0))
            assertEquals(if (total < 0) 0 else total, visibleThreadCount(total, 0))
        }
        // 默认只露 5 条，剩余数量进入“展开显示（N）”。
        assertEquals(5, visibleThreadCount(19, 0))
        assertEquals(14, remainingThreadCount(19, 0))
        assertEquals("展开显示（14）", threadExpansionActionLabel(19, 0))
    }

    @Test fun eachExpandAddsFifteenThreadsAndClampsToTotal() {
        // 40 条：5 → 20 → 35 → 40（最后一批只多露 5 条）。
        assertEquals(5, visibleThreadCount(40, 0))
        assertEquals(20, visibleThreadCount(40, 1))
        assertEquals(35, visibleThreadCount(40, 2))
        assertEquals(40, visibleThreadCount(40, 3))
        // 超出总数的批次保持 clamp 在 total，不会多显示。
        assertEquals(40, visibleThreadCount(40, 4))
        assertEquals(40, visibleThreadCount(40, 99))
        assertEquals(0, remainingThreadCount(40, 3))

        // 总数 18：5 → 18，一步到位后批次继续增加也保持 18。
        assertEquals(5, visibleThreadCount(18, 0))
        assertEquals(18, visibleThreadCount(18, 1))
        assertEquals(18, visibleThreadCount(18, 99))

        // 每一批的文案都由“剩余未显示数量”决定。
        assertEquals("展开显示（35）", threadExpansionActionLabel(40, 0))
        assertEquals("展开显示（20）", threadExpansionActionLabel(40, 1))
        assertEquals("展开显示（5）", threadExpansionActionLabel(40, 2))
        assertEquals("收起", threadExpansionActionLabel(40, 3))

        // 21 条：剩余 16 → 剩余 1 → 全部显示后出现“收起”。
        assertEquals("展开显示（16）", threadExpansionActionLabel(21, 0))
        assertEquals(20, visibleThreadCount(21, 1))
        assertEquals("展开显示（1）", threadExpansionActionLabel(21, 1))
        assertEquals(21, visibleThreadCount(21, 2))
        assertEquals("收起", threadExpansionActionLabel(21, 2))

        // 6 条：展开一次即全部显示。
        assertEquals("展开显示（1）", threadExpansionActionLabel(6, 0))
        assertEquals(6, visibleThreadCount(6, 1))
        assertEquals("收起", threadExpansionActionLabel(6, 1))
    }

    @Test fun collapseOnlyAppearsWhenTotalOverFiveAndAllShown() {
        // 恰好 5 条时无论批次多大都不出现任何按钮。
        (0..3).forEach { batches -> assertNull(threadExpansionActionLabel(5, batches)) }
        // 多于 5 条：还有剩余时是“展开显示（N）”，剩余为 0 才是“收起”。
        (6..30).forEach { total ->
            val fullyExpandedBatches = (total - THREADS_PER_PROJECT + THREADS_PER_EXPAND_BATCH - 1) / THREADS_PER_EXPAND_BATCH
            assertEquals("收起", threadExpansionActionLabel(total, fullyExpandedBatches))
            assertTrue(threadExpansionActionLabel(total, fullyExpandedBatches - 1)!!.startsWith("展开显示（"))
        }
        // 负数/非法批次按 0 批处理，不会越界或倒退显示数量。
        assertEquals(5, visibleThreadCount(30, -2))
        assertEquals(25, remainingThreadCount(30, -2))
        // 极大批次不溢出，仍 clamp 到总数。
        assertEquals(Int.MAX_VALUE, visibleThreadCount(Int.MAX_VALUE, Int.MAX_VALUE))
        assertEquals(0, remainingThreadCount(Int.MAX_VALUE, Int.MAX_VALUE))
        assertEquals("收起", threadExpansionActionLabel(Int.MAX_VALUE, Int.MAX_VALUE))
    }

    @Test fun persistenceKeysUseNewExpandedBatchesKeyAndKeepLegacyReadable() {
        assertEquals("workspace.root-workspace.collapsed", workspaceCollapsedKey("root-workspace"))
        assertEquals("workspace.root-workspace.expandedBatches", workspaceExpandedBatchesKey("root-workspace"))
        assertEquals("workspace.root-workspace.showAllThreads", workspaceLegacyShowAllThreadsKey("root-workspace"))
        assertEquals("workspace.local-abc123.expandedBatches", workspaceExpandedBatchesKey("local-abc123"))
        assertEquals("workspace.workspace-a1b2c3d4.expandedBatches", workspaceExpandedBatchesKey("workspace-a1b2c3d4"))
        // 展示状态只由稳定 ID 决定，工作区改名不会换键。
        val id = "workspace-a1b2c3d4"
        assertEquals("workspace.workspace-a1b2c3d4.collapsed", workspaceCollapsedKey(id))
        assertEquals("workspace.workspace-a1b2c3d4.expandedBatches", workspaceExpandedBatchesKey(id))
    }

    @Test fun encodeWritesCollapsedAndBatchesUnderStableKeysWithoutLegacyKey() {
        val collapsed = encodeWorkspacePresentation("root-workspace", WorkspacePresentationState(collapsed = true))
        assertEquals(
            mapOf<String, Any>(
                "workspace.root-workspace.collapsed" to true,
                "workspace.root-workspace.expandedBatches" to 0,
            ),
            collapsed,
        )
        assertFalse(collapsed.keys.any { it.endsWith(".showAllThreads") })

        val expanded = encodeWorkspacePresentation("local-1", WorkspacePresentationState(collapsed = false, expandedBatches = 2))
        assertEquals(
            mapOf<String, Any>(
                "workspace.local-1.collapsed" to false,
                "workspace.local-1.expandedBatches" to 2,
            ),
            expanded,
        )
        assertFalse(expanded.keys.any { it.endsWith(".showAllThreads") })

        // 编码后再解码保持一致；负数批次在编码时归零。
        val state = WorkspacePresentationState(collapsed = true, expandedBatches = 4)
        assertEquals(mapOf("workspace-x" to state), decodeWorkspacePresentation(encodeWorkspacePresentation("workspace-x", state)))
        val sanitized = decodeWorkspacePresentation(encodeWorkspacePresentation("neg", WorkspacePresentationState(expandedBatches = -3)))
        assertEquals(WorkspacePresentationState(expandedBatches = 0), sanitized.getValue("neg"))
    }

    @Test fun decodeRestoresSavedStateAndIgnoresUnknownOrMalformedKeys() {
        val decoded = decodeWorkspacePresentation(
            mapOf(
                "theme_light" to true,
                "split_ratio" to 0.44f,
                "workspace.root-workspace.collapsed" to true,
                "workspace.root-workspace.expandedBatches" to 2,
                "workspace.local-a.expandedBatches" to -1, // 负数失效值忽略，回退默认 0 批
                "workspace.local-b.expandedBatches" to "2", // 非 Int 的新键忽略
                "workspace.local-b.showAllThreads" to true, // 新键失效时回退旧键兼容
                "workspace.local-c.collapsed" to "yes", // 非布尔值忽略
                "workspace.local-d.showAllThreads" to "true", // 旧键非布尔值忽略
                "workspace..collapsed" to true, // 空 ID 忽略
                "workspace..expandedBatches" to 5, // 空 ID 忽略
                "workspace.local-e.unknownField" to true, // 未知字段忽略
                "workspace.local-f" to true, // 缺少字段后缀忽略
            ),
        )
        assertEquals(
            mapOf(
                "root-workspace" to WorkspacePresentationState(collapsed = true, expandedBatches = 2),
                "local-b" to WorkspacePresentationState(expandedBatches = 1),
            ),
            decoded,
        )
        // 没有持久化记录时保持默认值，绝不默认收起或展开。
        assertEquals(WorkspacePresentationState(false, 0), WorkspacePresentationState())
        assertTrue(decodeWorkspacePresentation(emptyMap()).isEmpty())
    }

    @Test fun legacyShowAllTrueIsReadAsOneBatchAndFalseAsDefault() {
        val decoded = decodeWorkspacePresentation(
            mapOf(
                "workspace.legacy-true.showAllThreads" to true,
                "workspace.legacy-false.showAllThreads" to false,
                "workspace.legacy-true-with-collapsed.collapsed" to true,
                "workspace.legacy-true-with-collapsed.showAllThreads" to true,
            ),
        )
        assertEquals(WorkspacePresentationState(collapsed = false, expandedBatches = 1), decoded["legacy-true"])
        assertEquals(WorkspacePresentationState(collapsed = false, expandedBatches = 0), decoded["legacy-false"])
        assertEquals(WorkspacePresentationState(collapsed = true, expandedBatches = 1), decoded["legacy-true-with-collapsed"])
        // 旧 true 映射为 1 批：默认 5 + 15 = 20 条；40 条时仍有 20 条剩余，可继续按批展开。
        val migratedBatches = decoded.getValue("legacy-true").expandedBatches
        assertEquals(20, visibleThreadCount(40, migratedBatches))
        assertEquals("展开显示（20）", threadExpansionActionLabel(40, migratedBatches))

        // 控制器读取旧数据时同样生效，且初始化只读不写、不改写旧键。
        val store = FakeStore()
        store.values["workspace.legacy-true.showAllThreads"] = true
        store.values["workspace.legacy-false.showAllThreads"] = false
        val presenter = controller(store)
        assertEquals(WorkspacePresentationState(expandedBatches = 1), presenter.stateOf("legacy-true"))
        assertEquals(WorkspacePresentationState(expandedBatches = 0), presenter.stateOf("legacy-false"))
        assertTrue(store.values.containsKey("workspace.legacy-true.showAllThreads"))
        assertFalse(store.values.containsKey("workspace.legacy-true.expandedBatches"))
    }

    @Test fun legacyTrueContinuesWithNewBatchesThenWritesNewKeyAndDropsLegacyKey() {
        // 旧 true 下继续点“展开显示”：1 批 → 2 批，写新键并删除旧键。
        val store = FakeStore()
        store.values["workspace.legacy-true.showAllThreads"] = true
        val presenter = controller(store)
        presenter.expandMore("legacy-true")
        assertEquals(WorkspacePresentationState(expandedBatches = 2), presenter.stateOf("legacy-true"))
        assertEquals(2, store.values["workspace.legacy-true.expandedBatches"])
        assertFalse(store.values.containsKey("workspace.legacy-true.showAllThreads"))
        // 重启后不会再被旧 true 覆盖为新键优先的 2 批。
        assertEquals(WorkspacePresentationState(expandedBatches = 2), controller(store).stateOf("legacy-true"))

        // 旧 true 下直接点“收起”：写新键 0 并删除旧键，之后保持收起。
        val store2 = FakeStore()
        store2.values["workspace.legacy-true.showAllThreads"] = true
        val presenter2 = controller(store2)
        presenter2.collapseExpanded("legacy-true")
        assertEquals(0, presenter2.stateOf("legacy-true").expandedBatches)
        assertEquals(0, store2.values["workspace.legacy-true.expandedBatches"])
        assertFalse(store2.values.containsKey("workspace.legacy-true.showAllThreads"))
        assertEquals(WorkspacePresentationState(expandedBatches = 0), controller(store2).stateOf("legacy-true"))
    }

    @Test fun newKeyTakesPrecedenceOverLegacyKeyRegardlessOfEntryOrder() {
        val decoded = decodeWorkspacePresentation(
            mapOf(
                "workspace.migrated.showAllThreads" to true,
                "workspace.migrated.expandedBatches" to 3,
                "workspace.collapsed-again.showAllThreads" to true,
                "workspace.collapsed-again.expandedBatches" to 0,
                "workspace.legacy-false-new-two.showAllThreads" to false,
                "workspace.legacy-false-new-two.expandedBatches" to 2,
                "workspace.order.expandedBatches" to 2,
                "workspace.order.showAllThreads" to true,
            ),
        )
        assertEquals(3, decoded.getValue("migrated").expandedBatches)
        assertEquals(0, decoded.getValue("collapsed-again").expandedBatches)
        assertEquals(2, decoded.getValue("legacy-false-new-two").expandedBatches)
        assertEquals(2, decoded.getValue("order").expandedBatches)
    }

    @Test fun expandMoreAccumulatesBatchesAndCollapseResetsToZero() {
        val store = FakeStore()
        val presenter = controller(store)
        // 初始不写盘、不强制展开/收起任何工作区。
        assertEquals(WorkspacePresentationState(collapsed = true), presenter.stateOf("root-workspace"))
        assertTrue(store.values.isEmpty())

        presenter.toggleCollapsed("root-workspace")
        presenter.expandMore("root-workspace")
        assertEquals(WorkspacePresentationState(expandedBatches = 1), presenter.stateOf("root-workspace"))
        assertEquals(1, store.values["workspace.root-workspace.expandedBatches"])
        assertEquals(false, store.values["workspace.root-workspace.collapsed"])

        presenter.expandMore("root-workspace")
        presenter.expandMore("root-workspace")
        assertEquals(3, presenter.stateOf("root-workspace").expandedBatches)
        assertEquals(3, store.values["workspace.root-workspace.expandedBatches"])

        // 收起归零并持久化，再次展开从 1 批重新累计。
        presenter.collapseExpanded("root-workspace")
        assertEquals(WorkspacePresentationState(expandedBatches = 0), presenter.stateOf("root-workspace"))
        assertEquals(0, store.values["workspace.root-workspace.expandedBatches"])
        assertFalse(store.values.containsKey("workspace.root-workspace.showAllThreads"))
        presenter.expandMore("root-workspace")
        assertEquals(1, presenter.stateOf("root-workspace").expandedBatches)
        assertEquals(1, store.values["workspace.root-workspace.expandedBatches"])

        // 直接设置批次：负数按 0 处理，极大值下 expandMore 不溢出。
        presenter.setExpandedBatches("root-workspace", -5)
        assertEquals(0, presenter.stateOf("root-workspace").expandedBatches)
        presenter.setExpandedBatches("root-workspace", Int.MAX_VALUE)
        presenter.expandMore("root-workspace")
        assertEquals(Int.MAX_VALUE, presenter.stateOf("root-workspace").expandedBatches)
        assertEquals(Int.MAX_VALUE, store.values["workspace.root-workspace.expandedBatches"])
    }

    @Test fun expandedBatchesPersistAcrossRestartAndSidebarRecreation() {
        val store = FakeStore()
        val first = controller(store)
        first.setCollapsed("root-workspace", false)
        first.toggleCollapsed("root-workspace")
        first.expandMore("root-workspace")
        first.expandMore("root-workspace")
        assertEquals(WorkspacePresentationState(collapsed = true, expandedBatches = 2), first.stateOf("root-workspace"))
        assertEquals(true, store.values["workspace.root-workspace.collapsed"])
        assertEquals(2, store.values["workspace.root-workspace.expandedBatches"])
        assertFalse(store.values.containsKey("workspace.root-workspace.showAllThreads"))

        // 重建控制器等价于关闭侧栏/重启：从同一份键值恢复展开批次，不会重置为 0。
        val afterRestart = controller(store)
        assertEquals(WorkspacePresentationState(collapsed = true, expandedBatches = 2), afterRestart.stateOf("root-workspace"))
        afterRestart.expandMore("root-workspace")
        assertEquals(3, store.values["workspace.root-workspace.expandedBatches"])
        assertEquals(3, controller(store).stateOf("root-workspace").expandedBatches)

        afterRestart.setCollapsed("root-workspace", false)
        assertEquals(false, store.values["workspace.root-workspace.collapsed"])
        // 折叠开关只改 collapsed，不重置已展开批次数。
        assertEquals(WorkspacePresentationState(collapsed = false, expandedBatches = 3), controller(store).stateOf("root-workspace"))

        afterRestart.collapseExpanded("root-workspace")
        assertEquals(0, store.values["workspace.root-workspace.expandedBatches"])
        assertEquals(WorkspacePresentationState(collapsed = false, expandedBatches = 0), controller(store).stateOf("root-workspace"))
    }

    @Test fun workspacesKeepIndependentExpansionProgressAndRenameKeepsState() {
        val store = FakeStore()
        val presenter = controller(store)
        presenter.expandMore("local-a")
        presenter.expandMore("local-a")
        presenter.expandMore("local-b")
        presenter.setCollapsed("local-a", true)

        assertEquals(WorkspacePresentationState(collapsed = true, expandedBatches = 2), presenter.stateOf("local-a"))
        assertEquals(WorkspacePresentationState(collapsed = false, expandedBatches = 1), presenter.stateOf("local-b"))
        assertEquals(WorkspacePresentationState(collapsed = true), presenter.stateOf("root-workspace"))
        assertEquals(2, store.values["workspace.local-a.expandedBatches"])
        assertEquals(1, store.values["workspace.local-b.expandedBatches"])

        // 切换工作区只是选择变化：不重置其它工作区的展开批次，改名仍使用同一个稳定 ID 读取。
        assertEquals(2, controller(store).stateOf("local-a").expandedBatches)
        assertEquals(1, controller(store).stateOf("local-b").expandedBatches)

        // 收起 local-b 只影响它自己；折叠/展开 local-a 也不影响 local-b。
        presenter.collapseExpanded("local-b")
        assertEquals(2, presenter.stateOf("local-a").expandedBatches)
        assertEquals(0, presenter.stateOf("local-b").expandedBatches)
        presenter.setCollapsed("local-a", false)
        assertEquals(WorkspacePresentationState(collapsed = false, expandedBatches = 2), presenter.stateOf("local-a"))
        assertEquals(WorkspacePresentationState(collapsed = false, expandedBatches = 0), presenter.stateOf("local-b"))
    }

    @Test fun formallyDeletedWorkspaceCleansCollapsedNewAndLegacyKeysAndMemory() {
        val store = FakeStore()
        val presenter = controller(store)
        presenter.setCollapsed("workspace-dead", true)
        presenter.expandMore("workspace-dead")
        presenter.expandMore("workspace-dead")
        presenter.setCollapsed("workspace-alive", true)
        presenter.expandMore("workspace-alive")
        // 模拟旧版本遗留的 showAllThreads 键（尚未迁移）。
        store.values["workspace.workspace-dead.showAllThreads"] = true
        store.values["workspace.workspace-legacy-only.showAllThreads"] = true

        // WorkspaceManagerController.remove 的清理钩子：WorkspacePresentation.forget(context, projectId)。
        presenter.forget("workspace-dead")
        assertFalse(store.values.containsKey("workspace.workspace-dead.collapsed"))
        assertFalse(store.values.containsKey("workspace.workspace-dead.expandedBatches"))
        assertFalse(store.values.containsKey("workspace.workspace-dead.showAllThreads"))
        assertFalse(presenter.states.value.containsKey("workspace-dead"))
        assertEquals(WorkspacePresentationState(), presenter.stateOf("workspace-dead"))
        // 存活工作区的两种键原样保留。
        assertEquals(true, store.values["workspace.workspace-alive.collapsed"])
        assertEquals(1, store.values["workspace.workspace-alive.expandedBatches"])

        // 只有旧键的工作区也要清干净。
        presenter.forget("workspace-legacy-only")
        assertFalse(store.values.containsKey("workspace.workspace-legacy-only.showAllThreads"))

        // 删除不误伤 ID 以被删 ID 为前缀的其它工作区。
        presenter.setCollapsed("workspace-dead-extra", true)
        store.values["workspace.workspace-dead-extra.showAllThreads"] = true
        presenter.forget("workspace-dead")
        assertTrue(store.values.containsKey("workspace.workspace-dead-extra.collapsed"))
        assertTrue(store.values.containsKey("workspace.workspace-dead-extra.showAllThreads"))

        // 空白 ID 不会生成脏键。
        presenter.setCollapsed("  ", true)
        presenter.expandMore("  ")
        assertTrue(store.values.keys.none { it.contains("workspace.  ") })
    }

    @Test fun pruneMissingCleansOrphanKeysOfAllKindsWithoutTouchingAliveWorkspaces() {
        val store = FakeStore()
        val presenter = controller(store)
        presenter.setCollapsed("workspace-alive", true)
        presenter.expandMore("workspace-alive")
        // 删除时没来得及调用 forget 的残留：新键、旧键、仅旧键 false、以及无法解码的损坏键。
        store.values["workspace.workspace-orphan.collapsed"] = true
        store.values["workspace.workspace-orphan.expandedBatches"] = 2
        store.values["workspace.workspace-orphan-legacy.showAllThreads"] = true
        store.values["workspace.workspace-orphan-legacy-false.showAllThreads"] = false
        store.values["workspace.workspace-orphan-broken.collapsed"] = "yes"
        store.values["workspace.workspace-orphan-broken.showAllThreads"] = 1
        // 未知字段本就不参与解析，保留也不会被当成状态。
        store.values["workspace.workspace-orphan-unknown.unknownField"] = true

        val reopened = controller(store)
        assertEquals(2, reopened.stateOf("workspace-orphan").expandedBatches)
        reopened.pruneMissing(listOf("root-workspace", "workspace-alive"))

        assertFalse(store.values.keys.any { it.startsWith("workspace.workspace-orphan.") })
        assertFalse(store.values.keys.any { it.startsWith("workspace.workspace-orphan-legacy.") })
        assertFalse(store.values.keys.any { it.startsWith("workspace.workspace-orphan-legacy-false.") })
        assertFalse(store.values.keys.any { it.startsWith("workspace.workspace-orphan-broken.") })
        listOf("workspace-orphan", "workspace-orphan-legacy", "workspace-orphan-legacy-false", "workspace-orphan-broken")
            .forEach { assertFalse(reopened.states.value.containsKey(it)) }

        // 存活工作区的状态与键保留。
        assertTrue(store.values.containsKey("workspace.workspace-alive.collapsed"))
        assertTrue(store.values.containsKey("workspace.workspace-alive.expandedBatches"))
        assertEquals(WorkspacePresentationState(collapsed = true, expandedBatches = 1), reopened.stateOf("workspace-alive"))
    }
}