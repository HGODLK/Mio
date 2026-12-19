package com.deskone.motion

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 设置页导航与页面切换的纯逻辑参数（不依赖 Compose UI，便于单测）。
 * 所有时长单位为毫秒，位移单位为 dp。
 */
object SettingsMotion {
    /** 与 [DeskEase] 同一条曲线：CubicBezierEasing(0.2f, 0f, 0f, 1f)。 */
    val Easing: CubicBezierEasing get() = DeskEase

    // 左侧导航：项高 44dp、间距 4dp、内边距 12dp、选中背景圆角 12dp、图标 18dp、图标文字间距 12dp、字号 14sp。
    val NavItemHeight: Dp = 44.dp
    val NavItemSpacing: Dp = 4.dp
    val NavContentPadding: Dp = 12.dp
    val NavIndicatorRadius: Dp = 12.dp
    val NavIconSize: Dp = 18.dp
    val NavIconSpacing: Dp = 12.dp
    val NavLabelSize: TextUnit = 14.sp
    const val NAV_INDICATOR_MILLIS: Int = 240
    const val NAV_COLOR_MILLIS: Int = 140
    const val NAV_HOVER_IN_MILLIS: Int = 110
    const val NAV_HOVER_OUT_MILLIS: Int = 150

    /** 选中项下标对应的选中背景顶部偏移：每项占 项高 + 间距，依次为 0、48、96dp。 */
    fun navIndicatorOffset(index: Int): Dp = (NavItemHeight + NavItemSpacing) * index.coerceAtLeast(0).toFloat()

    // 主分类上下切换：旧页退出 150ms，新页延迟 40ms 进入 240ms。
    val MainExitDistance: Dp = 16.dp
    val MainEnterDistance: Dp = 24.dp
    const val MAIN_EXIT_MILLIS: Int = 150
    const val MAIN_ENTER_MILLIS: Int = 240
    const val MAIN_ENTER_DELAY_MILLIS: Int = 40

    // 二级页左右切换：位移 28dp、时长 240ms。
    val DetailDistance: Dp = 28.dp
    const val DETAIL_MILLIS: Int = 240
}

/** 主分类导航由上往下 / 由下往上的切换方向。 */
enum class VerticalPageDirection { DOWN, UP }

/** 设置页定位：主分类下标 + 二级页稳定 key（null 表示主分类主页）。 */
data class SettingsPageRef(
    val sectionIndex: Int,
    val detailKey: String? = null,
) {
    val isDetail: Boolean get() = detailKey != null
}

/**
 * 一次页面切换的动画计划。
 * [enteringOffsetDp] / [enteringAlpha] 是进入页的起始值，结束值恒为 0dp / 1f；
 * [exitingOffsetDp] / [exitingAlpha] 是退出页的目标值。
 * 位移正数表示向下 / 向右，负数表示向上 / 向左。
 */
data class PageMotionPlan(
    val enteringOffsetDp: Float,
    val enteringAlpha: Float,
    val enteringDurationMillis: Int,
    val enteringDelayMillis: Int,
    val exitingOffsetDp: Float,
    val exitingAlpha: Float,
    val exitingDurationMillis: Int,
    val exitingDelayMillis: Int,
    val horizontal: Boolean = false,
)

/** 设置页切换规则：主分类之间上下切换，同一主分类内主页面与二级页之间左右切换。 */
object SettingsTransitions {
    /**
     * 主分类按导航顺序排列。
     * 跨主分类一律按上下方向切换（即使旧页正停在二级页，主分类导航仍切换主分类）；
     * 同一主分类内主页面与二级页之间按左右方向切换。
     */
    fun plan(initial: SettingsPageRef, target: SettingsPageRef): PageMotionPlan? = when {
        initial == target -> null
        initial.sectionIndex != target.sectionIndex ->
            vertical(if (target.sectionIndex > initial.sectionIndex) VerticalPageDirection.DOWN else VerticalPageDirection.UP)
        target.isDetail != initial.isDetail -> horizontal(forward = target.isDetail)
        // 同一主分类内不同二级页之间（当前交互不可达）按前进方向处理。
        else -> horizontal(forward = true)
    }

    /** 主分类上下切换：向下时旧页上移 16dp、新页从下方 24dp 进入；向上时完全相反。 */
    fun vertical(direction: VerticalPageDirection): PageMotionPlan {
        val down = direction == VerticalPageDirection.DOWN
        return PageMotionPlan(
            enteringOffsetDp = if (down) SettingsMotion.MainEnterDistance.value else -SettingsMotion.MainEnterDistance.value,
            enteringAlpha = 0f,
            enteringDurationMillis = SettingsMotion.MAIN_ENTER_MILLIS,
            enteringDelayMillis = SettingsMotion.MAIN_ENTER_DELAY_MILLIS,
            exitingOffsetDp = if (down) -SettingsMotion.MainExitDistance.value else SettingsMotion.MainExitDistance.value,
            exitingAlpha = 0f,
            exitingDurationMillis = SettingsMotion.MAIN_EXIT_MILLIS,
            exitingDelayMillis = 0,
        )
    }

    /** 二级页左右切换：进入子页面右向左（forward=true），返回父页面左向右（forward=false）。 */
    fun horizontal(forward: Boolean): PageMotionPlan {
        val distance = SettingsMotion.DetailDistance.value
        val sign = if (forward) 1f else -1f
        return PageMotionPlan(
            horizontal = true,
            enteringOffsetDp = sign * distance,
            enteringAlpha = 0f,
            enteringDurationMillis = SettingsMotion.DETAIL_MILLIS,
            enteringDelayMillis = 0,
            exitingOffsetDp = -sign * distance,
            exitingAlpha = 0f,
            exitingDurationMillis = SettingsMotion.DETAIL_MILLIS,
            exitingDelayMillis = 0,
        )
    }
}