package com.mio.state

import com.mio.core.model.*
import com.mio.core.storage.ConversationCodec
import com.mio.data.browser.DesktopViewport
import org.junit.Assert.*
import org.junit.Test

class PaneLayoutTest {
    @Test fun overdragClosesOnlyTheCompressedSide() {
        val panes = listOf(WorkbenchTab.CHAT, WorkbenchTab.CODE, WorkbenchTab.OFFICE)
        val grid = layoutPaneGrid(panes, false, false, .5f, .5f, 1200f, 800f)
        val x = PaneDividerAxis.VERTICAL
        val y = PaneDividerAxis.HORIZONTAL
        assertTrue(grid.collapseTargets(panes, x, grid.horizontalLimits.maxRatio).isEmpty())
        assertEquals(panes.drop(1).toSet(), grid.collapseTargets(panes, x, .9f))
        assertEquals(setOf(WorkbenchTab.CODE), grid.collapseTargets(panes, y, .1f))
        val collapsed = ShellUiState(panes = panes).collapseSide(grid.collapseTargets(panes, x, .1f), x)
        assertTrue(collapsed.chatCollapsed && collapsed.stacked)
        assertTrue(WorkbenchTab.CHAT in collapsed.panes)
    }

    @Test fun chatCannotCloseAndFourthToolReplacesAnExistingTool() {
        var state = ShellUiState()
        assertEquals(state, state.withPanes(emptyList()))
        for (tool in listOf(WorkbenchTab.CODE,WorkbenchTab.OFFICE,WorkbenchTab.BROWSER,WorkbenchTab.TERMINAL)) {
            state = state.openPane(tool)
            assertTrue(state.panes.size <= 4)
            assertEquals(state.panes.distinct(), state.panes)
            assertTrue(WorkbenchTab.CHAT in state.panes)
            assertTrue(tool in state.panes)
        }
        assertTrue(state.terminalOpen)
        assertFalse(state.withPanes(state.panes - WorkbenchTab.TERMINAL).terminalOpen)
        assertEquals(WorkbenchTab.CHAT, state.moveTo(WorkbenchTab.CHAT,3).panes.last())
    }

    @Test fun dropTargetsFollowDividersAndEdgeDocking() {
        fun drop(count: Int,x: Float,y: Float) = paneDrop(count,x,y,.4f,.6f,false)
        assertEquals(PaneDrop(0,true),drop(2,.8f,.1f))
        assertEquals(PaneDrop(1,true),drop(2,.2f,.98f))
        assertEquals(PaneDrop(2,splitLeft=true),drop(3,.2f,.9f))
        assertEquals(listOf(0,1,2,3), listOf(.1f,.8f).flatMap { y -> listOf(.2f,.7f).map { x -> drop(4,x,y).index } })
    }

    @Test fun phoneKeepsOneToolAndChat() {
        val state = ShellUiState(layoutRatio=DeskRatio.PHONE).openPane(WorkbenchTab.BROWSER).openPane(WorkbenchTab.CODE)
        assertEquals(listOf(WorkbenchTab.CHAT,WorkbenchTab.CODE),state.panes)
    }

    @Test fun messageImageSurvivesHostEchoAndReload() {
        val thread = ChatThread("draft-id","project","新对话")
        assertTrue(thread.isDraft)
        val sent = ChatMessage("u:m",MessageRole.USER,"图片",imageIds=listOf("local-a","local-b"),sendState=SendState.SENDING)
        val merged = ChatHistoryMerge.merge(listOf(sent),listOf(sent.copy(imageIds=listOf("host-image"))))
        val saved = thread.copy(messages=merged)
        assertFalse(saved.isDraft)
        val restored = ConversationCodec.decodeThreads(ConversationCodec.encodeThreads(listOf(saved))).single()
        assertEquals(sent.imageIds,restored.messages.single().imageIds)
    }

