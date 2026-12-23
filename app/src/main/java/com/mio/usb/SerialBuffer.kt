package com.mio.usb

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal enum class SerialFlow { IN, OUT, EVENT }

/** 一段原始数据；事件记录的内容是说明文字，用于标出断线与容器占用。 */
internal class SerialRecord(val seq: Long, val time: Long, val flow: SerialFlow, val bytes: ByteArray)

internal data class SerialTotals(val received: Long = 0, val sent: Long = 0, val dropped: Long = 0, val version: Long = 0, val generation: Int = 0)

/** 有上限的原始字节缓冲。先保存再解码；满时丢弃最旧的数据并计数，不影响接收。 */
internal class SerialBuffer(private val capacity: Int = 2 * 1024 * 1024) {
    private val records = ArrayDeque<SerialRecord>()
    private var size = 0
    private var next = 0L
    private val _totals = MutableStateFlow(SerialTotals())
    val totals: StateFlow<SerialTotals> = _totals.asStateFlow()

    @Synchronized fun append(flow: SerialFlow, bytes: ByteArray, time: Long = System.currentTimeMillis()) {
        if (bytes.isEmpty()) return
        records += SerialRecord(next++, time, flow, bytes)
        size += bytes.size + OVERHEAD
        var dropped = 0L
        while (size > capacity && records.size > 1) records.removeFirst().let {
            size -= it.bytes.size + OVERHEAD
            if (it.flow != SerialFlow.EVENT) dropped += it.bytes.size
        }
        val now = _totals.value
        _totals.value = now.copy(
            received = now.received + if (flow == SerialFlow.IN) bytes.size else 0,
            sent = now.sent + if (flow == SerialFlow.OUT) bytes.size else 0,
            dropped = now.dropped + dropped, version = now.version + 1)
    }

    fun event(text: String) = append(SerialFlow.EVENT, text.toByteArray())

    /** [after] 之后的记录；读者落后太多时从最旧的一条开始。 */
    @Synchronized fun since(after: Long): List<SerialRecord> {
        val first = records.firstOrNull()?.seq ?: return emptyList()
        val skip = (after + 1 - first).coerceIn(0, records.size.toLong()).toInt()
        return if (skip == records.size) emptyList() else ArrayList(records.subList(skip, records.size))
    }

    @Synchronized fun clear() {
        records.clear(); size = 0
        _totals.value = _totals.value.let { SerialTotals(version = it.version + 1, generation = it.generation + 1) }
    }

    /** 仅接收方向的原始字节，用于导出。 */
    fun raw(): ByteArray = java.io.ByteArrayOutputStream().apply { since(-1).forEach { if (it.flow == SerialFlow.IN) write(it.bytes) } }.toByteArray()

    private companion object { const val OVERHEAD = 48 }
}
