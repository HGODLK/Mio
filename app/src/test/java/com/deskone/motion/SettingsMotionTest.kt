package com.deskone.motion

import androidx.compose.animation.core.CubicBezierEasing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/** 第十一章：设置左侧导航参数、统一缓动、主分类上下切换与二级页左右切换的纯逻辑计划。 */
class SettingsMotionTest {
    @Test fun onlyDetailTransitionsMoveHorizontally() {
        assertEquals(false, SettingsTransitions.vertical(VerticalPageDirection.UP).horizontal)
        assertEquals(true, SettingsTransitions.horizontal(true).horizontal)
        assertEquals(true, SettingsTransitions.horizontal(false).horizontal)
    }

    @Test fun navMetricsMatchSpec() {
        assertEquals(44f, SettingsMotion.NavItemHeight.value, 0f)
        assertEquals(4f, SettingsMotion.NavItemSpacing.value, 0f)
        assertEquals(12f, SettingsMotion.NavContentPadding.value, 0f)
        assertEquals(12f, SettingsMotion.NavIndicatorRadius.value, 0f)
        assertEquals(18f, SettingsMotion.NavIconSize.value, 0f)
        assertEquals(12f, SettingsMotion.NavIconSpacing.value, 0f)
        assertEquals(14f, SettingsMotion.NavLabelSize.value, 0f)
        assertEquals(240, SettingsMotion.NAV_INDICATOR_MILLIS)
        assertEquals(140, SettingsMotion.NAV_COLOR_MILLIS)
        assertEquals(110, SettingsMotion.NAV_HOVER_IN_MILLIS)
        assertEquals(150, SettingsMotion.NAV_HOVER_OUT_MILLIS)
    }

    @Test fun navIndicatorOffsetFollowsSelectedIndexY() {
        assertEquals(0f, SettingsMotion.navIndicatorOffset(0).value, 0f)
        assertEquals(48f, SettingsMotion.navIndicatorOffset(1).value, 0f)
        assertEquals(96f, SettingsMotion.navIndicatorOffset(2).value, 0f)
        // 负下标防御性归零，避免异常输入把选中块推离列表。
        assertEquals(0f, SettingsMotion.navIndicatorOffset(-1).value, 0f)
    }

    @Test fun singleEasingCurveIsSharedAcrossApp() {
        val expected = CubicBezierEasing(0.2f, 0f, 0f, 1f)
        assertSame(DeskEase, SettingsMotion.Easing)
        for (step in 0..20) {
            val t = step / 20f
            assertEquals("t=$t", expected.transform(t), DeskEase.transform(t), 1e-6f)
        }
    }

    @Test fun mainSectionDownMovesOldPageUpAndBringsNewPageFromBelow() {
        val plan = SettingsTransitions.plan(SettingsPageRef(0), SettingsPageRef(1))!!
        assertEquals(24f, plan.enteringOffsetDp, 0f)
        assertEquals(0f, plan.enteringAlpha, 0f)
        assertEquals(240, plan.enteringDurationMillis)
        assertEquals(40, plan.enteringDelayMillis)
        assertEquals(-16f, plan.exitingOffsetDp, 0f)
        assertEquals(0f, plan.exitingAlpha, 0f)
        assertEquals(150, plan.exitingDurationMillis)
        assertEquals(0, plan.exitingDelayMillis)
    }

    @Test fun mainSectionUpMovesOldPageDownAndBringsNewPageFromAbove() {
        val plan = SettingsTransitions.plan(SettingsPageRef(2), SettingsPageRef(0))!!
        assertEquals(-24f, plan.enteringOffsetDp, 0f)
        assertEquals(0f, plan.enteringAlpha, 0f)
        assertEquals(240, plan.enteringDurationMillis)
        assertEquals(40, plan.enteringDelayMillis)
        assertEquals(16f, plan.exitingOffsetDp, 0f)
        assertEquals(0f, plan.exitingAlpha, 0f)
        assertEquals(150, plan.exitingDurationMillis)
    }

