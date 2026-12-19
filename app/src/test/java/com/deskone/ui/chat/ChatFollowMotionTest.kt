package com.deskone.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 流式连续追底弹簧的纯逻辑测试：
 * - 各刷新率下都能收敛到真实底部距离，单帧不越过目标；
 * - 新内容把目标推远时承接上一帧速度，而不是从零重新起步；
 * - 持续增长期间不丢距离，停止增长后收敛；到达底部/目标为 0 时速度清零。
 */
class ChatFollowMotionTest {

    private val frame60 = 1_000_000_000L / 60L

    @Test fun finishedOrEmptyGapNeverScrollsAndResetsVelocity() {
        val motion = ChatFollowMotion()
        assertEquals(0f, motion.advance(0f, frame60), 0.0001f)
        assertEquals(0f, motion.velocity, 0.0001f)

        // 先跑出一帧正速度，再让目标归零（已贴底 / 内容变短无需追）：必须停在零速。
        val first = motion.advance(100f, frame60)
        assertTrue(first > 0f)
        assertTrue(motion.velocity > 0f)
        assertEquals(0f, motion.advance(0f, frame60), 0.0001f)
        assertEquals(0f, motion.velocity, 0.0001f)

        // 零时长 / 负时长不推进，也不产生速度。
        assertEquals(0f, motion.advance(100f, 0L), 0.0001f)
        assertEquals(0f, motion.advance(100f, -1L), 0.0001f)
        assertEquals(0f, motion.velocity, 0.0001f)

        // 剩余距离小于收敛阈值时直接到位，不会越过目标。
        val tiny = ChatFollowMotion().advance(ChatFollowVisibilityThresholdPx / 2f, frame60)
        assertTrue(tiny in 0f..(ChatFollowVisibilityThresholdPx / 2f))
    }

    @Test fun criticalSpringConvergesAtEverySupportedRefreshRate() {
        listOf(30, 60, 90, 120).forEach { hz ->
            val motion = ChatFollowMotion()
            val frameNanos = 1_000_000_000L / hz
            var remaining = 600f
            var moved = 0f
            var frames = 0
            while (remaining > 0f && frames < hz * 2) {
                val delta = motion.advance(remaining, frameNanos)
                assertTrue("第 $frames 帧位移不能为负", delta >= 0f)
                assertTrue("第 $frames 帧位移不能超过剩余距离", delta <= remaining + 0.0001f)
                remaining -= delta
                moved += delta
                frames++
            }
            assertEquals("${hz}Hz 应移动到真实底部", 600f, moved, 1f)
            assertTrue("${hz}Hz 应在两秒内收敛", remaining < 1f)
        }
    }

    @Test fun updatedTargetKeepsVelocityInsteadOfRestarting() {
        val motion = ChatFollowMotion()
        val firstMove = motion.advance(600f, frame60)
        val remaining = 600f - firstMove
        val carriedVelocity = motion.velocity
        assertTrue("首帧后应已有向下的速度", carriedVelocity > 0f)

        // 流式新增内容把目标一下子推远：沿用刚才的速度，第一帧应比重新从零起步走得更远。
        val extendedTarget = remaining + 800f
        val continuedMove = motion.advance(extendedTarget, frame60)
        val freshMove = ChatFollowMotion().advance(extendedTarget, frame60)
        assertTrue("目标变远时应承接当前速度", continuedMove > freshMove)
        assertTrue("单帧仍不能越过当前目标", continuedMove <= extendedTarget + 0.0001f)
        assertTrue("没有到达底部前速度不应被清零", motion.velocity > 0f)
    }

    @Test fun growingStreamingTailIsCaughtUpAndThenConverges() {
        val motion = ChatFollowMotion()
        var gap = 300f
        var moved = 0f
        var injected = 0f
        for (frame in 0 until 150) {
            // 约每 100ms 新增一小段内容，持续约 1.9 秒；之后停止增长，留 0.6 秒收敛。
            if (frame % 6 == 0 && frame < 120) {
                gap += 20f
                injected += 20f
            }
            val delta = motion.advance(gap, frame60)
            assertTrue("追底位移必须单调非负", delta >= 0f)
            assertTrue("不能滚过真实底部", delta <= gap + 0.0001f)
            gap -= delta
            moved += delta
        }
        assertEquals("持续增长期间累计移动应等于初始距离 + 新增内容", 300f + injected, moved, 2f)
        assertTrue("停止增长后应回到真实底部附近", gap < 2f)
    }
}
