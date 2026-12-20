package com.deskone.ui.sidebar

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.deskone.motion.SettingsMotion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** 侧栏内部导航：压栈/返回、复用设置二级页动效、按页记忆滚动位置与拖拽命中。 */
class SidebarNavigationTest {
    @Test fun pushAndBackNeverLeaveHome() {
        assertEquals(listOf(SidebarPage.Home), sidebarPush(listOf(SidebarPage.Home), SidebarPage.Home))
        val search = sidebarPush(listOf(SidebarPage.Home), SidebarPage.Search)
        assertEquals(listOf(SidebarPage.Home, SidebarPage.Search), search)
        assertEquals(listOf(SidebarPage.Home), sidebarPop(search))
        assertEquals(listOf(SidebarPage.Home), sidebarPop(listOf(SidebarPage.Home)))

        // 同一固定页面重复打开不会堆叠；返回后栈回到主页。
        val again = sidebarPush(search, SidebarPage.Search)
        assertEquals(search, again)
        val tasks = sidebarPush(search, SidebarPage.Tasks)
        assertEquals(search, sidebarPop(tasks))
    }

    @Test fun managementIsOnlyInSettings() {
        assertEquals(listOf("HOME", "SEARCH", "TASKS"), SidebarPageKind.entries.map { it.name })
    }

    @Test fun transitionsReuseSettingsHorizontalMotion() {
        val forward = sidebarPageTransition(SidebarPage.Home, SidebarPage.Search)!!
        assertEquals(SettingsMotion.DetailDistance.value, forward.enteringOffsetDp, 0f)
        assertEquals(-SettingsMotion.DetailDistance.value, forward.exitingOffsetDp, 0f)
        assertEquals(SettingsMotion.DETAIL_MILLIS, forward.enteringDurationMillis)
        assertEquals(SettingsMotion.DETAIL_MILLIS, forward.exitingDurationMillis)
        assertTrue(forward.horizontal)

        val back = sidebarPageTransition(SidebarPage.Search, SidebarPage.Home)!!
        assertEquals(-SettingsMotion.DetailDistance.value, back.enteringOffsetDp, 0f)
        assertEquals(SettingsMotion.DetailDistance.value, back.exitingOffsetDp, 0f)
        assertTrue(back.horizontal)

        val deeper = sidebarPageTransition(SidebarPage.Search, SidebarPage.Tasks)!!
        assertTrue(deeper.enteringOffsetDp > 0f)
        val pop = sidebarPageTransition(SidebarPage.Tasks, SidebarPage.Search)!!
        assertTrue(pop.enteringOffsetDp < 0f)
        assertNull(sidebarPageTransition(SidebarPage.Search, SidebarPage.Search))
    }

    @Test fun scrollMemorySeparatesPagesAndKeepsState() {
        val memory = SidebarScrollMemory()
        val home = memory.stateFor(SidebarPage.Home)
        val search = memory.stateFor(SidebarPage.Search)
        assertEquals(0, home.value)
        assertEquals(0, search.value)
        home.dispatchRawDelta(120f)
        search.dispatchRawDelta(48f)
        assertSame(home, memory.stateFor(SidebarPage.Home))
        assertSame(search, memory.stateFor(SidebarPage.Search))
        assertEquals(120, memory.snapshot()[SidebarPage.Home.key])
        assertEquals(48, memory.snapshot()[SidebarPage.Search.key])
        assertEquals(0, memory.stateFor(SidebarPage.Tasks).value)

    }

    @Test fun uiStateTracksStackAndBackFlag() {
        val state = SidebarUiState()
        assertEquals(SidebarPage.Home, state.page)
        assertFalse(state.canGoBack)
        state.open(SidebarPage.Tasks)
        assertTrue(state.canGoBack)
        assertEquals(SidebarPage.Tasks, state.page)
        assertTrue(state.back())
        assertEquals(SidebarPage.Home, state.page)
        assertFalse(state.back())

        state.open(SidebarPage.Search)
        state.open(SidebarPage.Tasks)
        state.goHome()
        assertEquals(SidebarPage.Home, state.page)
        assertFalse(state.canGoBack)
    }

    @Test fun reorderRequiresSameWorkspaceAndPinGroup() {
        val source = com.deskone.core.model.ChatThread("a", "music", "对话")
        val target = source.copy(id = "b")
        assertTrue(canReorder(source, target, emptySet()))
        assertFalse(canReorder(source, target.copy(projectId = "other"), emptySet()))
        assertFalse(canReorder(source, target, setOf("a")))
        assertFalse(canReorder(source, source, emptySet()))
    }
}
