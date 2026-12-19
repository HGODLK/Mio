package com.deskone.state

import com.deskone.dsh.childRelayText
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ChildMessagesTest {
    private val a = ChildTarget("thread", "child")
    private val b = ChildTarget("other", "child")

    @Test fun pendingSendAndDraftStayWithTheirOwnTarget() = runBlocking {
        val reply = CompletableDeferred<String>()
        val controller = ChildMessages(this) { thread, agent, text ->
            assertEquals(a, ChildTarget(thread, agent))
            assertEquals("你好", text)
            reply.await()
        }
        controller.edit(a, "你好")
        controller.edit(b, "其他")
        assertTrue(controller.send(a))
        controller.edit(a, "补充")
        assertFalse(controller.send(a))
        reply.complete("submitted")
        yield()
        val box = controller.state.value.getValue(a)
        assertEquals(ChildDelivery.SUBMITTED, box.posts.single().status)
        assertEquals("补充", box.draft)
        assertEquals("其他", controller.state.value.getValue(b).draft)
    }

    @Test fun receiptRequiresTargetTextAndMessageId() = runBlocking {
        val controller = ChildMessages(this) { _, _, _ -> "submitted" }
        controller.edit(a, "检查")
        controller.send(a)
        yield()
        fun event(status: String, id: String = "m") = JSONObject().put("type", "agent.message")
            .put("message", JSONObject().put("messageId", id).put("state", status)
                .put("to", "child").put("text", "检查"))
        controller.observe(a.thread, listOf(event("issued"), event("delivered", "wrong")))
        controller.observe(b.thread, listOf(event("delivered")))
        assertEquals(ChildDelivery.SUBMITTED, controller.state.value.getValue(a).posts.single().status)
        controller.observe(a.thread, listOf(event("delivered")))
        assertEquals(ChildDelivery.DELIVERED, controller.state.value.getValue(a).posts.single().status)
    }

    @Test fun failureRestoresDraftAndLateReplyCannotReviveClearedThread() = runBlocking {
        val controller = ChildMessages(this) { _, _, _ -> error("失败") }
        controller.edit(a, "重试")
        controller.send(a)
        yield()
        assertEquals("重试", controller.state.value.getValue(a).draft)
        controller.send(a)
        controller.clear(a.thread)
        yield()
        assertTrue(controller.state.value.isEmpty())
    }

    @Test fun transportTimeoutCannotClaimFailureOrDelivery() = runBlocking {
        val controller = ChildMessages(this) { _, _, _ -> throw com.deskone.dsh.DshTransportException("timeout") }
        controller.edit(a, "查询")
        controller.send(a)
        yield()
        val box = controller.state.value.getValue(a)
        assertEquals(ChildDelivery.UNKNOWN, box.posts.single().status)
        assertTrue(box.draft.isEmpty())
    }

    @Test fun onlyValidEnvelopesAreStripped() {
        val content = "第一行\n第二行 🙂"
        val raw = "<!-- deskone:subagent-send:v1 -->${content.length}\nagent\n[DeskOne 子代理定向消息] 正文\n$content"
        assertEquals(content, childRelayText(raw))
        assertNull(childRelayText(raw + "x"))
        assertNull(childRelayText(content))
    }
}