    @Test fun viewportDefaultAndLimits() {
        assertEquals(DesktopViewport(1920,1080,100),DesktopViewport())
        assertTrue(runCatching { DesktopViewport(3840,2560) }.isFailure)
        assertTrue(runCatching { DesktopViewport(zoom=300) }.isFailure)
    }

    // ---- 第五章：最小窗口尺寸、分隔线比例/吸附/迟滞与两窗/三窗/四窗拖手位置 ----

    @Test fun minPaneSizesMatchChapterFive() {
        assertEquals(360f, minPaneWidth(WorkbenchTab.CHAT), 0f)
        assertEquals(300f, minPaneHeight(WorkbenchTab.CHAT), 0f)
        for (tab in listOf(WorkbenchTab.BROWSER, WorkbenchTab.CODE, WorkbenchTab.OFFICE)) {
            assertEquals(320f, minPaneWidth(tab), 0f)
            assertEquals(260f, minPaneHeight(tab), 0f)
        }
        assertEquals(320f, minPaneWidth(WorkbenchTab.TERMINAL), 0f)
        assertEquals(220f, minPaneHeight(WorkbenchTab.TERMINAL), 0f)
    }

    @Test fun splitLimitsKeepBothMinimumsAndRatioRoundTrips() {
        val limits = splitLimits(1000f, 360f, 320f, SplitPriority.LEADING)
        assertEquals(360f, limits.minPosition, 0.001f)
        assertEquals(680f, limits.maxPosition, 0.001f)
        assertEquals(360f, limits.clamp(100f), 0.001f)
        assertEquals(680f, limits.clamp(990f), 0.001f)
        assertEquals(0.5f, limits.ratioAt(500f), 0.001f)
        assertEquals(0.5f, normalizePaneRatio(Float.NaN), 0f)
        assertEquals(PANE_RATIO_MIN, normalizePaneRatio(-1f), 0f)
        assertEquals(PANE_RATIO_MAX, normalizePaneRatio(9f), 0f)
    }

    @Test fun chatKeepsMinimumSizeWhenSpaceIsTight() {
        // 可用宽 600dp，工具 320 + 会话 360 放不下：会话在右侧时优先保证会话 360，工具被压缩到 240。
        val narrowRightChat = layoutPaneGrid(listOf(WorkbenchTab.CODE, WorkbenchTab.CHAT), false, false, 0.5f, 0.5f, 610f, 500f)
        assertEquals(240f, narrowRightChat.boxes[0].width, 0.001f)
        assertEquals(360f, narrowRightChat.boxes[1].width, 0.001f)
        assertEquals(10f, narrowRightChat.boxes[1].left - narrowRightChat.boxes[0].right, 0.001f)
        // 会话在左侧时同样优先保留 360。
        val narrowLeftChat = layoutPaneGrid(listOf(WorkbenchTab.CHAT, WorkbenchTab.CODE), false, false, 0.5f, 0.5f, 610f, 500f)
        assertEquals(360f, narrowLeftChat.boxes[0].width, 0.001f)
        assertEquals(240f, narrowLeftChat.boxes[1].width, 0.001f)
        // 空间足够时把比例夹到最小尺寸边界，不会让任一窗低于下限。
        val wide = layoutPaneGrid(listOf(WorkbenchTab.CHAT, WorkbenchTab.CODE), false, false, 0.05f, 0.5f, 1000f, 500f)
        assertEquals(360f, wide.boxes[0].width, 0.001f)
        assertEquals(630f, wide.boxes[1].width, 0.001f)
        val wideRight = layoutPaneGrid(listOf(WorkbenchTab.CODE, WorkbenchTab.CHAT), false, false, 0.99f, 0.5f, 1000f, 500f)
        assertEquals(630f, wideRight.boxes[0].width, 0.001f)
        assertEquals(360f, wideRight.boxes[1].width, 0.001f)
    }

