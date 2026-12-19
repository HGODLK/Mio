package com.deskone.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 逐阶段折叠记忆测试：状态按“会话 + 消息 + 稳定阶段 id”隔离，互不串阶段；
 * 阶段头 item 被 LazyColumn 回收或切换会话后回来仍能读到同一份选择；“运行中曾展开”一经登记保持为真。
 */
class ChatStageFoldMemoryTest {

    @Test fun overrideIsIsolatedByThreadMessageAndStage() {
        ChatStageFoldMemory.clearThread("fold-t1")
        ChatStageFoldMemory.clearThread("fold-t2")
        assertNull(ChatStageFoldMemory.override("fold-t1", "turn-1", "stage:r:1:0"))

        ChatStageFoldMemory.setOverride("fold-t1", "turn-1", "stage:r:1:0", false)
        assertEquals(false, ChatStageFoldMemory.override("fold-t1", "turn-1", "stage:r:1:0"))
        // 同一消息的另一阶段、同一会话的另一条消息、另一会话的同名阶段都不受影响
        assertNull(ChatStageFoldMemory.override("fold-t1", "turn-1", "stage:r:1:2"))
        assertNull(ChatStageFoldMemory.override("fold-t1", "turn-2", "stage:r:1:0"))
        assertNull(ChatStageFoldMemory.override("fold-t2", "turn-1", "stage:r:1:0"))

        ChatStageFoldMemory.setOverride("fold-t1", "turn-1", "stage:r:1:2", true)
        assertEquals(false, ChatStageFoldMemory.override("fold-t1", "turn-1", "stage:r:1:0"))
        assertEquals(true, ChatStageFoldMemory.override("fold-t1", "turn-1", "stage:r:1:2"))
        // 后一阶段的展开不会把前一阶段串成展开
        ChatStageFoldMemory.setOverride("fold-t1", "turn-1", "stage:r:1:0", true)
        ChatStageFoldMemory.setOverride("fold-t1", "turn-1", "stage:r:1:2", false)
        assertEquals(true, ChatStageFoldMemory.override("fold-t1", "turn-1", "stage:r:1:0"))
        assertEquals(false, ChatStageFoldMemory.override("fold-t1", "turn-1", "stage:r:1:2"))
    }

    @Test fun everLiveIsIsolatedAndSticky() {
        ChatStageFoldMemory.clearThread("ever-t1")
        ChatStageFoldMemory.clearThread("ever-t2")
        assertFalse(ChatStageFoldMemory.everLive("ever-t1", "turn-1", "stage:r:1:0"))

        ChatStageFoldMemory.markLive("ever-t1", "turn-1", "stage:r:1:0")
        assertTrue(ChatStageFoldMemory.everLive("ever-t1", "turn-1", "stage:r:1:0"))
        // 重复登记保持为真；其它阶段 / 消息 / 会话不受影响
        ChatStageFoldMemory.markLive("ever-t1", "turn-1", "stage:r:1:0")
        assertTrue(ChatStageFoldMemory.everLive("ever-t1", "turn-1", "stage:r:1:0"))
        assertFalse(ChatStageFoldMemory.everLive("ever-t1", "turn-1", "stage:r:1:2"))
        assertFalse(ChatStageFoldMemory.everLive("ever-t1", "turn-2", "stage:r:1:0"))
        assertFalse(ChatStageFoldMemory.everLive("ever-t2", "turn-1", "stage:r:1:0"))
        // 登记 everLive 不会伪造用户手动选择（用户没点过时 override 仍是 null，默认规则可自由起作用）
        assertNull(ChatStageFoldMemory.override("ever-t1", "turn-1", "stage:r:1:0"))
    }

    @Test fun overrideAndEverLiveStayIndependentPerStage() {
        ChatStageFoldMemory.clearThread("mix-t1")
        // 阶段一：曾运行展开后被用户手动收起；阶段二：用户手动展开但没运行过
        ChatStageFoldMemory.markLive("mix-t1", "turn-1", "stage:r:1:0")
        ChatStageFoldMemory.setOverride("mix-t1", "turn-1", "stage:r:1:0", false)
        ChatStageFoldMemory.setOverride("mix-t1", "turn-1", "stage:r:1:2", true)
        assertTrue(ChatStageFoldMemory.everLive("mix-t1", "turn-1", "stage:r:1:0"))
        assertEquals(false, ChatStageFoldMemory.override("mix-t1", "turn-1", "stage:r:1:0"))
        assertEquals(true, ChatStageFoldMemory.override("mix-t1", "turn-1", "stage:r:1:2"))
        assertFalse(ChatStageFoldMemory.everLive("mix-t1", "turn-1", "stage:r:1:2"))
    }

