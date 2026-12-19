package com.deskone.motion

import com.deskone.ui.settings.SettingsScrollMemory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test

/** 第十一章：每个主分类独立记忆滚动位置，页面切走再回来复用同一 ScrollState。 */
class SettingsScrollMemoryTest {
    @Test fun eachMainSectionKeepsItsOwnScrollPosition() {
        val memory = SettingsScrollMemory()
        val general = memory.stateFor(0)
        val models = memory.stateFor(1)
        assertNotSame(general, models)

        general.dispatchRawDelta(180f)
        models.dispatchRawDelta(42f)
        assertEquals(180, memory.stateFor(0).value)
        assertEquals(42, memory.stateFor(1).value)
        assertEquals(0, memory.stateFor(2).value)

        // 再取同一主分类必须还是原来的 ScrollState，位置不会因为页面重组而丢失。
        assertSame(general, memory.stateFor(0))
        assertSame(models, memory.stateFor(1))
        assertEquals(mapOf(0 to 180, 1 to 42, 2 to 0), memory.snapshot())
    }
}