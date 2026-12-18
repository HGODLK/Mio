package com.deskone.dsh

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject

/** 一个 DSH Host 的协议客户端入口。 */
class DshClient(
    val connection: DshConnection,
    val rpc: DshRpcCaller,
    val carrier: DshCarrier,
    val mux: DshMux,
) {
    val hostEvents get() = mux.hostEvents
    val generations get() = mux.generations
    val connectionState get() = mux.state

    suspend fun login(token: String): DshCookie = connection.login(token)

    suspend fun connect(timeoutMs: Long = 15_000L): MuxGeneration = mux.start().let { mux.ready(timeoutMs) }

    suspend fun respondApproval(request: ApprovalRequest, decision: ApprovalDecision) {
        val outcome = when (decision) {
            ApprovalDecision.PASS -> JSONObject().put("kind", "next")
            else -> JSONObject().put("kind", "result").put("value", decision.wire)
        }
        respondHostEvent(request.eventId, outcome)
    }

    suspend fun answerQuestion(request: UserQuestionRequest, answers: List<QuestionAnswer>) {
        respondHostEvent(request.eventId, JSONObject()
            .put("kind", "result")
            .put("value", JSONObject().put("answers", JSONArray().apply { answers.forEach { put(it.toJson()) } })))
    }

    suspend fun rejectQuestion(
        request: UserQuestionRequest,
        name: String = "UserQuestionError",
        message: String = "declined",
        code: String? = null,
    ) {
        val error = JSONObject().put("name", name).put("message", message)
        if (code != null) error.put("code", code)
        respondHostEvent(request.eventId, JSONObject().put("kind", "rejected").put("error", error))
    }

    suspend fun respondHostEvent(eventId: String, outcome: JSONObject) {
        for (attempt in 0..2) {
            val generation = mux.ready()
            try {
                rpc.call(
                    "\$events/result",
                    JSONObject()
                        .put("clientId", generation.clientId)
                        .put("eventId", eventId)
                        .put("outcome", outcome),
                )
                mux.resolvePendingRequest(eventId)
                return
            } catch (error: DshRemoteException) {
                val stale = error.message?.contains("identifies no active event stream") == true
                if (!stale || attempt >= 2) throw error
                delay(300)
            }
        }
    }

    suspend fun close() {
        mux.close()
        carrier.close()
    }

    companion object {
        fun create(
            baseUrl: String,
            hostHeader: String? = null,
            cookieStore: DshCookieStore? = null,
            client: okhttp3.OkHttpClient = DshConnection.defaultClient(),
            scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
            muxOptions: MuxOptions = MuxOptions(),
        ): DshClient {
            val connection = DshConnection(baseUrl, hostHeader, cookieStore = cookieStore, client = client)
            val rpc = DshRpc(connection)
            val carrier = DshHttpCarrier(connection, rpc)
            val mux = DshMux(carrier, muxOptions, scope)
            return DshClient(connection, rpc, carrier, mux)
        }
    }
}
