package com.mio.usb

/** 一次采样；断线标记不含数值，曲线在此处断开。 */
internal class PlotSample(val time: Long, val values: Map<String, Double>?)

private val named = Regex("""\s*([^:=,;\s][^:=,;]*?)\s*[:=]\s*([-+]?(?:\d+\.?\d*|\.\d+)(?:[eE][-+]?\d+)?)\s*[^\s,;\d]{0,6}\s*""")

/** 支持单值、逗号等分隔的多列，以及“名称:数值”；任一项无法识别则整行算异常。 */
internal fun parseSample(line: String): Map<String, Double>? {
    val text = line.trim()
    if (text.isEmpty() || text.length > 512) return null
    val parts = text.split(',', ';', '\t').map { it.trim() }.filter { it.isNotEmpty() }
        .let { if (it.size == 1 && ':' !in text && '=' !in text) text.split(Regex("\\s+")) else it }
    val result = LinkedHashMap<String, Double>()
    parts.forEachIndexed { index, part ->
        val plain = part.toDoubleOrNull()
        val match = if (plain == null) named.matchEntire(part) ?: return null else null
        val value = plain ?: match!!.groupValues[2].toDouble()
        if (!value.isFinite()) return null
        result[match?.groupValues?.get(1) ?: "通道 ${index + 1}"] = value
    }
    return result.takeIf { it.isNotEmpty() && it.size <= 16 }
}

internal class SerialPlot(private val keep: Int = 60_000) {
    private val rows = ArrayDeque<PlotSample>()
    val channels = LinkedHashSet<String>()
    var invalid = 0L; private set
    val latest: Long get() = rows.lastOrNull()?.time ?: 0

    fun add(line: SerialLine) {
        val values = parseSample(line.text)
        if (values == null) { if (line.text.isNotBlank()) invalid++ } else { channels += values.keys; push(PlotSample(line.time, values)) }
    }
    fun gap(time: Long) { if (rows.lastOrNull()?.values != null) push(PlotSample(time, null)) }
    fun samples(): List<PlotSample> = ArrayList(rows)
    private fun push(sample: PlotSample) { rows += sample; if (rows.size > keep) rows.removeFirst() }
}

/** 每个像素列保留最小与最大值，尖峰不会在缩小时丢失；[runs] 按断线分段。 */
internal class PlotColumn(val x: Int, val first: Double, val min: Double, val max: Double, val last: Double)

internal fun plotRuns(samples: List<PlotSample>, channel: String, from: Long, to: Long, width: Int): List<List<PlotColumn>> {
    if (width <= 0 || to <= from) return emptyList()
    val runs = ArrayList<List<PlotColumn>>()
    var run = ArrayList<PlotColumn>()
    var x = -1; var first = 0.0; var min = 0.0; var max = 0.0; var last = 0.0
    fun flush() { if (x >= 0) run.add(PlotColumn(x, first, min, max, last)); x = -1 }
    fun split() { flush(); if (run.isNotEmpty()) runs.add(run); run = ArrayList() }
    for (sample in samples) {
        if (sample.values == null) { split(); continue }
        if (sample.time < from || sample.time > to) continue
        val value = sample.values[channel] ?: continue
        val at = ((sample.time - from) * (width - 1) / (to - from)).toInt()
        if (at != x) { flush(); x = at; first = value; min = value; max = value }
        if (value < min) min = value
        if (value > max) max = value
        last = value
    }
    split()
    return runs
}

internal fun plotCsv(samples: List<PlotSample>, channels: Collection<String>): String = buildString {
    fun cell(text: String) = if (text.any { it in ",\"\n" }) "\"" + text.replace("\"", "\"\"") + "\"" else text
    append("时间戳(ms)"); channels.forEach { append(',').append(cell(it)) }; append('\n')
    samples.forEach { row ->
        val values = row.values ?: return@forEach
        append(row.time); channels.forEach { append(',').append(values[it]?.toString().orEmpty()) }; append('\n')
    }
}
