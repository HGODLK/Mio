package com.deskone.ui.settings

import com.deskone.state.SettingsSection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test

/** 设置滚动记忆：主分类、二级页与手机设置首页各自独立且可复用。 */
class SettingsScrollMemoryDetailTest {
    @Test
    fun sectionDetailAndRootStatesAreIndependentAndReused() {
        val memory = SettingsScrollMemory()
        val modelsList = memory.stateFor(SettingsSection.MODELS, null)
        val providerEditor = memory.stateFor(SettingsSection.MODELS, ProviderDetailNew)
        val appearance = memory.stateFor(SettingsSection.APPEARANCE, null)
        val root = memory.rootState()

        assertNotSame(modelsList, providerEditor)
        assertNotSame(providerEditor, appearance)
        assertNotSame(root, modelsList)
        assertSame(root, memory.rootState())

        modelsList.dispatchRawDelta(120f)
        providerEditor.dispatchRawDelta(40f)
        root.dispatchRawDelta(15f)

        assertEquals(120, memory.stateFor(SettingsSection.MODELS, null).value)
        assertEquals(40, memory.stateFor(SettingsSection.MODELS, ProviderDetailNew).value)
        assertEquals(15, memory.rootState().value)
        assertEquals(mapOf("MODELS:$ProviderDetailNew" to 40), memory.detailSnapshot())
    }

    @Test
    fun sectionMainPageSharesTheSameStateAsIndexedLookup() {
        val memory = SettingsScrollMemory()
        val bySection = memory.stateFor(SettingsSection.RUNTIME, null)
        val byIndex = memory.stateFor(SettingsSection.RUNTIME.ordinal)
        assertSame(bySection, byIndex)
        bySection.dispatchRawDelta(33f)
        assertEquals(mapOf(SettingsSection.RUNTIME.ordinal to 33), memory.snapshot())
    }
}