    @Test fun everyAdjacentMainSectionStepUsesVerticalDirectionByOrder() {
        listOf(0 to 1, 1 to 2).forEach { (from, to) ->
            val plan = SettingsTransitions.plan(SettingsPageRef(from), SettingsPageRef(to))!!
            assertEquals(24f, plan.enteringOffsetDp, 0f)
            assertEquals(-16f, plan.exitingOffsetDp, 0f)
        }
        listOf(1 to 0, 2 to 1).forEach { (from, to) ->
            val plan = SettingsTransitions.plan(SettingsPageRef(from), SettingsPageRef(to))!!
            assertEquals(-24f, plan.enteringOffsetDp, 0f)
            assertEquals(16f, plan.exitingOffsetDp, 0f)
        }
    }

    @Test fun detailForwardSlidesLeftAndBackSlidesRightAt28dp240ms() {
        val forward = SettingsTransitions.plan(SettingsPageRef(1), SettingsPageRef(1, "providers"))!!
        assertEquals(28f, forward.enteringOffsetDp, 0f)
        assertEquals(-28f, forward.exitingOffsetDp, 0f)
        assertEquals(240, forward.enteringDurationMillis)
        assertEquals(240, forward.exitingDurationMillis)
        assertEquals(0, forward.enteringDelayMillis)

        val back = SettingsTransitions.plan(SettingsPageRef(1, "providers"), SettingsPageRef(1))!!
        assertEquals(-28f, back.enteringOffsetDp, 0f)
        assertEquals(28f, back.exitingOffsetDp, 0f)
        assertEquals(240, back.enteringDurationMillis)
        assertEquals(240, back.exitingDurationMillis)
    }

    @Test fun mainCategoryNavigationFromDetailIsStillVerticalBetweenCategories() {
        val down = SettingsTransitions.plan(SettingsPageRef(1, "providers"), SettingsPageRef(2))!!
        assertEquals(24f, down.enteringOffsetDp, 0f)
        assertEquals(-16f, down.exitingOffsetDp, 0f)
        assertEquals(240, down.enteringDurationMillis)
        assertEquals(150, down.exitingDurationMillis)

        val up = SettingsTransitions.plan(SettingsPageRef(1, "providers"), SettingsPageRef(0))!!
        assertEquals(-24f, up.enteringOffsetDp, 0f)
        assertEquals(16f, up.exitingOffsetDp, 0f)
    }

    @Test fun detailPagesAndMissingTargetsAreHandled() {
        assertNull(SettingsTransitions.plan(SettingsPageRef(0), SettingsPageRef(0)))
        assertNull(SettingsTransitions.plan(SettingsPageRef(1, "providers"), SettingsPageRef(1, "providers")))
        // 二级页直达另一主分类的二级页（深链）按主分类顺序走上下动画。
        val deepLink = SettingsTransitions.plan(SettingsPageRef(0), SettingsPageRef(1, "runtime"))!!
        assertEquals(24f, deepLink.enteringOffsetDp, 0f)
        assertEquals(-16f, deepLink.exitingOffsetDp, 0f)
        // 同一主分类内二级页互换不在交互路径中，保持左右方向且不缩放（位移始终 ≤ 28dp）。
        val swap = SettingsTransitions.plan(SettingsPageRef(1, "providers"), SettingsPageRef(1, "runtime"))!!
        assertEquals(28f, swap.enteringOffsetDp, 0f)
        assertEquals(-28f, swap.exitingOffsetDp, 0f)
    }

    @Test fun horizontalPlanMatchesDeskPageConstants() {
        val plan = SettingsTransitions.horizontal(forward = true)
        assertEquals(SettingsMotion.DetailDistance.value, plan.enteringOffsetDp, 0f)
        assertEquals(-SettingsMotion.DetailDistance.value, plan.exitingOffsetDp, 0f)
        assertEquals(SettingsMotion.DETAIL_MILLIS, plan.enteringDurationMillis)
        assertEquals(SettingsMotion.DETAIL_MILLIS, plan.exitingDurationMillis)
    }
}