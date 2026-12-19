package com.deskone.ui.chat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 入场记忆的纯逻辑测试：同一稳定 key 只入场一次，流式增量不重播；历史消息登记过的单元不重播；
 * 不同会话 / 消息之间互不串状态。
 */
class ChatAnimationMemoryTest {

    @Test fun unitIsNewOnlyAtFirstClaim() {
        val thread = "anim-unit-first"
        val message = "turn-1"
        assertTrue(ChatAnimationMemory.claimUnit(thread, message, "tools:c1"))
        // 同一块（同一 key）再次查询不再算新：流式增量与重组不重播入场
        assertFalse(ChatAnimationMemory.claimUnit(thread, message, "tools:c1"))
        // 同一消息里之后追加的新块仍是首次，正常入场
        assertTrue(ChatAnimationMemory.claimUnit(thread, message, "tools:c2"))
        assertTrue(ChatAnimationMemory.claimUnit(thread, message, "stage:r:1#header"))
    }

    @Test fun primedHistoricalUnitsDoNotAnimateButLaterUnitsDo() {
        val thread = "anim-unit-prime"
        val message = "turn-2"
        val historical = listOf("stage:r:1#header", "r:1", "tools:c1", "t:1")
        ChatAnimationMemory.primeUnits(thread, message, historical)
        historical.forEach { key ->
            assertFalse("历史单元 $key 不应重播入场", ChatAnimationMemory.claimUnit(thread, message, key))
        }
        // 历史消息之后流式追加的新块没有登记过，仍然首次入场且只入场一次
        assertTrue(ChatAnimationMemory.claimUnit(thread, message, "r:2"))
        assertFalse(ChatAnimationMemory.claimUnit(thread, message, "r:2"))
        assertTrue(ChatAnimationMemory.claimUnit(thread, message, "stage:r:2#header"))
    }

    @Test fun unitsAreIsolatedByThreadAndMessage() {
        val key = "tools:c1"
        assertTrue(ChatAnimationMemory.claimUnit("anim-iso-a", "turn-1", key))
        assertTrue(ChatAnimationMemory.claimUnit("anim-iso-a", "turn-2", key))
        assertTrue(ChatAnimationMemory.claimUnit("anim-iso-b", "turn-1", key))
        assertFalse(ChatAnimationMemory.claimUnit("anim-iso-a", "turn-1", key))
        // 某个消息的登记不会影响另一个消息
        ChatAnimationMemory.primeUnits("anim-iso-a", "turn-3", listOf(key))
        assertFalse(ChatAnimationMemory.claimUnit("anim-iso-a", "turn-3", key))
        assertTrue(ChatAnimationMemory.claimUnit("anim-iso-a", "turn-4", key))
    }

    @Test fun messageLevelMemoryKeepsExistingSemantics() {
        val thread = "anim-message-level"
        assertTrue(ChatAnimationMemory.prime(thread, listOf("turn-old")))
        assertFalse(ChatAnimationMemory.isNew(thread, "turn-old"))
        // 之后新追加的消息第一次查询为 true 并登记，再次查询为 false
        assertTrue(ChatAnimationMemory.isNew(thread, "turn-new"))
        assertFalse(ChatAnimationMemory.isNew(thread, "turn-new"))
    }
}
