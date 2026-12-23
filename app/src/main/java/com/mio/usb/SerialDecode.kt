package com.mio.usb

import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal data class SerialLine(val id: Long, val time: Long, val flow: SerialFlow, val text: String)

/** 按方向增量解码，跨包的多字节文字不会被拆成乱码。 */
internal class SerialText(private val keep: Int = 4000) {
    private class Side { val decoder = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPLACE).onUnmappableCharacter(CodingErrorAction.REPLACE); var rest = ByteArray(0); var open: SerialLine? = null }
    private val sides = mapOf(SerialFlow.IN to Side(), SerialFlow.OUT to Side())
    private val done = ArrayDeque<SerialLine>()
    private var id = 0L

    /** 返回本次新完成的接收行，供波形解析。 */
    fun add(record: SerialRecord): List<SerialLine> {
        if (record.flow == SerialFlow.EVENT) {
            push(SerialLine(id++, record.time, SerialFlow.EVENT, String(record.bytes)))
            return emptyList()
        }
        val side = sides.getValue(record.flow)
        val input = ByteBuffer.wrap(side.rest + record.bytes)
        val out = CharBuffer.allocate(input.remaining() + 4)
        side.decoder.decode(input, out, false)
        side.rest = ByteArray(input.remaining()).also(input::get)
        out.flip()
        val finished = ArrayList<SerialLine>()
        var open = side.open
        val parts = out.toString().split('\n')
        parts.forEachIndexed { index, part ->
            val text = (open?.text.orEmpty() + part).let { if (it.length > LINE) it.takeLast(LINE) else it }
            val line = open?.copy(text = text) ?: SerialLine(id++, record.time, record.flow, text)
            if (index < parts.lastIndex) {
                val clean = line.copy(text = line.text.trimEnd('\r'))
                push(clean); finished += clean; open = null
            } else open = line.takeIf { it.text.isNotEmpty() }
        }
        side.open = open
        return if (record.flow == SerialFlow.IN) finished else emptyList()
    }

    fun lines(): List<SerialLine> = done + sides.values.mapNotNull { it.open }.sortedBy { it.id }
    private fun push(line: SerialLine) { done += line; if (done.size > keep) done.removeFirst() }
    private companion object { const val LINE = 4096 }
}

/** 十六进制视图的一行：偏移、16 个字节、可见字符。 */
internal fun hexRow(offset: Long, bytes: ByteArray, from: Int, to: Int): String = buildString {
    append("%08X  ".format(offset))
    for (i in 0 until 16) {
        if (from + i < to) append("%02X ".format(bytes[from + i])) else append("   ")
        if (i == 7) append(' ')
    }
    append(' ')
    for (i in from until to) append(bytes[i].toInt().let { if (it in 32..126) it.toChar() else '.' })
}

internal sealed interface SerialInput {
    data class Ready(val bytes: ByteArray) : SerialInput
    data class Invalid(val reason: String) : SerialInput
}

internal enum class SerialEnding(val label: String, val bytes: ByteArray) {
    NONE("不加换行", byteArrayOf()), LF("LF", byteArrayOf(10)), CR("CR", byteArrayOf(13)), CRLF("CRLF", byteArrayOf(13, 10))
}

/** 整条校验通过才发送；非法字符和奇数位指出具体位置。 */
internal fun parseSerialInput(text: String, hex: Boolean, ending: SerialEnding): SerialInput {
    if (!hex) return SerialInput.Ready(text.toByteArray() + ending.bytes)
    val out = java.io.ByteArrayOutputStream()
    var column = 0
    for (token in text.split(Regex("(?<=[\\s,])|(?=[\\s,])"))) {
        val at = column; column += token.length
        if (token.isBlank() || token == ",") continue
        val prefix = if (token.startsWith("0x", true)) 2 else 0
        val digits = token.drop(prefix)
        val bad = digits.indexOfFirst { it.digitToIntOrNull(16) == null || it.code > 127 }
        if (bad >= 0) return SerialInput.Invalid("第 ${at + prefix + bad + 1} 个字符“${digits[bad]}”不是十六进制")
        if (digits.isEmpty() || digits.length % 2 != 0) return SerialInput.Invalid("“$token”是奇数位，请补全两位")
        digits.chunked(2).forEach { out.write(it.toInt(16)) }
    }
    return SerialInput.Ready(out.toByteArray() + ending.bytes)
}

internal val serialStamp: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss.SSS").withZone(ZoneId.systemDefault())

internal fun SerialLine.stamped(): String = serialStamp.format(Instant.ofEpochMilli(time)) + when (flow) {
    SerialFlow.IN -> " ← "; SerialFlow.OUT -> " → "; SerialFlow.EVENT -> " — "
} + text
