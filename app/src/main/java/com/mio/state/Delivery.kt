package com.mio.state

import com.mio.core.model.ChatThread
import com.mio.core.model.SendState

/** 一条输入从受理到确认的真实阶段；入队不等于已发送。 */
internal enum class Delivery { QUEUED, SENDING, SENT, FAILED, UNKNOWN }

internal fun deliveryOf(thread: ChatThread?, queue: List<WaitingInput>, id: String): Delivery? {
    when (thread?.messages?.lastOrNull { it.clientMessageId == id || it.id == "u:$id" }?.sendState) {
        SendState.SENDING -> return Delivery.SENDING
        SendState.ACCEPTED, SendState.SENT -> return Delivery.SENT
        SendState.FAILED -> return Delivery.FAILED
        SendState.UNKNOWN -> return Delivery.UNKNOWN
        null -> Unit
    }
    return if (queue.any { it.id == id }) Delivery.QUEUED else null
}
