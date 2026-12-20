package com.mio.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 对话动效节奏的纯逻辑测试：入场时长落在 MusicOne 节奏区间，新元素从下方淡入，到位后归零。
 */
class ChatMotionTest {

    @Test fun entranceAndExitDurationsStayInMusicOneRange() {
        // 入场 220–280ms；退出 / 状态切换淡出 160–200ms
        assertTrue(ChatEntranceMillis in 220..280)
        assertTrue(ChatRevealEnterMillis in 220..280)
        assertTrue(ChatRevealExitMillis in 160..200)
        assertTrue(ChatStateFadeMillis in 160..200)
    }

    @Test fun 所有新块短距离上移并按进度落位() {
        assertEquals(12f, chatEntranceOffsetPx(12f, 0f), .001f)
        assertEquals(6f, chatEntranceOffsetPx(12f, .5f), .001f)
        assertEquals(0f, chatEntranceOffsetPx(12f, 1f), .001f)
    }
}
