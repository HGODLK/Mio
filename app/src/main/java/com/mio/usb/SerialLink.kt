package com.mio.usb

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.setValue

internal enum class SerialMode(val label: String) { TEXT("文本"), HEX("HEX"), PLOT("波形") }

/** 一台串口设备的历史与显示设置，独立于连接本身存在。 */
internal class SerialLink(val label: String) {
    val buffer = SerialBuffer()
    var mode by mutableStateOf(SerialMode.TEXT)
    var paused by mutableStateOf(false)
    var stamps by mutableStateOf(false)
    var filter by mutableStateOf("")
    var filterOpen by mutableStateOf(false)
    /** 最近显示的一帧。暂停或选行时离开再回来，仍看到同一画面，行编号也不变。 */
    var frame by mutableStateOf(SerialFrame())
    var frameMode by mutableStateOf(mode)
    /** 选行引用；文本视图存行编号，HEX 视图存行偏移。 */
    var picked by mutableStateOf<Set<Long>?>(null)
    var draft by mutableStateOf("")
    var hexInput by mutableStateOf(false)
    var ending by mutableStateOf(SerialEnding.LF)
    /** 波形：隐藏的通道、通道颜色序号、时间窗（0 为全部）与固定纵轴。 */
    val hidden = mutableStateMapOf<String, Boolean>()
    val colors = mutableStateMapOf<String, Int>()
    var window by mutableStateOf(30_000L)
    var fixed by mutableStateOf<Pair<Double, Double>?>(null)
}

internal class ByteTail(private val keep: Int = 64 * 1024) {
    var bytes = ByteArray(0); private set
    var end = 0L; private set
    val start: Long get() = end - bytes.size
    fun add(data: ByteArray) {
        end += data.size
        val joined = bytes + data
        // 截断位置按 16 字节对齐，行偏移保持稳定。
        val from = if (joined.size <= keep) 0 else ((joined.size - keep + 15) / 16 * 16)
        bytes = if (from == 0) joined else joined.copyOfRange(from, joined.size)
    }
}

/** 供界面显示的一帧；接收与绘制互不等待。 */
internal class SerialFrame(
    val lines: List<SerialLine> = emptyList(), val hex: ByteArray = ByteArray(0), val offset: Long = 0,
    val samples: List<PlotSample> = emptyList(), val channels: List<String> = emptyList(), val invalid: Long = 0,
    /** 所属的缓冲代次，清空后加一。 */
    val generation: Int = 0,
)

/** 暂停只停住新数据；切换显示方式和清空仍要刷新一次。[seen] 为已显示到的缓冲版本。 */
internal fun needsFrame(seen: Long, now: SerialTotals, held: Boolean, frame: SerialFrame, sameMode: Boolean): Boolean = when {
    !sameMode || frame.generation != now.generation -> true
    held -> false
    else -> seen != now.version
}

/** 只在监视器可见时存在，从缓冲追赶进度；窗口关闭或最小化后不再解码和绘制。 */
internal class SerialReader(private val buffer: SerialBuffer) {
    private var generation = buffer.totals.value.generation
    private var seq = -1L
    private var text = SerialText()
    private var plot = SerialPlot()
    private var tail = ByteTail()

    fun read(mode: SerialMode): SerialFrame {
        val now = buffer.totals.value.generation
        if (now != generation) { generation = now; seq = -1; text = SerialText(); plot = SerialPlot(); tail = ByteTail() }
        for (record in buffer.since(seq)) {
            seq = record.seq
            text.add(record).forEach(plot::add)
            if (record.flow == SerialFlow.IN) tail.add(record.bytes)
            if (record.flow == SerialFlow.EVENT) plot.gap(record.time)
        }
        return SerialFrame(
            if (mode == SerialMode.TEXT) text.lines() else emptyList(),
            if (mode == SerialMode.HEX) tail.bytes else ByteArray(0), tail.start,
            if (mode == SerialMode.PLOT) plot.samples() else emptyList(), plot.channels.toList(), plot.invalid, now)
    }
}
