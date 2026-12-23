package com.mio.state

import com.mio.core.model.DeskRatio
import com.mio.state.WorkbenchTab.*
import org.junit.Assert.*
import org.junit.Test

class WindowLayoutTest {
    private val box = PaneBox(100f, 80f, 400f, 320f)
    private fun full() = listOf(CODE, BROWSER, OFFICE).fold(ShellUiState()) { state, tab -> state.openPane(tab) }

    @Test fun `第五窗只登记待选且取消后完全不变`() {
        val state = full()
        assertEquals(4, state.panes.size)
        val asked = state.openPane(TERMINAL)
        assertEquals(TERMINAL, asked.overflow)
        assertEquals(state, asked.copy(overflow = null))
        // 浮动、最小化和收起会话都不腾出名额。
        val hidden = state.floatAt(CODE, box).minimize(BROWSER).minimize(CHAT)
        assertEquals(TERMINAL, hidden.openPane(TERMINAL).overflow)
        assertEquals(hidden, hidden.withPanes(hidden.panes + TERMINAL))
    }

    @Test fun `已打开的窗口只聚焦或还原`() {
        val state = full().minimize(CODE)
        assertFalse(CODE in state.docked)
        val back = state.openPane(CODE)
        assertNull(back.overflow)
        assertEquals(CODE, back.activeTab)
        assertEquals(4, back.docked.size)
    }

    @Test fun `替换沿用原位置且会话不能被替换`() {
        val state = full().floatAt(BROWSER, box).openPane(TERMINAL)
        val next = state.replace(BROWSER, TERMINAL)
        assertEquals(listOf(CHAT, CODE, TERMINAL, OFFICE), next.panes)
        assertEquals(mapOf(TERMINAL to box), next.floats)
        assertEquals(listOf(TERMINAL), next.order)
        assertNull(next.overflow)
        assertEquals(state.panes, state.replace(CHAT, TERMINAL).panes)
    }

    @Test fun `设备页在合并窗与独立窗之间只有一个宿主`() {
        val hub = ShellUiState(hubPage = SERIAL).openPane(TERMINAL)
        assertEquals(SERIAL, hub.hubContent)
        val split = hub.openPane(SERIAL)
        assertEquals(TERMINAL, split.hubContent)
        val merged = split.merge(SERIAL)
        assertFalse(SERIAL in merged.panes)
        assertEquals(SERIAL, merged.hubContent)
        val asked = listOf(CODE, BROWSER).fold(hub) { state, tab -> state.openPane(tab) }.openPane(USB)
        assertTrue(asked.canMerge)
        assertFalse(full().openPane(USB).canMerge)
        assertEquals(4, asked.merge(USB).panes.size)
    }

    @Test fun `关闭或最小化后总有可见窗口`() {
        val one = ShellUiState().openPane(CODE).minimize(CHAT)
        assertTrue(one.chatCollapsed)
        assertEquals(one, one.minimize(CODE))
        assertTrue(one.withPanes(listOf(CHAT)).isShown(CHAT))
        assertEquals(ShellUiState(), ShellUiState().minimize(CHAT))
    }

    @Test fun `窄屏切换不丢窗口`() {
        val state = full().floatAt(CODE, box)
        val phone = state.copy(layoutRatio = DeskRatio.PHONE)
        val chat = phone.restore(CHAT)
        assertFalse(chat.toolVisible)
        assertEquals(state.panes, chat.panes)
        assertEquals(state.floats, chat.floats)
        assertTrue(chat.openPane(OFFICE).toolVisible)
    }

