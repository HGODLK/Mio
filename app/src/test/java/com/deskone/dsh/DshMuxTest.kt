package com.deskone.dsh

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.random.Random

class DshMuxTest {
    @Test fun opensEventsFirstAndAcceptsReadyBeforeOtherStreams() = runBlocking {
        val carrier = FakeCarrier()
        val mux = DshMux(carrier, MuxOptions(autoReconnect = false), this)
        val ready = async { mux.ready(2_000) }
        val link = withTimeout(2_000) { carrier.links.receive() }
        val events = withTimeout(2_000) { link.eventsOpen.await() }
        assertEquals(HOST_EVENTS_ENDPOINT, events.endpoint)
        assertEquals(0, events.payload.getJSONObject("args").length())
        link.ready("client-1", "/root")
        val generation = ready.await()
        assertEquals(1, generation.number)
        assertEquals("client-1", generation.clientId)
        assertEquals(DshConnectionState.CONNECTED, mux.state.value)
        mux.close()
    }

    @Test fun readyTimeoutDisconnectsAndDoesNotStayConnected() = runBlocking {
        val carrier = FakeCarrier()
        val mux = DshMux(carrier, MuxOptions(readyTimeoutMs = 40, autoReconnect = false), this)
        val linkJob = async { carrier.links.receive() }
        val failure = runCatching { mux.ready(1_000) }.exceptionOrNull()
        val link = withTimeout(1_000) { linkJob.await() }
        assertTrue(failure is DshTransportException)
        assertTrue(failure!!.message!!.contains("ready"))
        assertTrue(link.closed)
        assertTrue(mux.state.value != DshConnectionState.CONNECTED)
        mux.close()
    }

    @Test fun firstEventsItemMustBeReady() = runBlocking {
        val carrier = FakeCarrier()
        val mux = DshMux(carrier, MuxOptions(autoReconnect = false), this)
        val ready = async { runCatching { mux.ready(1_000) } }
        val link = withTimeout(1_000) { carrier.links.receive() }
        val events = withTimeout(1_000) { link.eventsOpen.await() }
        link.hostEvent(approvalFrame("early"))
        val failure = withTimeout(1_500) { ready.await() }.exceptionOrNull()
        assertTrue(failure is DshCarrierLostException)
        assertTrue(failure!!.message!!.contains("protocol failure"))
        assertTrue(link.closed)
        assertFalse(mux.pendingRequestList.any { it.eventId == "early" })
        mux.close()
    }

    @Test fun reconnectBackoffUsesCapsAndJitterThenRepeatsLastCap() = runBlocking {
        val delays = CopyOnWriteArrayList<Long>()
        val carrier = object : DshCarrier {
            override val kind = "failing"
            override suspend fun call(endpoint: String, args: JSONObject, timeoutMs: Long?) = RpcResult.Ok(null)
            override suspend fun openLink(options: MuxOptions): DshMuxLink = throw DshTransportException("down")
            override suspend fun close() = Unit
        }
        val mux = DshMux(carrier, MuxOptions(
            autoReconnect = true,
            retryCapsMs = listOf(100L, 200L, 400L, 800L),
            random = Random(7),
            onRetryScheduled = { delays += it },
            retryDelay = { delay(1) },
        ), this)
        mux.start()
        withTimeout(3_000) { while (delays.size < 6) delay(5) }
        mux.close()
        assertTrue(delays[0] in 50..100)
        assertTrue(delays[1] in 100..200)
        assertTrue(delays[2] in 200..400)
        assertTrue(delays[3] in 400..800)
        assertTrue(delays[4] in 400..800)
        assertTrue(delays[5] in 400..800)
    }

    @Test fun streamOpensAfterReadyAndCarriesItems() = runBlocking {
        val carrier = FakeCarrier()
        val mux = DshMux(carrier, MuxOptions(autoReconnect = false), this)
        val stream = mux.open("session/follow", JSONObject().put("request", JSONObject().put("sessionId", "s1")))
        val link = withTimeout(1_000) { carrier.links.receive() }
        link.eventsOpen.await()
        link.ready("client-1")
        withTimeout(1_000) { while (link.opens.none { it.endpoint == "session/follow" }) delay(5) }
        val opened = link.opens.first { it.endpoint == "session/follow" }
        link.streamItem(opened.streamId, JSONObject().put("type", "snapshot").put("cursor", -1))
        val item = withTimeout(1_000) { stream.items.receive() } as JSONObject
        assertEquals("snapshot", item.getString("type"))
        assertEquals(-1, item.getInt("cursor"))
        mux.close()
    }

