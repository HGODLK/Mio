package com.deskone.dsh

import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/** 顺序跟随 session/follow：首帧必须快照、seq 去重、缺口用 session/page 补齐、断线重开。 */
class DshSessionFollower(
    private val sessionId: String,
    private val mux: DshMux,
    private val pageLoader: suspend (throughSeq: Int) -> HistoryPage,
    private val maxMessages: Int = 200,
) {
    fun flow(): Flow<SessionStreamItem> = flow {
        var lastSeq = -1
        outer@ while (currentCoroutineContext().isActive) {
            try {
                mux.ready()
                val request = JSONObject()
                    .put("address", JSONObject().put("kind", "session").put("sessionId", sessionId))
                    .put("assistantStream", true)
                    .put("maxMessages", maxMessages)
                val stream = mux.open("session/follow", JSONObject().put("request", request))
                try {
                    val first = withTimeoutOrNull(15_000L) { stream.items.receiveCatching().getOrNull() } as? JSONObject
                    if (first?.optString("type") != "snapshot") {
                        stream.cancel()
                        delay(200)
                        continue@outer
                    }
                    val snapshot = SessionSnapshot.fromJson(sessionId, first)
                    lastSeq = snapshot.cursor
                    emit(SessionStreamItem.Snapshot(snapshot))

                    for (value in stream.items) {
                        val frame = value as? JSONObject ?: continue
                        when (frame.optString("type")) {
                            "event" -> {
                                val event = SessionLogEvent.fromJson(frame.optJSONObject("event"))
                                if (event.seq < 0 || event.seq <= lastSeq) continue
                                if (event.seq > lastSeq + 1) {
                                    val page = pageLoader(event.seq - 1)
                                    val additions = page.events
                                        .filter { it.seq > lastSeq && it.seq < event.seq }
                                        .sortedBy { it.seq }
                                    var expected = lastSeq + 1
                                    for (addition in additions) {
                                        if (addition.seq != expected) break
                                        emit(SessionStreamItem.Event(addition))
                                        lastSeq = addition.seq
                                        expected++
                                    }
                                    if (lastSeq + 1 != event.seq) {
                                        // 补不齐就重开 follow，从新的快照重新对齐。
                                        stream.cancel()
                                        delay(50)
                                        continue@outer
                                    }
                                }
                                emit(SessionStreamItem.Event(event))
                                lastSeq = event.seq
                            }
                            "assistant-stream" -> {
                                val raw = frame.optJSONObject("frame") ?: continue
                                emit(SessionStreamItem.AssistantStream(AssistantStreamFrame.fromJson(raw)))
                            }
                            else -> emit(SessionStreamItem.Unknown(frame))
                        }
                    }
                } catch (_: DshCarrierLostException) {
                    continue@outer
                } catch (_: DshClosedException) {
                    return@flow
                }
                delay(500)
            } catch (_: DshCarrierLostException) {
                continue@outer
            } catch (_: DshClosedException) {
                return@flow
            }
        }
    }
}