    @Test fun `停靠方案覆盖半屏四角与一主两辅`() {
        fun boxFor(others: List<WorkbenchTab>, zone: DockZone): PaneBox {
            val plan = dockPlan(others, CODE, zone)!!
            assertEquals((others + CODE).toSet(), plan.panes.toSet())
            return plan.layout(1400f, 900f).boxes[plan.panes.indexOf(CODE)]
        }
        for (others in listOf(listOf(CHAT), listOf(CHAT, BROWSER))) {
            assertEquals(PaneBox(0f, 0f, 695f, 900f), boxFor(others, DockZone.LEFT))
            assertEquals(PaneBox(705f, 0f, 695f, 900f), boxFor(others, DockZone.RIGHT))
            assertEquals(PaneBox(0f, 0f, 1400f, 445f), boxFor(others, DockZone.TOP))
            assertEquals(PaneBox(0f, 455f, 1400f, 445f), boxFor(others, DockZone.BOTTOM))
        }
        for (others in listOf(listOf(CHAT, BROWSER), listOf(CHAT, BROWSER, OFFICE))) {
            assertEquals(PaneBox(0f, 0f, 695f, 445f), boxFor(others, DockZone.TOP_LEFT))
            assertEquals(PaneBox(705f, 0f, 695f, 445f), boxFor(others, DockZone.TOP_RIGHT))
            assertEquals(PaneBox(0f, 455f, 695f, 445f), boxFor(others, DockZone.BOTTOM_LEFT))
            assertEquals(PaneBox(705f, 455f, 695f, 445f), boxFor(others, DockZone.BOTTOM_RIGHT))
        }
    }

    @Test fun `落点有迟滞且放不下时不显示`() {
        assertNull(dockZone(50f, 450f, 1400f, 900f, null))
        assertEquals(DockZone.LEFT, dockZone(40f, 450f, 1400f, 900f, null))
        assertEquals(DockZone.LEFT, dockZone(60f, 450f, 1400f, 900f, DockZone.LEFT))
        assertNull(dockZone(70f, 450f, 1400f, 900f, DockZone.LEFT))
        assertEquals(DockZone.TOP_LEFT, dockZone(10f, 100f, 1400f, 900f, null))
        val state = ShellUiState().openPane(CODE).floatAt(CODE, box)
        val narrow = layoutPaneGrid(state.docked, false, false, .5f, .5f, 640f, 900f)
        assertNull(state.dropAt(CODE, narrow, 5f, 450f, 640f, 900f, null))
        assertTrue(state.dropAt(CODE, narrow, 320f, 5f, 640f, 900f, null) is PaneDrop.Dock)
        assertTrue(state.dropAt(CODE, narrow, 320f, 450f, 640f, 900f, null) is PaneDrop.Swap)
        assertNull(state.dropAt(CODE, narrow, 320f, 200f, 640f, 900f, null))
    }

    @Test fun `停靠与换位后窗口不重不漏`() {
        val state = full().floatAt(CODE, box)
        val docked = state.dockAs(CODE, dockPlan(state.docked, CODE, DockZone.BOTTOM_RIGHT)!!)
        assertEquals(listOf(CHAT, BROWSER, OFFICE, CODE), docked.panes)
        assertTrue(docked.floats.isEmpty() && docked.order.isEmpty())
        val swapped = state.swap(CODE, CHAT)
        assertEquals(mapOf(CHAT to box), swapped.floats)
        assertEquals(CODE, swapped.panes[0])
        assertEquals(state.panes.toSet(), swapped.panes.toSet())
        val inGrid = full().swap(CHAT, OFFICE)
        assertEquals(listOf(OFFICE, CODE, BROWSER, CHAT), inGrid.panes)
    }

    @Test fun `浮窗留在可见范围并避开铰链`() {
        assertEquals(PaneBox(200f, 180f, 400f, 320f), visibleFloat(CODE, PaneBox(900f, 900f, 400f, 320f), 600f, 500f))
        assertEquals(300f, visibleFloat(CODE, box, 1000f, 300f).height, 0f)
        val hinge = PaneBox(490f, 0f, 20f, 800f)
        assertEquals(90f, visibleFloat(CODE, PaneBox(200f, 0f, 400f, 300f), 1000f, 800f, hinge).left, 0f)
        assertEquals(510f, visibleFloat(CODE, PaneBox(400f, 0f, 400f, 300f), 1000f, 800f, hinge).left, 0f)
    }

    @Test fun `缩放固定对边并守住最小尺寸`() {
        val left = resizeFloat(CODE, box, -1, 0, 300f, 50f, 1000f, 800f)
        assertEquals(box.right, left.right, 0f)
        assertEquals(minPaneWidth(CODE), left.width, 0f)
        assertEquals(box.height, left.height, 0f)
        assertEquals(PaneBox(100f, 80f, 900f, 720f), resizeFloat(CODE, box, 1, 1, 9000f, 9000f, 1000f, 800f))
    }
}