    @Test fun dragSnapsAtSixDpAndDetachesAtTenDp() {
        // 可用宽 2400dp：1/3、1/2、2/3 都在最小尺寸允许范围内（0.15..0.8667）。
        val usable = 2400f
        val limits = splitLimits(usable, 360f, 320f, SplitPriority.LEADING)
        // 进入：距 50% 5dp 时吸附。
        val enter = resolveSplitDrag(0.5f + 5f / usable, usable, null, limits)
        assertEquals(0.5f, enter.ratio, 0.0001f)
        assertEquals(0.5f, enter.snapTarget!!, 0.0001f)
        // 未吸附时 7dp 不吸附。
        val outside = resolveSplitDrag(0.5f + 7f / usable, usable, null, limits)
        assertNull(outside.snapTarget)
        assertEquals(0.5f + 7f / usable, outside.ratio, 0.0001f)
        // 已吸附：离开 9dp 仍保持吸附。
        val hold = resolveSplitDrag(0.5f + 9f / usable, usable, 0.5f, limits)
        assertEquals(0.5f, hold.ratio, 0.0001f)
        assertEquals(0.5f, hold.snapTarget!!, 0.0001f)
        // 已吸附：离开 11dp 才脱离，并跟随原始比例。
        val detach = resolveSplitDrag(0.5f + 11f / usable, usable, 0.5f, limits)
        assertNull(detach.snapTarget)
        assertEquals(0.5f + 11f / usable, detach.ratio, 0.0001f)
        // 33.33% 与 66.67% 同样是吸附点。
        val oneThird = resolveSplitDrag(1f / 3f - 5f / usable, usable, null, limits)
        assertEquals(1f / 3f, oneThird.ratio, 0.00001f)
        assertEquals(1f / 3f, oneThird.snapTarget!!, 0.00001f)
        val twoThirds = resolveSplitDrag(2f / 3f + 4f / usable, usable, null, limits)
        assertEquals(2f / 3f, twoThirds.ratio, 0.00001f)
        assertEquals(2f / 3f, twoThirds.snapTarget!!, 0.00001f)
        // 吸附点识别：只有精确落在磁吸点才视为“已吸附”（拖手按下时用于迟滞初始化）。
        assertEquals(0.5f, snapTargetOf(0.5f)!!, 0f)
        assertNull(snapTargetOf(0.5f + 0.001f))
        // 磁吸结果仍受最小尺寸约束：窗口较窄时 1/3 会被夹到允许下限。
        val tight = splitLimits(800f, 360f, 320f, SplitPriority.LEADING)
        val clamped = resolveSplitDrag(1f / 3f, 800f, null, tight)
        assertEquals(360f / 800f, clamped.ratio, 0.0001f)
    }

    @Test fun twoPaneGeometryUsesTenDpGapAndCenteredDividers() {
        val sideBySide = layoutPaneGrid(listOf(WorkbenchTab.CHAT, WorkbenchTab.CODE), false, false, 0.5f, 0.5f, 1000f, 700f)
        assertEquals(1, sideBySide.dividers.size)
        val vertical = sideBySide.dividers.single()
        assertEquals(PaneDividerAxis.VERTICAL, vertical.axis)
        assertEquals(495f, sideBySide.boxes[0].width, 0.001f)
        assertEquals(495f, sideBySide.boxes[1].width, 0.001f)
        assertEquals(0f, sideBySide.boxes[0].left, 0.001f)
        assertEquals(505f, sideBySide.boxes[1].left, 0.001f)
        assertEquals(1000f, sideBySide.boxes[1].right, 0.001f)
        assertEquals(700f, sideBySide.boxes[0].height, 0.001f)
        assertEquals(500f, vertical.centerX, 0.001f)
        assertEquals(350f, vertical.centerY, 0.001f)

        val stacked = layoutPaneGrid(listOf(WorkbenchTab.CHAT, WorkbenchTab.CODE), true, false, 0.5f, 0.5f, 900f, 700f)
        val horizontal = stacked.dividers.single()
        assertEquals(PaneDividerAxis.HORIZONTAL, horizontal.axis)
        assertEquals(345f, stacked.boxes[0].height, 0.001f)
        assertEquals(355f, stacked.boxes[1].top, 0.001f)
        assertEquals(345f, stacked.boxes[1].height, 0.001f)
        assertEquals(450f, horizontal.centerX, 0.001f)
        assertEquals(350f, horizontal.centerY, 0.001f)
        assertTrue(stacked.boxes[0].width == 900f && stacked.boxes[1].width == 900f)
    }