    @Test fun clearThreadDropsOnlyThatThreadsMemory() {
        ChatStageFoldMemory.setOverride("clear-a", "turn-1", "stage:r:1:0", false)
        ChatStageFoldMemory.markLive("clear-a", "turn-1", "stage:r:1:0")
        ChatStageFoldMemory.setOverride("clear-b", "turn-1", "stage:r:1:0", true)
        ChatStageFoldMemory.markLive("clear-b", "turn-1", "stage:r:1:0")
        // 前缀相同的另一个会话 id 不能被误清（以分隔符 \u0000 收尾匹配）
        ChatStageFoldMemory.setOverride("clear-ab", "turn-1", "stage:r:1:0", false)

        ChatStageFoldMemory.clearThread("clear-a")
        assertNull(ChatStageFoldMemory.override("clear-a", "turn-1", "stage:r:1:0"))
        assertFalse(ChatStageFoldMemory.everLive("clear-a", "turn-1", "stage:r:1:0"))
        assertEquals(true, ChatStageFoldMemory.override("clear-b", "turn-1", "stage:r:1:0"))
        assertTrue(ChatStageFoldMemory.everLive("clear-b", "turn-1", "stage:r:1:0"))
        assertEquals(false, ChatStageFoldMemory.override("clear-ab", "turn-1", "stage:r:1:0"))
    }

    @Test fun userToggleRevisionOnlyCountsRealUserFoldChanges() {
        val threadId = "toggle-rev-thread"
        val messageId = "rev-turn-1"
        val messageOther = "rev-turn-2"
        val stageId = "stage:r:1:0"
        val stageOther = "stage:r:1:2"
        ChatStageFoldMemory.clearThread(threadId)
        val start = ChatStageFoldMemory.userToggleRevision.value

        // 运行中自动登记 everLive 不是用户手动折叠：不递增 userToggleRevision（不触发折叠保护窗口）
        ChatStageFoldMemory.markLive(threadId, messageId, stageId)
        assertEquals(start, ChatStageFoldMemory.userToggleRevision.value)

        // 用户手动收起：userToggleRevision +1（同时 revision 递增以重建 item）
        val revisionBeforeToggle = ChatStageFoldMemory.revision.value
        ChatStageFoldMemory.setOverride(threadId, messageId, stageId, false)
        assertEquals(start + 1, ChatStageFoldMemory.userToggleRevision.value)
        assertEquals(revisionBeforeToggle + 1, ChatStageFoldMemory.revision.value)

        // 重复设置同一个值：选择没有变化，两个计数都不再递增（不会重放保护窗口）
        ChatStageFoldMemory.setOverride(threadId, messageId, stageId, false)
        assertEquals(start + 1, ChatStageFoldMemory.userToggleRevision.value)
        assertEquals(revisionBeforeToggle + 1, ChatStageFoldMemory.revision.value)

        // 用户手动展开：+1
        ChatStageFoldMemory.setOverride(threadId, messageId, stageId, true)
        assertEquals(start + 2, ChatStageFoldMemory.userToggleRevision.value)

        // 其它阶段 / 其它消息的折叠也各自计数
        ChatStageFoldMemory.setOverride(threadId, messageId, stageOther, true)
        ChatStageFoldMemory.setOverride(threadId, messageOther, stageId, false)
        assertEquals(start + 4, ChatStageFoldMemory.userToggleRevision.value)

        // 清理记忆只重建 item，不算用户折叠：不递增 userToggleRevision
        ChatStageFoldMemory.clearThread(threadId)
        assertEquals(start + 4, ChatStageFoldMemory.userToggleRevision.value)

        // 清理后重新登记 everLive：只影响 revision（item 重建），不影响 userToggleRevision
        val revisionBeforeLive = ChatStageFoldMemory.revision.value
        ChatStageFoldMemory.markLive(threadId, messageId, stageId)
        assertEquals(revisionBeforeLive + 1, ChatStageFoldMemory.revision.value)
        assertEquals(start + 4, ChatStageFoldMemory.userToggleRevision.value)
        // 重复登记不递增
        ChatStageFoldMemory.markLive(threadId, messageId, stageId)
        assertEquals(revisionBeforeLive + 1, ChatStageFoldMemory.revision.value)
        assertEquals(start + 4, ChatStageFoldMemory.userToggleRevision.value)
        ChatStageFoldMemory.clearThread(threadId)
    }
}
