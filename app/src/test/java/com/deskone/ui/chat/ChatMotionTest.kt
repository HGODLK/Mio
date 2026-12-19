package com.deskone.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 对话动效节奏的纯逻辑测试：入场时长落在 MusicOne 节奏区间，入场位移约 it/5 且长块封顶，到位后归零。
 */
class ChatMotionTest {

    @Test fun entranceAndExitDurationsStayInMusicOneRange() {
        // 入场 220–280ms；退出 / 状态切换淡出 160–200ms
        assertTrue(ChatEntranceMillis in 220..280)
        assertTrue(ChatRevealEnterMillis in 220..280)
        assertTrue(ChatRevealExitMillis in 160..200)
        assertTrue(ChatStateFadeMillis in 160..200)
        assertEquals(0.2f, ChatEntranceRiseFraction, 0.0001f)
    }

    @Test fun entranceOffsetIsOneFifthOfContentHeightUpToCap() {
        // 普通高度的块：位移约为内容高度的 1/5
        assertEquals(16f, chatEntranceOffsetPx(contentHeightPx = 80f, progress = 0f, maxRisePx = 100f), 0.001f)
        assertEquals(6.4f, chatEntranceOffsetPx(contentHeightPx = 32f, progress = 0f, maxRisePx = 100f), 0.001f)
        // 长块封顶到上限，不随内容高度继续拉大
        assertEquals(100f, chatEntranceOffsetPx(contentHeightPx = 900f, progress = 0f, maxRisePx = 100f), 0.001f)
        // 进度推进时位移按剩余比例收回，到位为 0
        assertEquals(8f, chatEntranceOffsetPx(contentHeightPx = 80f, progress = 0.5f, maxRisePx = 100f), 0.001f)
        assertEquals(0f, chatEntranceOffsetPx(contentHeightPx = 80f, progress = 1f, maxRisePx = 100f), 0.001f)
        // 进度越界按 0..1 夹住
        assertEquals(16f, chatEntranceOffsetPx(contentHeightPx = 80f, progress = -1f, maxRisePx = 100f), 0.001f)
        assertEquals(0f, chatEntranceOffsetPx(contentHeightPx = 80f, progress = 2f, maxRisePx = 100f), 0.001f)
        // 零 / 负高度与零上限不产生位移
        assertEquals(0f, chatEntranceOffsetPx(contentHeightPx = 0f, progress = 0f, maxRisePx = 100f), 0.001f)
        assertEquals(0f, chatEntranceOffsetPx(contentHeightPx = -10f, progress = 0f, maxRisePx = 100f), 0.001f)
        assertEquals(0f, chatEntranceOffsetPx(contentHeightPx = 80f, progress = 0f, maxRisePx = 0f), 0.001f)
    }
}