    @Test fun waterfallSurvivesReconnectWithSameEventIdAndNewGeneration() = runBlocking {
        val carrier = FakeCarrier()
        val mux = DshMux(carrier, MuxOptions(autoReconnect = true, retryDelay = { delay(1) }), this)
        val firstReady = async { mux.ready(2_000) }
        val link1 = withTimeout(2_000) { carrier.links.receive() }
        link1.eventsOpen.await()
        link1.ready("client-1")
        assertEquals("client-1", firstReady.await().clientId)
        link1.hostEvent(approvalFrame("same-event"))
        withTimeout(1_000) { while (mux.pendingRequestList.none { it.eventId == "same-event" }) delay(5) }
        assertTrue(mux.pendingRequestList.single().eventId == "same-event")

        link1.drop()
        val link2 = withTimeout(2_000) { carrier.links.receive() }
        link2.eventsOpen.await()
        link2.ready("client-2", "/root")
        val generation2 = withTimeout(1_000) { mux.ready(1_000) }
        assertEquals(2, generation2.number)
        assertEquals("client-2", generation2.clientId)
        link2.hostEvent(approvalFrame("same-event"))
        withTimeout(1_000) { while (mux.pendingRequestList.none { it.eventId == "same-event" }) delay(5) }
        assertEquals("same-event", mux.pendingRequestList.single().eventId)
        mux.close()
    }

    @Test fun staleClientIdErrorRetriesWithNewGenerationClientId() = runBlocking {
        val carrier = FakeCarrier()
        val mux = DshMux(carrier, MuxOptions(autoReconnect = true, retryDelay = { delay(1) }), this)
        val rpc = FakeRpc(staleFailures = 1)
        val client = DshClient(DshConnection("http://127.0.0.1:1"), rpc, carrier, mux)
        val job = launch { client.respondHostEvent("event-1", JSONObject().put("kind", "next")) }
        val link1 = withTimeout(2_000) { carrier.links.receive() }
        link1.eventsOpen.await()
        link1.ready("client-1")
        withTimeout(1_000) { while (rpc.calls.isEmpty()) delay(5) }
        assertEquals("client-1", rpc.calls[0].getString("clientId"))

        link1.drop()
        val link2 = withTimeout(2_000) { carrier.links.receive() }
        link2.eventsOpen.await()
        link2.ready("client-2")
        withTimeout(2_000) { job.join() }
        assertEquals(2, rpc.calls.size)
        assertEquals("client-2", rpc.calls[1].getString("clientId"))
        assertEquals("event-1", rpc.calls[1].getString("eventId"))
        mux.close()
    }

    @Test fun approvalAndQuestionOutcomeShapesMatchWireContract() = runBlocking {
        val carrier = FakeCarrier()
        val mux = DshMux(carrier, MuxOptions(autoReconnect = false), this)
        val rpc = FakeRpc(staleFailures = 0)
        val client = DshClient(DshConnection("http://127.0.0.1:1"), rpc, carrier, mux)
        val connect = launch { mux.ready(1_000) }
        val link = withTimeout(1_000) { carrier.links.receive() }
        link.eventsOpen.await()
        link.ready("client-1")
        connect.join()

        val approval = ApprovalRequest("ev-a", "s1", "bash", "c1", null, emptyMap(), JSONObject())
        client.respondApproval(approval, ApprovalDecision.ALLOW_ONCE)
        var outcome = rpc.calls.last().getJSONObject("outcome")
        assertEquals("result", outcome.getString("kind"))
        assertEquals("allowed-once", outcome.getString("value"))

        client.respondApproval(approval, ApprovalDecision.PASS)
        outcome = rpc.calls.last().getJSONObject("outcome")
        assertEquals("next", outcome.getString("kind"))

        val question = UserQuestionRequest("ev-q", "s1", emptyList(), null, false, JSONObject())
        client.answerQuestion(question, listOf(QuestionAnswer("q1", listOf("A"), null)))
        outcome = rpc.calls.last().getJSONObject("outcome")
        assertEquals("result", outcome.getString("kind"))
        val answers = outcome.getJSONObject("value").getJSONArray("answers")
        assertEquals("q1", answers.getJSONObject(0).getString("id"))
        assertEquals("A", answers.getJSONObject(0).getJSONArray("selected").getString(0))

        client.rejectQuestion(question)
        outcome = rpc.calls.last().getJSONObject("outcome")
        assertEquals("rejected", outcome.getString("kind"))
        assertEquals("UserQuestionError", outcome.getJSONObject("error").getString("name"))
        assertEquals("declined", outcome.getJSONObject("error").getString("message"))
        mux.close()
    }

