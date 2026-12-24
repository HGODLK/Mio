package com.mio.usb

import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.mio.motion.deskTween
import com.mio.theme.DeskPalette
import com.mio.theme.DeskType
import com.mio.theme.LocalDeskPalette
import com.mio.theme.MonoFamily
import com.mio.ui.components.SlideRow
import com.mio.ui.components.keepVisible
import com.mio.ui.task.TaskAction
import com.mio.ui.task.TaskPick
import com.mio.ui.workbench.WindowChip
import java.time.Instant
import kotlin.math.abs

private fun DeskPalette.lines() = listOf(accent, claudeAccent, cdp, approval, danger, agyAccent, dshAccent, textSecondary)
private fun SerialLink.color(channel: String, all: List<String>, palette: DeskPalette): Color =
    palette.lines().let { it[(colors[channel] ?: all.indexOf(channel).coerceAtLeast(0)) % it.size] }

/** 双指缩放和平移会冻结画面，数据仍在接收；点按读取该时刻的数值。 */
@Composable
internal fun SerialPlotView(link: SerialLink, frame: SerialFrame) {
    val palette = LocalDeskPalette.current
    if (frame.channels.isEmpty()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(if (frame.invalid > 0) "收到 ${frame.invalid} 行，但没有可识别的数值" else "等待数值…", color = palette.textSecondary, fontSize = DeskType.detail)
            Text("每行一组数据，例如：\n23.5\n23.5,60,1013\n温度:23.5,湿度:60", color = palette.textMuted, fontSize = DeskType.caption, fontFamily = MonoFamily)
        }
        return
    }
    // 冻结时固定显示范围与当时的数据。
    var view by remember(link) { mutableStateOf<Pair<Long, Long>?>(null) }
    var held by remember(link) { mutableStateOf<List<PlotSample>?>(null) }
    var cursor by remember(link) { mutableStateOf<Long?>(null) }
    val samples = held ?: frame.samples
    val end = samples.lastOrNull()?.time ?: 0L
    val start = samples.firstOrNull()?.time ?: 0L
    val range = view ?: (if (link.window == 0L) start else end - link.window).let { it to maxOf(end, it + 1000) }
    val shown = frame.channels.filter { link.hidden[it] != true }
    val latestRange by rememberUpdatedState(range)
    val latestSamples by rememberUpdatedState(samples)
    val picked = cursor?.let { at -> samples.filter { it.values != null && it.time in range.first..range.second }.minByOrNull { abs(it.time - at) } }
    val bounds = link.fixed ?: run {
        var min = Double.MAX_VALUE; var max = -Double.MAX_VALUE
        for (sample in samples) if (sample.time in range.first..range.second) for (name in shown) sample.values?.get(name)?.let { if (it < min) min = it; if (it > max) max = it }
        if (min > max) 0.0 to 1.0 else if (min == max) min - 1 to max + 1 else (max - min).let { min - it * .06 to max + it * .06 }
    }
    Column(Modifier.fillMaxSize().padding(8.dp)) {
        Row(Modifier.height(36.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(picked?.let { sample -> serialStamp.format(Instant.ofEpochMilli(sample.time)) + "  " + shown.mapNotNull { name -> sample.values?.get(name)?.let { "$name ${number(it)}" } }.joinToString("  ") }
                ?: "${number(bounds.first)} ～ ${number(bounds.second)}", Modifier.weight(1f), color = palette.textSecondary, fontSize = DeskType.micro, fontFamily = MonoFamily, maxLines = 2)
            // 拖动或缩放后才出现；单纯停住画面用工具栏的暂停。
            androidx.compose.animation.AnimatedVisibility(held != null, enter = fadeIn(deskTween(160)), exit = fadeOut(deskTween(120))) {
                TaskAction("恢复实时") { held = null; view = null; cursor = null }
            }
        }
        Canvas(Modifier.fillMaxWidth().weight(1f).clip(androidx.compose.ui.graphics.RectangleShape)
            .pointerInput(link) {
                detectTapGestures { at ->
                    val (from, to) = latestRange
                    val time = from + ((to - from) * at.x / size.width).toLong()
                    cursor = if (cursor != null && abs(checkNotNull(cursor) - time) < (to - from) / 40) null else time
                }
            }
            .pointerInput(link) {
                detectTransformGestures { center, pan, zoom, _ ->
                    if (held == null) held = latestSamples
                    val (from, to) = view ?: latestRange
                    val span = to - from
                    val next = (span / zoom).toLong().coerceIn(50L, 86_400_000L)
                    val anchor = from + (span * center.x / size.width).toLong()
                    val left = anchor - (next * center.x / size.width).toLong() - (next * pan.x / size.width).toLong()
                    view = left to left + next
                }
            }) {
            val height = size.height
            val scale = bounds.second - bounds.first
            fun y(value: Double) = (height - (value - bounds.first) / scale * height).toFloat()
            for (i in 0..4) drawLine(palette.border.copy(alpha = .5f), Offset(0f, height * i / 4), Offset(size.width, height * i / 4), 1f)
            for (name in shown) {
                val color = link.color(name, frame.channels, palette)
                for (run in plotRuns(samples, name, range.first, range.second, size.width.toInt())) {
                    val path = Path()
                    run.forEachIndexed { index, c ->
                        val x = c.x.toFloat()
                        if (index == 0) path.moveTo(x, y(c.first)) else path.lineTo(x, y(c.first))
                        if (c.min != c.max) { path.lineTo(x, y(c.min)); path.lineTo(x, y(c.max)); path.lineTo(x, y(c.last)) }
                    }
                    if (run.size == 1) drawCircle(color, 2.dp.toPx(), Offset(run[0].x.toFloat(), y(run[0].last)))
                    else drawPath(path, color, style = Stroke(1.5.dp.toPx()))
                }
            }
            picked?.let {
                val x = ((it.time - range.first).toFloat() / (range.second - range.first)) * size.width
                drawLine(palette.textMuted, Offset(x, 0f), Offset(x, height), 1.dp.toPx())
            }
        }
    }
}