    @Test fun threePaneHorizontalDividerOnlyOnSplitSide() {
        // splitLeft = true：上下分栏的一对窗口在左侧（index 1/2），index 0 会话单独在右侧。
        val leftPair = layoutPaneGrid(listOf(WorkbenchTab.CHAT, WorkbenchTab.CODE, WorkbenchTab.BROWSER), false, true, 0.5f, 0.5f, 1000f, 800f)
        // 三窗只有两条分隔线：左右分栏一条，上下分栏一条（只落在分栏侧）。
        assertEquals(2, leftPair.dividers.size)
        val vertical = leftPair.dividers.single { it.axis == PaneDividerAxis.VERTICAL }
        val horizontal = leftPair.dividers.single { it.axis == PaneDividerAxis.HORIZONTAL }
        val left = leftPair.boxes[1].width
        assertEquals(0f, leftPair.boxes[1].left, 0.001f)
        assertEquals(0f, leftPair.boxes[2].left, 0.001f)
        assertEquals(left, leftPair.boxes[2].width, 0.001f)
        assertEquals(leftPair.boxes[1].bottom + 10f, leftPair.boxes[2].top, 0.001f)
        assertEquals(leftPair.boxes[1].right + 10f, leftPair.boxes[0].left, 0.001f)
        assertEquals(800f, leftPair.boxes[0].height, 0.001f)
        // 竖向拖手在左右分栏之间；横向拖手只落在左侧分栏列的中心，不跨越到右侧会话。
        assertEquals(left + 5f, vertical.centerX, 0.001f)
        assertEquals(left / 2f, horizontal.centerX, 0.001f)
        assertTrue(horizontal.centerX + 28f <= left)
        assertTrue(horizontal.centerX + 28f < vertical.centerX)

        // splitLeft = false：上下分栏的一对窗口在右侧（index 1/2），index 0 会话在左侧。
        val rightPair = layoutPaneGrid(listOf(WorkbenchTab.CHAT, WorkbenchTab.CODE, WorkbenchTab.BROWSER), false, false, 0.5f, 0.5f, 1000f, 800f)
        val vertical2 = rightPair.dividers.single { it.axis == PaneDividerAxis.VERTICAL }
        val horizontal2 = rightPair.dividers.single { it.axis == PaneDividerAxis.HORIZONTAL }
        val leftWidth = rightPair.boxes[0].width
        assertEquals(0f, rightPair.boxes[0].left, 0.001f)
        assertEquals(leftWidth + 10f, rightPair.boxes[1].left, 0.001f)
        assertEquals(rightPair.boxes[1].left, rightPair.boxes[2].left, 0.001f)
        assertTrue(horizontal2.centerX - 28f >= rightPair.boxes[1].left)
        assertTrue(horizontal2.centerX - 28f > vertical2.centerX)
    }