    private fun approvalFrame(eventId: String): JSONObject = JSONObject()
        .put("type", "waterfall")
        .put("event", "approval/request")
        .put("eventId", eventId)
        .put("agentId", "session-1")
        .put("request", JSONObject().put("toolName", "bash").put("callId", "call-1"))

    private class FakeCarrier : DshCarrier {
        override val kind = "fake"
        val links = Channel<FakeLink>(Channel.UNLIMITED)
        override suspend fun call(endpoint: String, args: JSONObject, timeoutMs: Long?): RpcResult = RpcResult.Ok(null)
        override suspend fun openLink(options: MuxOptions): DshMuxLink = FakeLink().also { links.trySend(it) }
        override suspend fun close() = Unit
    }

    private class FakeLink : DshMuxLink {
        data class Open(val streamId: String, val endpoint: String, val payload: JSONObject)
        val opens = CopyOnWriteArrayList<Open>()
        val eventsOpen = CompletableDeferred<Open>()
        @Volatile private var frames: ((JSONObject) -> Unit)? = null
        @Volatile private var lost: ((DshException) -> Unit)? = null
        @Volatile var closed: Boolean = false

        override fun start(onFrame: (JSONObject) -> Unit, onLost: (DshException) -> Unit) {
            frames = onFrame
            lost = onLost
        }

        override fun open(streamId: String, endpoint: String, payload: JSONObject) {
            val item = Open(streamId, endpoint, payload)
            opens += item
            if (endpoint == HOST_EVENTS_ENDPOINT) eventsOpen.complete(item)
        }

        override fun sendItem(streamId: String, value: Any?) = Unit
        override fun endUplink(streamId: String) = Unit
        override fun cancel(streamId: String) = Unit

        override fun close(code: Int, reason: String) {
            closed = true
        }

        fun ready(clientId: String, home: String = "/root") {
            check(eventsOpen.isCompleted)
            emit(JSONObject().put("type", "ready").put("clientId", clientId).put("host", JSONObject().put("home", home)))
        }

        fun hostEvent(event: JSONObject) = emit(event)

        fun streamItem(streamId: String, value: Any?) {
            frames?.invoke(JSONObject().put("type", "item").put("streamId", streamId).put("value", value ?: JSONObject.NULL))
        }

        fun drop(error: DshException = DshCarrierLostException("dropped")) {
            closed = true
            lost?.invoke(error)
        }

        private fun emit(event: JSONObject) {
            val events = eventsOpen.getCompleted()
            frames?.invoke(JSONObject().put("type", "item").put("streamId", events.streamId).put("value", event))
        }
    }

    private class FakeRpc(private var staleFailures: Int) : DshRpcCaller {
        val calls = CopyOnWriteArrayList<JSONObject>()
        override suspend fun call(endpoint: String, args: JSONObject, timeoutMs: Long?): Any? {
            calls += args
            if (endpoint == "\$events/result" && staleFailures > 0) {
                staleFailures--
                throw DshRemoteException("gateway/internal", "identifies no active event stream")
            }
            return null
        }

        override suspend fun callResult(endpoint: String, args: JSONObject, timeoutMs: Long?): RpcResult =
            RpcResult.Ok(call(endpoint, args, timeoutMs))
    }
}
