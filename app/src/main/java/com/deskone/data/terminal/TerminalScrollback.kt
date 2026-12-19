package com.deskone.data.terminal

import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

/**
 * 终端输出的纯文本环形滚动缓冲（默认 10000 行）。
 *
 * 屏幕显示与回滚实际由 Termux TerminalEmulator 的 transcript 承担；这里按 UTF-8 增量解码保存最近
 * [maxLines] 行文本镜像，保证分块读取时多字节字符不会被截断损坏，用于诊断/导出并作为 `10000 行`
 * 上限的纯 JVM 可测逻辑。`\r` 会被忽略（`\r\n` 归一为换行），仅 `\n` 切分新行。
 */
class TerminalScrollback(
    private val maxLines: Int = TerminalConfig.SCROLLBACK_LINES,
    private val maxLineChars: Int = DEFAULT_MAX_LINE_CHARS,
) {
    init {
        require(maxLines > 0) { "maxLines 必须大于 0" }
        require(maxLineChars > 0) { "maxLineChars 必须大于 0" }
    }

    private val lines = ArrayDeque<String>()
    private val current = StringBuilder()
    private val decoder = StandardCharsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPLACE)
        .onUnmappableCharacter(CodingErrorAction.REPLACE)
    private var leftover: ByteArray = ByteArray(0)

    @Synchronized
    fun append(data: ByteArray, offset: Int = 0, count: Int = data.size - offset) {
        if (count <= 0) return
        require(offset >= 0 && count >= 0 && offset <= data.size - count)
        val input = if (leftover.isEmpty()) {
            data.copyOfRange(offset, offset + count)
        } else {
            ByteArray(leftover.size + count).also {
                System.arraycopy(leftover, 0, it, 0, leftover.size)
                System.arraycopy(data, offset, it, leftover.size, count)
            }
        }
        val inBuffer = ByteBuffer.wrap(input)
        val outBuffer = CharBuffer.allocate(input.size + 8)
        decoder.decode(inBuffer, outBuffer, false)
        outBuffer.flip()
        consume(outBuffer)
        leftover = if (inBuffer.hasRemaining()) {
            ByteArray(inBuffer.remaining()).also { inBuffer.get(it) }
        } else {
            ByteArray(0)
        }
    }

    @Synchronized
    fun snapshot(): String {
        if (lines.isEmpty() && current.isEmpty()) return ""
        val result = ArrayList<String>(lines.size + 1)
        result.addAll(lines)
        if (current.isNotEmpty()) result.add(current.toString())
        return result.takeLast(maxLines).joinToString("\n")
    }

    /** 已提交的完整行数（不含尚未换行的当前行）。 */
    @Synchronized
    fun completedLineCount(): Int = lines.size

    /** 当前镜像总行数（含尚未换行的当前行，不超过 maxLines）。 */
    @Synchronized
    fun lineCount(): Int = (lines.size + if (current.isNotEmpty()) 1 else 0).coerceAtMost(maxLines)

    @Synchronized
    fun clear() {
        lines.clear()
        current.setLength(0)
        leftover = ByteArray(0)
        decoder.reset()
    }

    private fun consume(chars: CharBuffer) {
        while (chars.hasRemaining()) {
            val ch = chars.get()
            when {
                ch == '\r' -> Unit
                ch == '\n' -> commitCurrent()
                else -> {
                    if (current.length >= maxLineChars) commitCurrent()
                    current.append(ch)
                }
            }
        }
    }

    private fun commitCurrent() {
        if (lines.size >= maxLines) lines.removeFirst()
        lines.addLast(current.toString())
        current.setLength(0)
    }

    companion object {
        const val DEFAULT_MAX_LINE_CHARS = 4096
    }
}
