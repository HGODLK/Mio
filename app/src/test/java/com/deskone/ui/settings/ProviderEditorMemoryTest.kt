package com.deskone.ui.settings

import com.deskone.state.ProviderDraft
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ProviderEditorMemoryTest {
    @Test fun newProviderDraftSurvivesSectionSwitchInMemoryOnly() {
        val initial = ProviderDraft()
        ProviderEditorMemory.clear(initial)
        val edited = ProviderDraft(name = "草稿服务商", baseUrl = "https://example.invalid/v1")
        ProviderEditorMemory.put(initial, edited, expanded = 2)
        assertEquals("草稿服务商", ProviderEditorMemory.get(initial)?.draft?.name)
        assertEquals(2, ProviderEditorMemory.get(initial)?.expandedModel)
        assertEquals("new:", ProviderEditorMemory.restoreTarget())
        ProviderEditorMemory.clear(initial)
        assertNull(ProviderEditorMemory.get(initial))
        assertNull(ProviderEditorMemory.restoreTarget())
    }

    @Test fun editingExistingProviderRestoresByIdAndDoesNotLeakAcrossProviders() {
        val first = ProviderDraft(id = "provider-a")
        val second = ProviderDraft(id = "provider-b")
        ProviderEditorMemory.clear(first)
        ProviderEditorMemory.put(first, first.copy(name = "未提交"), null)
        assertEquals("provider-a", ProviderEditorMemory.restoreTarget())
        assertNotNull(ProviderEditorMemory.get(first))
        assertNull(ProviderEditorMemory.get(second))
        ProviderEditorMemory.clear(first)
    }
}
