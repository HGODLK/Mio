package com.deskone.data.terminal

/**
 * Android 侧写给 Guest 内 Python PTY 桥的 stdin 帧协议（纯函数，便于 JVM 单测）。
 *
 * 每帧首字节区分类型，全部整数为大端：
 * - `0x01` 输入帧：`[0x01][长度 u32][payload...]`，payload 为用户输入或终端查询的原始字节。
 * - `0x02` 调整窗口帧：`[0x02][rows u16][cols u16]`，Python 侧对 master 执行 TIOCSWINSZ。
 *
 * 终端输出只走 stdout 原始字节流，控制帧永远不进入 stdout；输入字节通过带长度前缀的帧传输，
 * 因此任意控制字符（Ctrl+C/D/Z 等）都能与 resize 控制消息安全共存。
 */
object TerminalProtocol {
    const val TYPE_INPUT: Int = 0x01
    const val TYPE_RESIZE: Int = 0x02
    const val INPUT_HEADER_BYTES: Int = 5
    const val RESIZE_FRAME_BYTES: Int = 5
    const val MAX_INPUT_FRAME_BYTES: Int = 1 shl 20

    /** 编码输入帧；offset/count 越界直接抛出，调用方在入口已做 count <= 0 过滤。 */
    fun encodeInput(data: ByteArray, offset: Int, count: Int): ByteArray {
        require(offset >= 0 && count >= 0 && offset <= data.size - count) {
            "输入帧范围非法：offset=$offset count=$count size=${data.size}"
        }
        require(count <= MAX_INPUT_FRAME_BYTES) { "输入帧过长：$count" }
        val frame = ByteArray(INPUT_HEADER_BYTES + count)
        frame[0] = TYPE_INPUT.toByte()
        frame[1] = (count ushr 24).toByte()
        frame[2] = (count ushr 16).toByte()
        frame[3] = (count ushr 8).toByte()
        frame[4] = count.toByte()
        System.arraycopy(data, offset, frame, INPUT_HEADER_BYTES, count)
        return frame
    }

    fun encodeInput(data: ByteArray): ByteArray = encodeInput(data, 0, data.size)

    /** 编码 resize 帧；行列先收敛到合理范围，避免把异常尺寸写进真实 PTY。 */
    fun encodeResize(rows: Int, cols: Int): ByteArray {
        val safeRows = TerminalConfig.clampRows(rows)
        val safeCols = TerminalConfig.clampCols(cols)
        return byteArrayOf(
            TYPE_RESIZE.toByte(),
            (safeRows ushr 8).toByte(),
            safeRows.toByte(),
            (safeCols ushr 8).toByte(),
            safeCols.toByte(),
        )
    }

    /** 仅用于测试/排障：读取 resize 帧。 */
    fun decodeResize(frame: ByteArray): Pair<Int, Int>? {
        if (frame.size != RESIZE_FRAME_BYTES || frame[0].toInt() and 0xFF != TYPE_RESIZE) return null
        val rows = ((frame[1].toInt() and 0xFF) shl 8) or (frame[2].toInt() and 0xFF)
        val cols = ((frame[3].toInt() and 0xFF) shl 8) or (frame[4].toInt() and 0xFF)
        return rows to cols
    }

    /** 仅用于测试/排障：读取输入帧；返回 payload 与下一帧起始下标。 */
    fun decodeInput(frame: ByteArray, start: Int = 0): Pair<ByteArray, Int>? {
        if (start + INPUT_HEADER_BYTES > frame.size) return null
        if (frame[start].toInt() and 0xFF != TYPE_INPUT) return null
        val length = ((frame[start + 1].toInt() and 0xFF) shl 24) or
            ((frame[start + 2].toInt() and 0xFF) shl 16) or
            ((frame[start + 3].toInt() and 0xFF) shl 8) or
            (frame[start + 4].toInt() and 0xFF)
        val end = start + INPUT_HEADER_BYTES + length
        if (end > frame.size) return null
        return frame.copyOfRange(start + INPUT_HEADER_BYTES, end) to end
    }
}
