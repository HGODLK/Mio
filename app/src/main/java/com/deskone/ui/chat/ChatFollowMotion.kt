package com.deskone.ui.chat

import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.TargetBasedAnimation
import androidx.compose.animation.core.VectorConverter
import com.deskone.motion.deskSpring

/** 流式追底弹簧刚度：临界阻尼、不回弹，节奏参考 MusicOne Mio 的追底弹簧。 */
internal const val ChatFollowStiffness: Float = 240f

/** 追底收敛阈值（像素）：剩余距离小于该值时直接到位，避免最后一两像素反复请求帧。 */
internal const val ChatFollowVisibilityThresholdPx: Float = 0.5f

/**
 * 连续追底的逐帧步进器。
 *
 * 每帧都被传入“此刻真实的底部距离”作为目标，并从上一帧速度继续运动；流式输出把目标继续推远时不会重新从零起步。
 * 与按 token 触发一次滚动不同，整个追底过程是一条连续的临界阻尼弹簧。
 */
internal class ChatFollowMotion(
    private val spec: FiniteAnimationSpec<Float> =
        deskSpring(ChatFollowStiffness, ChatFollowVisibilityThresholdPx),
) {
    /** 当前向下的滚动速度（像素/秒）；到达底部或目标为 0 时清零。 */
    var velocity: Float = 0f
        private set

    /**
     * 向当前目标推进 [deltaNanos]，返回本帧应滚动的像素（0..remainingPx）。
     * 目标变远时沿用 [velocity]；只剩不到一个阈值或本帧已经到位时直接回到目标并停在零速。
     */
    fun advance(remainingPx: Float, deltaNanos: Long): Float {
        if (remainingPx <= 0f) {
            velocity = 0f
            return 0f
        }
        if (deltaNanos <= 0L) return 0f
        val motion = TargetBasedAnimation(
            animationSpec = spec,
            typeConverter = Float.VectorConverter,
            initialValue = 0f,
            targetValue = remainingPx,
            initialVelocityVector = AnimationVector1D(velocity),
        )
        val delta = motion.getValueFromNanos(deltaNanos).coerceIn(0f, remainingPx)
        velocity = if (delta >= remainingPx) {
            0f
        } else {
            motion.getVelocityVectorFromNanos(deltaNanos).value.coerceAtLeast(0f)
        }
        return delta
    }

    /** 丢弃速度，下一次追底从静止开始。 */
    fun reset() {
        velocity = 0f
    }
}