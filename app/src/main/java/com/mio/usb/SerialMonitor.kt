package com.mio.usb

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mio.motion.deskTween
import com.mio.motion.retainedSwitch
import com.mio.theme.DeskType
import com.mio.theme.LocalDeskPalette
import com.mio.ui.QuoteHandle
import com.mio.ui.components.*
import com.mio.ui.quote.QuoteItem
import com.mio.ui.quote.QuotePayload
import com.mio.ui.task.TaskAction
import com.mio.ui.workbench.WindowChip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** 串口监视器。文本、HEX 与波形读取同一份原始记录，切换不影响连接。 */
@Composable
internal fun SerialMonitor(link: SerialLink, session: SerialSession?, modifier: Modifier = Modifier) {
    val palette = LocalDeskPalette.current
    val active = session?.active?.collectAsState()?.value == true
    val status = session?.status?.collectAsState()?.value.orEmpty()
    val frame = link.frame
    val frameMode = link.frameMode
    LaunchedEffect(link) {
        val reader = SerialReader(link.buffer)
        var seen = -1L
        while (true) {
            val now = link.buffer.totals.value
            val mode = link.mode
            if (needsFrame(seen, now, link.paused || link.picked != null, link.frame, link.frameMode == mode)) {
                val next = withContext(Dispatchers.Default) { reader.read(mode) }
                // 解码期间按下暂停或进入选行时，仍以这一帧为准，之后不再更新。
                link.frame = next
                link.frameMode = mode
                seen = now.version
            }
            // 平时按固定间隔刷新，切换显示方式时立即响应。
            withTimeoutOrNull(80) { snapshotFlow { link.mode }.drop(1).first() }
        }
    }

    Column(modifier.fillMaxWidth()) {
        SerialToolbar(link, session, frame)
        SerialNotice(status.ifEmpty { if (active) "容器正在使用串口，监视和发送暂停" else "" }, danger = status.isNotEmpty())
        SerialExtras(link, frame)
        Column(Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(12.dp)).background(palette.subtle)) {
            val previous = remember { mutableIntStateOf(frameMode.ordinal) }
            val direction = remember(frameMode) { frameMode.ordinal.compareTo(previous.intValue) }
            SideEffect { previous.intValue = frameMode.ordinal }
            Box(Modifier.fillMaxWidth().weight(1f).retainedSwitch(frameMode, direction = direction, opaque = false)) {
                when (frameMode) {
                    SerialMode.TEXT -> SerialTextView(link, frame.lines)
                    SerialMode.HEX -> SerialHexView(link, frame)
                    SerialMode.PLOT -> SerialPlotView(link, frame)
                }
            }
            SerialTotalsLine(link)
        }
        val last = remember { mutableStateOf(session) }
        if (session != null) SideEffect { last.value = session }
        SpringReveal(session != null, Modifier.fillMaxWidth()) { (session ?: last.value)?.let { SerialSend(link, it, active) } }
    }
}

/** 数据区底部的一行小字。 */
@Composable
private fun SerialTotalsLine(link: SerialLink) {
    val palette = LocalDeskPalette.current
    val totals by link.buffer.totals.collectAsState()
    Text(buildString {
        append("收 ${size(totals.received)} · 发 ${size(totals.sent)}")
        if (link.paused) append(" · 已暂停，仍在接收")
        if (totals.dropped > 0) append(" · 已丢弃最旧的 ${size(totals.dropped)}")
    }, Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp), color = if (totals.dropped > 0) palette.approval else palette.textMuted,
        fontSize = DeskType.micro, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun SerialToolbar(link: SerialLink, session: SerialSession?, frame: SerialFrame) {
    AnimatedContent(link.picked != null, Modifier.fillMaxWidth().padding(bottom = 6.dp).height(36.dp),
        transitionSpec = { fadeIn(deskTween(180)) togetherWith fadeOut(deskTween(120)) }, label = "串口工具栏") { picking ->
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            if (picking) PickBar(link, frame)
            else {
                val scroll = rememberScrollState()
                SlideRow(Modifier.weight(1f), scroll) {
                    SerialMode.entries.forEach { mode ->
                        WindowChip(mode.label, mode == link.mode, Modifier.keepVisible(mode == link.mode, scroll).height(34.dp)) { link.mode = mode }
                    }
                }
                DeskIconButton(if (link.paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause, if (link.paused) "继续显示" else "暂停显示",
                    { link.paused = !link.paused }, selected = link.paused, size = 36.dp)
                DeskIconButton(Icons.Rounded.DeleteSweep, "清空记录", { link.buffer.clear() }, size = 36.dp)
                SerialMenu(link, session, frame)
            }
        }
    }
}

/** 选行引用时替换工具栏，只留与选行有关的操作。 */
@Composable
private fun RowScope.PickBar(link: SerialLink, frame: SerialFrame) {
    val palette = LocalDeskPalette.current
    val picked = link.picked.orEmpty()
    Text(if (picked.isEmpty()) "点选要引用的行" else "已选 ${picked.size} 行", Modifier.weight(1f).padding(start = 4.dp), color = palette.textSecondary, fontSize = DeskType.detail, maxLines = 1, overflow = TextOverflow.Ellipsis)
    if (picked.isNotEmpty()) QuoteHandle("引用到对话") { quoteSerial(link, frame, picked) }
    TaskAction("取消", palette.textSecondary) { link.picked = null }
}

/** 数据区上方的一行附加选项：波形通道或文本过滤。两者共用一个位置，切换时不会互相推挤。 */
@Composable
private fun SerialExtras(link: SerialLink, frame: SerialFrame) {
    val wanted = when {
        link.mode == SerialMode.PLOT -> SerialMode.PLOT
        link.mode == SerialMode.TEXT && link.filterOpen -> SerialMode.TEXT
        else -> null
    }
    var kept by remember { mutableStateOf(wanted) }
    if (wanted != null) SideEffect { kept = wanted }
    SpringReveal(wanted != null, Modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().padding(bottom = 6.dp).height(38.dp), contentAlignment = Alignment.CenterStart) {
            if ((wanted ?: kept) == SerialMode.PLOT) PlotStrip(link, frame)
            else Row(verticalAlignment = Alignment.CenterVertically) {
                SerialInputBox(link.filter, { link.filter = it }, "只显示包含此内容的行", Modifier.weight(1f))
                DeskIconButton(Icons.Rounded.Close, "关闭过滤", { link.filterOpen = false; link.filter = "" }, size = 36.dp)
            }
        }
    }
}

internal fun size(bytes: Long) = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "%.1f KB".format(bytes / 1024.0)
    else -> "%.1f MB".format(bytes / 1048576.0)
}

private fun quoteSerial(link: SerialLink, frame: SerialFrame, picked: Set<Long>): QuotePayload? {
    val hex = link.mode == SerialMode.HEX
    val lines = if (hex) (0 until (frame.hex.size + 15) / 16).filter { frame.offset + it * 16L in picked }
        .map { hexRow(frame.offset + it * 16L, frame.hex, it * 16, minOf(it * 16 + 16, frame.hex.size)) }
    else frame.lines.filter { it.id in picked }.map { it.stamped() }
    if (lines.isEmpty()) return null
    link.picked = null
    return QuotePayload(listOf(QuoteItem.Snippet(null, "串口 ${lines.size} 行", "串口 ${link.label} 的${if (hex) "十六进制数据" else "收发记录"}", lines.joinToString("\n"))))
}