    @Test fun fourPaneDividersDoNotOverlapAtCrossing() {
        val layout = layoutPaneGrid(
            listOf(WorkbenchTab.CHAT, WorkbenchTab.CODE, WorkbenchTab.BROWSER, WorkbenchTab.OFFICE),
            false, false, 0.5f, 0.5f, 1200f, 800f,
        )
        assertEquals(4, layout.boxes.size)
        assertEquals(2, layout.dividers.size)
        val vertical = layout.dividers.single { it.axis == PaneDividerAxis.VERTICAL }
        val horizontal = layout.dividers.single { it.axis == PaneDividerAxis.HORIZONTAL }
        // 拖手最大尺寸：厚 6dp（半厚 3）、长 56dp（半长 28）。两个矩形不能相交。
        fun overlaps(
            aLeft: Float, aTop: Float, aRight: Float, aBottom: Float,
            bLeft: Float, bTop: Float, bRight: Float, bBottom: Float,
        ) = aLeft < bRight && bLeft < aRight && aTop < bBottom && bTop < aBottom
        val verticalPill = floatArrayOf(vertical.centerX - 3f, vertical.centerY - 28f, vertical.centerX + 3f, vertical.centerY + 28f)
        val horizontalPill = floatArrayOf(horizontal.centerX - 28f, horizontal.centerY - 3f, horizontal.centerX + 28f, horizontal.centerY + 3f)
        assertFalse(overlaps(verticalPill[0], verticalPill[1], verticalPill[2], verticalPill[3], horizontalPill[0], horizontalPill[1], horizontalPill[2], horizontalPill[3]))
        // 竖向拖手放在上排中心，横向拖手放在左列中心，都远离 2×2 交叉点。
        assertEquals(layout.top / 2f, vertical.centerY, 0.001f)
        assertTrue(vertical.centerY + 28f < layout.top)
        assertEquals(layout.left / 2f, horizontal.centerX, 0.001f)
        assertTrue(horizontal.centerX + 28f < layout.left)
        // 四窗矩形两两不重叠，间隙恰为 10dp。
        val b = layout.boxes
        assertEquals(b[0].right + 10f, b[1].left, 0.001f)
        assertEquals(b[2].right + 10f, b[3].left, 0.001f)
        assertEquals(b[0].bottom + 10f, b[2].top, 0.001f)
        assertEquals(b[1].bottom + 10f, b[3].top, 0.001f)
        assertTrue(b[0].right <= b[2].right + 0.001f && b[2].left == 0f)
    }

    @Test fun multiRowLayoutGrowsToFitMinimumHeights() {
        val stacked = layoutPaneGrid(listOf(WorkbenchTab.CHAT, WorkbenchTab.TERMINAL), true, false, 0.5f, 0.5f, 800f, 400f)
        assertEquals(300f + 220f + 10f, stacked.contentHeight, 0.001f)
        assertEquals(300f, stacked.boxes[0].height, 0.001f)
        assertEquals(220f, stacked.boxes[1].height, 0.001f)
        assertEquals(570f, paneGridMinHeight(listOf(WorkbenchTab.CHAT, WorkbenchTab.CODE), stacked = true), 0.001f)
        // 会话在下排时同样优先保证会话 300 的高度。
        val fourBottomChat = layoutPaneGrid(
            listOf(WorkbenchTab.CODE, WorkbenchTab.BROWSER, WorkbenchTab.CHAT, WorkbenchTab.OFFICE),
            false, false, 0.5f, 0.5f, 1200f, 500f,
        )
        assertEquals(300f + 260f + 10f, fourBottomChat.contentHeight, 0.001f)
        assertEquals(260f, fourBottomChat.boxes[0].height, 0.001f)
        assertEquals(300f, fourBottomChat.boxes[2].height, 0.001f)
        // 两窗并排没有竖向分割，内容高度始终等于视口高度。
        val singleRow = layoutPaneGrid(listOf(WorkbenchTab.CHAT, WorkbenchTab.CODE), false, false, 0.5f, 0.5f, 1000f, 400f)
        assertEquals(400f, singleRow.contentHeight, 0.001f)
        assertEquals(0f, paneGridMinHeight(listOf(WorkbenchTab.CHAT), stacked = false), 0f)
    }
}
