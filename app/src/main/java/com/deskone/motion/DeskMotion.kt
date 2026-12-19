package com.deskone.motion

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.ui.MotionDurationScale

/** 设置页导航、页面切换与常规界面转场统一使用的唯一缓动曲线。 */
val DeskEase: CubicBezierEasing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

/** 常规界面转场。 */
fun <T> deskTween(responseMillis: Int = 320, delayMillis: Int = 0): FiniteAnimationSpec<T> =
    tween(responseMillis, delayMillis.coerceAtLeast(0), DeskEase)

/** 拖拽吸附、侧栏、折叠与追底统一使用临界阻尼弹簧，可中断并继承当前位置和速度。 */
fun <T> deskSpring(stiffness: Float = 260f, visibilityThreshold: T? = null): SpringSpec<T> =
    spring(dampingRatio = 1f, stiffness = stiffness, visibilityThreshold = visibilityThreshold)

/** 应用内动画固定 1x，不改系统动画设置。 */
object DeskMotionDurationScale : MotionDurationScale {
    override val scaleFactor: Float = 1f
}
