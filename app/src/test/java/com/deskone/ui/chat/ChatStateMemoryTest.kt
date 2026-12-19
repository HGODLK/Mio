package com.deskone.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 会话切换需要保留的轻量 UI 记忆：滚动位置与未发送草稿按会话隔离、可被最新值覆盖且互不串会话语义；
 * 阶段折叠展开记忆由 ChatStageFoldMemoryTest 覆盖，这里一并确认三者不依赖 Compose 运行时。
 */
class ChatStateMemoryTest {

    @Test fun scrollMemoryIsIsolatedAndKeepsAnchorOffsetAndFollow() {
        val threadA = "mem-scroll-a"
        val threadB = "mem-scroll-b"
        assertNull(ChatScrollMemory.get(threadA))

        ChatScrollMemory.save(threadA, "m:q1", 4, 37, follow = false)
        ChatScrollMemory.save(threadB, "m:q2", 0, 0, follow = true)
        assertEquals(ChatScrollMemory.Saved("m:q1", 4, 37, false), ChatScrollMemory.get(threadA))
        assertEquals(ChatScrollMemory.Saved("m:q2", 0, 0, true), ChatScrollMemory.get(threadB))

        // 再次保存覆盖旧值（切走前的最新位置与跟随状态）
        ChatScrollMemory.save(threadA, "m:q1#t1", 9, 12, follow = true)
        assertEquals("m:q1#t1", ChatScrollMemory.get(threadA)?.key)
        assertEquals(9, ChatScrollMemory.get(threadA)?.index)
        assertEquals(12, ChatScrollMemory.get(threadA)?.offset)
        assertTrue(ChatScrollMemory.get(threadA)?.follow == true)
        // 其他会话不受影响
        assertEquals("m:q2", ChatScrollMemory.get(threadB)?.key)
        assertEquals(true, ChatScrollMemory.get(threadB)?.follow)
    }

    @Test fun draftMemoryIsIsolatedAndEmptyClearsOnlyThatThread() {
        val threadA = "mem-draft-a"
        val threadB = "mem-draft-b"
        assertEquals("", ChatDraftMemory.get(threadA))

        ChatDraftMemory.put(threadA, "第一句草稿")
        ChatDraftMemory.put(threadB, "另一个会话")
        assertEquals("第一句草稿", ChatDraftMemory.get(threadA))
        assertEquals("另一个会话", ChatDraftMemory.get(threadB))

        // 清空某个会话的草稿不影响其他会话
        ChatDraftMemory.put(threadA, "")
        assertEquals("", ChatDraftMemory.get(threadA))
        assertEquals("另一个会话", ChatDraftMemory.get(threadB))
        // 再次写入后仍按会话隔离读取
        ChatDraftMemory.put(threadA, "重新输入")
        assertEquals("重新输入", ChatDraftMemory.get(threadA))
    }
}