internal fun number(value: Double) = if (abs(value) >= 1e6 || value != 0.0 && abs(value) < 1e-3) "%.3e".format(value) else "%.4f".format(value).trimEnd('0').trimEnd('.')

/** 波形选项：时间窗与通道，一行内左右滑动。 */
@Composable
internal fun PlotStrip(link: SerialLink, frame: SerialFrame) {
    val palette = LocalDeskPalette.current
    val scroll = rememberScrollState()
    var tapped by remember(link) { mutableStateOf<String?>(null) }
    SlideRow(Modifier.fillMaxWidth(), scroll) {
        TaskPick("", listOf(5_000L to "5 秒", 30_000L to "30 秒", 60_000L to "1 分钟", 300_000L to "5 分钟", 0L to "全部"), link.window) { link.window = it }
        frame.channels.forEach { name ->
            key(name) {
                Row(Modifier.keepVisible(tapped == name, scroll), verticalAlignment = Alignment.CenterVertically) {
                    // 点圆点换颜色，点名称显示或隐藏。
                    Box(Modifier.size(34.dp).clip(CircleShape).clickable(onClickLabel = "更换“$name”的颜色") { link.colors[name] = (link.colors[name] ?: frame.channels.indexOf(name)) + 1 }, contentAlignment = Alignment.Center) {
                        Box(Modifier.size(11.dp).background(link.color(name, frame.channels, palette), CircleShape))
                    }
                    WindowChip(name, link.hidden[name] != true, Modifier.height(34.dp)) { tapped = name; link.hidden[name] = link.hidden[name] != true }
                }
            }
        }
        if (frame.invalid > 0) Text("${frame.invalid} 行无法识别", color = palette.approval, fontSize = DeskType.caption, maxLines = 1)
    }
}
