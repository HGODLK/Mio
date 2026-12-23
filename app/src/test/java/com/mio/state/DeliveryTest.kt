package com.mio.state

import com.mio.core.model.*
import com.mio.notification.ReplyDraft
import com.mio.notification.ReplyDrafts
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DeliveryTest {
    @get:Rule val folder = TemporaryFolder()
    private fun thread(state: SendState?) = ChatThread("t", "p", "标题", messages = listOfNotNull(
        state?.let { ChatMessage("u:x", MessageRole.USER, "你好", clientMessageId = "x", sendState = it) }))

    @Test fun 入队不算已发送() {
        val queue = listOf(WaitingInput("你好", emptyList(), "x"))
        assertEquals(Delivery.QUEUED, deliveryOf(thread(null), queue, "x"))
        assertEquals(Delivery.SENDING, deliveryOf(thread(SendState.SENDING), queue, "x"))
        assertEquals(Delivery.SENT, deliveryOf(thread(SendState.ACCEPTED), emptyList(), "x"))
        assertEquals(Delivery.FAILED, deliveryOf(thread(SendState.FAILED), emptyList(), "x"))
        assertEquals(Delivery.UNKNOWN, deliveryOf(thread(SendState.UNKNOWN), emptyList(), "x"))
        assertNull(deliveryOf(thread(null), emptyList(), "x"))
    }

    @Test fun 进程重建后未确认的回复仍可找回() {
        val file = File(folder.root, "reply.json")
        ReplyDrafts(file).apply {
            track(ReplyDraft("1", "t", "继续", "x"))
            assertTrue(visible.value.isEmpty())
        }
        val restored = ReplyDrafts(file)
        assertEquals("继续", restored.visible.value.single().text)
        restored.reconcile(listOf(thread(null)))
        assertEquals(1, restored.visible.value.size)
        restored.reconcile(listOf(thread(SendState.UNKNOWN)))
        assertTrue(restored.visible.value.isEmpty())
        assertFalse(file.exists())
    }

    @Test fun 未受理的回复交还给用户() {
        val drafts = ReplyDrafts(File(folder.root, "reply.json"))
        drafts.track(ReplyDraft("1", "t", "甲"))
        drafts.track(ReplyDraft("2", "t", "乙"))
        drafts.release("1")
        assertEquals(listOf("甲"), drafts.visible.value.map { it.text })
        drafts.remove("2"); drafts.remove("1")
        assertTrue(drafts.visible.value.isEmpty())
    }
}
