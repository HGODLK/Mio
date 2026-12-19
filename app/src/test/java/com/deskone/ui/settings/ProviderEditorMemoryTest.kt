package com.deskone.ui.settings

import com.deskone.state.ProviderDraft
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 服务商编辑草稿只服务于“编辑表单在重组时恢复输入”，绝不参与页面导航：
 * 进入服务商管理永远从“全部服务商”列表开始，离开时清掉残留草稿。
 */
class ProviderEditorMemoryTest {
    @Test fun newProviderDraftKeptInMemoryOnlyUntilCleared() {
        val initial = ProviderDraft()
        ProviderEditorMemory.clearNavigation()
        val edited = ProviderDraft(name = "草稿服务商", baseUrl = "https://example.invalid/v1")
        ProviderEditorMemory.put(initial, edited, expanded = 2)
        assertEquals("草稿服务商", ProviderEditorMemory.get(initial)?.draft?.name)
        assertEquals(2, ProviderEditorMemory.get(initial)?.expandedModel)
        ProviderEditorMemory.clear(initial)
        assertNull(ProviderEditorMemory.get(initial))
    }

    @Test fun editingExistingProviderRestoresDraftByIdAndDoesNotLeakAcrossProviders() {
        val first = ProviderDraft(id = "provider-a")
        val second = ProviderDraft(id = "provider-b")
        ProviderEditorMemory.clearNavigation()
        ProviderEditorMemory.put(first, first.copy(name = "未提交"), null)
        assertNotNull(ProviderEditorMemory.get(first))
        assertNull(ProviderEditorMemory.get(second))
        ProviderEditorMemory.clear(first)
        assertNull(ProviderEditorMemory.get(first))
    }

    @Test fun enteringProviderSettingsAlwaysStartsWithAllProvidersList() {
        ProviderEditorMemory.clearNavigation()
        // 即使刚编辑过某个服务商（草稿还在内存里），进入服务商管理也必须先看到全部服务商列表。
        val editing = ProviderDraft(id = "provider-a")
        ProviderEditorMemory.put(editing, editing.copy(name = "编辑中的草稿"), expanded = 0)
        assertNotNull(ProviderEditorMemory.get(editing))
        assertNull(ProviderEditorMemory.initialTarget())
        // 新建草稿同样不会让导航自动跳进“添加服务商”页面。
        val fresh = ProviderDraft()
        ProviderEditorMemory.put(fresh, ProviderDraft(name = "新建草稿"), null)
        assertNull(ProviderEditorMemory.initialTarget())
        ProviderEditorMemory.clearNavigation()
    }

    @Test fun clearNavigationDropsStaleDraftSoNextEntryLoadsCleanForm() {
        val existing = ProviderDraft(id = "provider-a")
        val fresh = ProviderDraft()
        ProviderEditorMemory.clearNavigation()
        ProviderEditorMemory.put(existing, existing.copy(name = "旧草稿"), expanded = 1)
        ProviderEditorMemory.clearNavigation()
        assertNull(ProviderEditorMemory.get(existing))
        assertNull(ProviderEditorMemory.initialTarget())
        // 清理后再进入并打开编辑页，表单拿到的是空草稿，而不是上次残留的输入。
        ProviderEditorMemory.put(fresh, ProviderDraft(name = "另一个草稿"), null)
        assertNotNull(ProviderEditorMemory.get(fresh))
        ProviderEditorMemory.clearNavigation()
        assertNull(ProviderEditorMemory.get(fresh))
    }
}
