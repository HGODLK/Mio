package com.deskone.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 对话动效节奏的纯逻辑测试：入场时长落在 MusicOne 节奏区间，新元素从窗口下沿进入，到位后归零。
 */
class ChatMotionTest {

    @Test fun entranceAndExitDurationsStayInMusicOneRange() {
        // 入场 220–280ms；退出 / 状态切换淡出 160–200ms
        assertTrue(ChatEntranceMillis in 220..280)
        assertTrue(ChatRevealEnterMillis in 220..280)
        assertTrue(ChatRevealExitMillis in 160..200)
        assertTrue(ChatStateFadeMillis in 160..200)
    }

    @Test fun 所有新块从窗口底部入场并按进度落位() {
        assertEquals(720f, chatEntranceOffsetPx(800f, 80f, 0f), .001f)
        assertEquals(360f, chatEntranceOffsetPx(800f, 80f, .5f), .001f)
        assertEquals(0f, chatEntranceOffsetPx(800f, 80f, 1f), .001f)
        assertEquals(0f, chatEntranceOffsetPx(800f, 850f, 0f), .001f)
    }
}
