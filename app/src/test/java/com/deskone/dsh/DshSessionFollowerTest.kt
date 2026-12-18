package com.deskone.dsh

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

class DshSessionFollowerTest {
    @Test fun snapshotFirstDedupGapFillAndReopenOnReconnect() = runBlocking {
        val carrier = FollowCarrier()
        val mux = DshMux(carrier, MuxOptions(autoReconnect = true, retryDelay = { delay(1) }), this)
        val pageRequests = CopyOnWriteArrayList<Int>()
        val follower = DshSessionFollower(
            sessionId = "s1",
            mux = mux,
            pageLoader = { throughSeq ->
                pageRequests += throughSeq
                HistoryPage(listOf(logEvent(3, "step/start", JSONObject().put("turn", 0).put("step", 1))), false)
            },
            maxMessages = 50,
        )
        val items = CopyOnWriteArrayList<SessionStreamItem>()
        val job = launch { follower.flow().collect { items += it } }

        val link1 = withTimeout(2_000) { carrier.links.receive() }
        link1.eventsOpen.await()
        link1.ready("client-1")
        val follow1 = withTimeout(2_000) { link1.followOpen.await() }
        val request = follow1.payload.getJSONObject("args").getJSONObject("request")
        assertEquals("session", request.getJSONObject("address").getString("kind"))
        assertEquals("s1", request.getJSONObject("address").getString("sessionId"))
        assertTrue(request.getBoolean("assistantStream"))
        assertEquals(50, request.getInt("maxMessages"))

        link1.emitFollow(follow1.streamId, snapshot(1, listOf(logEvent(1, "turn/start", JSONObject().put("turn", 0)))))
        withTimeout(2_000) { while (items.size < 1) delay(5) }
        assertTrue(items[0] is SessionStreamItem.Snapshot)
        assertEquals(1, (items[0] as SessionStreamItem.Snapshot).snapshot.cursor)

        link1.emitFollow(follow1.streamId, eventFrame(logEvent(2, "assistant/message", JSONObject().put("turn", 0))))
        withTimeout(2_000) { while (items.size < 2) delay(5) }
        // 重复 seq 不应再次产生事件。
        link1.emitFollow(follow1.streamId, eventFrame(logEvent(2, "assistant/message", JSONObject().put("turn", 0))))
        delay(80)
        assertEquals(2, items.size)

        // 缺口 3 由 session/page 补齐，再处理 4。
        link1.emitFollow(follow1.streamId, eventFrame(logEvent(4, "tool/call", JSONObject().put("turn", 0))))
        withTimeout(2_000) { while (items.size < 4) delay(5) }
        assertEquals(listOf(3), pageRequests)
        assertEquals(3, (items[2] as SessionStreamItem.Event).event.seq)
        assertEquals(4, (items[3] as SessionStreamItem.Event).event.seq)

        // 断线后重开 session/follow，以新快照为准。
        link1.drop()
        val link2 = withTimeout(2_000) { carrier.links.receive() }
        link2.eventsOpen.await()
        link2.ready("client-2")
        val follow2 = withTimeout(2_000) { link2.followOpen.await() }
        link2.emitFollow(follow2.streamId, snapshot(10, listOf(logEvent(10, "turn/end", JSONObject().put("turn", 1)))))
        withTimeout(2_000) { while (items.size < 5) delay(5) }
        assertTrue(items.last() is SessionStreamItem.Snapshot)
        assertEquals(10, (items.last() as SessionStreamItem.Snapshot).snapshot.cursor)

        job.cancel()
        mux.close()
    }

    private fun snapshot(cursor: Int, events: List<SessionLogEvent>): JSONObject = JSONObject()
        .put("type", "snapshot")
        .put("header", JSONObject().put("id", "s1").put("version", 4))
        .put("cursor", cursor)
        .put("records", JSONArray().apply { events.forEach { put(JSONObject().put("event", it.raw)) } })
        .put("hasMore", false)
        .put("projections", JSONObject())
        .put("assistantStream", JSONObject().put("revision", 0))

    private fun eventFrame(event: SessionLogEvent): JSONObject = JSONObject()
        .put("type", "event")
        .put("event", event.raw)

    private fun logEvent(seq: Int, type: String, data: JSONObject): SessionLogEvent {
        val raw = JSONObject().put("seq", seq).put("time", seq * 1000L).put("type", type).put("data", data)
        return SessionLogEvent(seq, seq * 1000L, type, data, raw)
    }

    private class FollowCarrier : DshCarrier {
        override val kind = "follow-fake"
        val links = Channel<FollowLink>(Channel.UNLIMITED)
        override suspend fun call(endpoint: String, args: JSONObject, timeoutMs: Long?): RpcResult = RpcResult.Ok(null)
        override suspend fun openLink(options: MuxOptions): DshMuxLink = FollowLink().also { links.trySend(it) }
        override suspend fun close() = Unit
    }

    private class FollowLink : DshMuxLink {
        data class Open(val streamId: String, val endpoint: String, val payload: JSONObject)
        val opens = CopyOnWriteArrayList<Open>()
        val eventsOpen = CompletableDeferred<Open>()
        val followOpen = CompletableDeferred<Open>()
        @Volatile private var frames: ((JSONObject) -> Unit)? = null
        @Volatile private var lost: ((DshException) -> Unit)? = null

        override fun start(onFrame: (JSONObject) -> Unit, onLost: (DshException) -> Unit) {
            frames = onFrame
            lost = onLost
        }

        override fun open(streamId: String, endpoint: String, payload: JSONObject) {
            val opened = Open(streamId, endpoint, payload)
            opens += opened
            if (endpoint == HOST_EVENTS_ENDPOINT) eventsOpen.complete(opened)
            if (endpoint == "session/follow") followOpen.complete(opened)
        }

        override fun sendItem(streamId: String, value: Any?) = Unit
        override fun endUplink(streamId: String) = Unit
        override fun cancel(streamId: String) = Unit
        override fun close(code: Int, reason: String) = Unit

        fun ready(clientId: String) {
            val open = eventsOpen.getCompleted()
            frames?.invoke(JSONObject().put("type", "item").put("streamId", open.streamId)
                .put("value", JSONObject().put("type", "ready").put("clientId", clientId)
                    .put("host", JSONObject().put("home", "/root"))))
        }

        fun emitFollow(streamId: String, value: JSONObject) {
            frames?.invoke(JSONObject().put("type", "item").put("streamId", streamId).put("value", value))
        }

        fun drop() {
            lost?.invoke(DshCarrierLostException("dropped"))
        }
    }
}
