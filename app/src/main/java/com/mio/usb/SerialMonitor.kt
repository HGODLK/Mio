package com.mio.usb

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.mio.motion.retainedSwitch
import com.mio.theme.DeskType
import com.mio.theme.LocalDeskPalette
import com.mio.theme.MonoFamily
import com.mio.ui.settings.SettingsField
import com.mio.ui.settings.SettingsReveal
import com.mio.ui.task.TaskAction
import com.mio.ui.task.TaskPick
import com.mio.ui.workbench.WindowChip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val speeds = listOf(9600, 19200, 38400, 57600, 115200, 230400, 460800, 921600)

/** 串口监视器。文本、HEX 与波形读取同一份原始记录，切换不影响连接。 */
@Composable
internal fun SerialMonitor(link: SerialLink, session: SerialSession?) {
    val palette = LocalDeskPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val totals by link.buffer.totals.collectAsState()
    val active = session?.active?.collectAsState()?.value == true
    val status = session?.status?.collectAsState()?.value.orEmpty()
    val baud = session?.speed?.collectAsState()?.value ?: 0
    val reader = remember(link) { SerialReader(link.buffer) }
    var frame by remember(link) { mutableStateOf(SerialFrame()) }
    var frameMode by remember(link) { mutableStateOf(link.mode) }
    LaunchedEffect(link, link.mode, link.paused) {
        var seen = -1L
        while (true) {
            val version = link.buffer.totals.value.version
            // 暂停只停显示；切换显示方式时仍补一帧。
            if (version != seen && (!link.paused && link.picked == null || frameMode != link.mode)) {
                val mode = link.mode
                frame = withContext(Dispatchers.Default) { reader.read(mode) }
                frameMode = mode
                seen = version
            }
            delay(80)
        }
    }

    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        SerialMode.entries.forEach { WindowChip(it.label, it == link.mode) { link.mode = it; link.picked = null } }
        if (session != null) TaskPick("", (speeds + baud).distinct().sorted().map { it to "$it bps" }, baud, enabled = !active) { session.changeSpeed(scope, it) }
        TaskAction(if (link.paused) "继续显示" else "暂停显示") { link.paused = !link.paused }
        TaskAction("清空") { link.buffer.clear() }
        SerialExport(link, frame)
        if (link.mode != SerialMode.PLOT) {
            WindowChip("选行引用", link.picked != null) { link.picked = if (link.picked == null) emptySet() else null }
            val picked = link.picked.orEmpty()
            if (picked.isNotEmpty()) com.mio.ui.QuoteHandle("引用 ${picked.size} 行") { quoteSerial(link, frame, picked) }
        }
    }
    Text(buildString {
        append("收 ${size(totals.received)} · 发 ${size(totals.sent)}")
        if (totals.dropped > 0) append(" · 已丢弃最旧的 ${size(totals.dropped)}")
        if (active) append(" · 容器读写中，监视暂停")
        if (link.paused) append(" · 显示已暂停，仍在接收")
    }, color = if (active || totals.dropped > 0) palette.approval else palette.textMuted, fontSize = DeskType.caption)
    if (status.isNotEmpty()) Text(status, color = palette.danger, fontSize = DeskType.caption)

    val order = frameMode.ordinal
    val previous = remember { mutableIntStateOf(order) }
    val direction = remember(frameMode) { order.compareTo(previous.intValue) }
    SideEffect { previous.intValue = order }
    Box(Modifier.fillMaxWidth().height(260.dp).clip(RoundedCornerShape(12.dp)).background(palette.subtle).retainedSwitch(frameMode, direction = direction, opaque = false)) {
        when (frameMode) {
            SerialMode.TEXT -> SerialTextView(link, frame.lines)
            SerialMode.HEX -> SerialHexView(link, frame)
            SerialMode.PLOT -> SerialPlotView(link, frame)
        }
    }
    SettingsReveal(link.mode == SerialMode.TEXT) {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingsField("过滤", link.filter, { link.filter = it }, Modifier.weight(1f), placeholder = "只显示包含此内容的行")
            WindowChip("时间戳", link.stamps, Modifier.padding(bottom = 6.dp)) { link.stamps = !link.stamps }
        }
    }
    SettingsReveal(link.mode == SerialMode.PLOT) { PlotOptions(link, frame) }
    if (session != null) SerialSend(link, session, active)
    if (session != null) Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
        TextButton({ com.mio.ui.chat.copyToClipboard(context, session.command + " monitor " + baud) }) { Text("复制容器终端命令") }
        TextButton({ com.mio.ui.chat.copyToClipboard(context, session.command + " pty " + baud) }) { Text("复制虚拟串口命令") }
    }
}

internal fun size(bytes: Long) = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "%.1f KB".format(bytes / 1024.0)
    else -> "%.1f MB".format(bytes / 1048576.0)
}

/** 选行时点按切换，平时保留系统的文字选择。 */
@Composable
private fun PickOrSelect(picking: Boolean, content: @Composable () -> Unit) { if (picking) content() else SelectionContainer(content = content) }

@Composable
private fun Modifier.pickLine(link: SerialLink, id: Long): Modifier {
    val picked = link.picked ?: return this
    return fillMaxWidth().background(if (id in picked) LocalDeskPalette.current.accentSoft else androidx.compose.ui.graphics.Color.Transparent)
        .clickable { link.picked = if (id in picked) picked - id else picked + id }.padding(vertical = 4.dp)
}

private fun quoteSerial(link: SerialLink, frame: SerialFrame, picked: Set<Long>): com.mio.ui.quote.QuotePayload? {
    val hex = link.mode == SerialMode.HEX
    val lines = if (hex) (0 until (frame.hex.size + 15) / 16).filter { frame.offset + it * 16L in picked }
        .map { hexRow(frame.offset + it * 16L, frame.hex, it * 16, minOf(it * 16 + 16, frame.hex.size)) }
    else frame.lines.filter { it.id in picked }.map { it.stamped() }
    if (lines.isEmpty()) return null
    link.picked = null
    return com.mio.ui.quote.QuotePayload(listOf(com.mio.ui.quote.QuoteItem.Snippet(null, "串口 ${lines.size} 行", "串口 ${link.label} 的${if (hex) "十六进制数据" else "收发记录"}", lines.joinToString("\n"))))
}

@Composable
private fun SerialTextView(link: SerialLink, lines: List<SerialLine>) {
    val palette = LocalDeskPalette.current
    val shown = remember(lines, link.filter) { if (link.filter.isBlank()) lines else lines.filter { it.flow == SerialFlow.EVENT || it.text.contains(link.filter, true) } }
    val list = rememberLazyListState()
    // 停在末尾时才跟随新内容；向上翻看时保持位置。
    var follow by remember { mutableStateOf(true) }
    LaunchedEffect(list) { snapshotFlow { list.isScrollInProgress }.collect { if (!it) follow = !list.canScrollForward } }
    LaunchedEffect(shown.lastOrNull(), shown.size) { if (follow && shown.isNotEmpty()) list.scrollToItem(shown.lastIndex) }
    if (shown.isEmpty()) return Text(if (lines.isEmpty()) "等待串口输出…" else "没有符合过滤的内容", Modifier.padding(12.dp), color = palette.textMuted, fontSize = DeskType.caption)
    PickOrSelect(link.picked != null) {
        LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(10.dp)) {
            items(shown, key = { it.id }) { line ->
                Text(if (link.stamps) line.stamped() else when (line.flow) {
                    SerialFlow.OUT -> "→ " + line.text; SerialFlow.EVENT -> "— " + line.text; SerialFlow.IN -> line.text
                }, color = when (line.flow) { SerialFlow.OUT -> palette.accent; SerialFlow.EVENT -> palette.textMuted; SerialFlow.IN -> palette.textPrimary },
                    fontFamily = MonoFamily, fontSize = DeskType.caption, modifier = Modifier.pickLine(link, line.id))
            }
        }
    }
}

@Composable
private fun SerialHexView(link: SerialLink, frame: SerialFrame) {
    val palette = LocalDeskPalette.current
    val list = rememberLazyListState()
    var follow by remember { mutableStateOf(true) }
    val rows = (frame.hex.size + 15) / 16
    LaunchedEffect(list) { snapshotFlow { list.isScrollInProgress }.collect { if (!it) follow = !list.canScrollForward } }
    LaunchedEffect(frame) { if (follow && rows > 0) list.scrollToItem(rows - 1) }
    if (rows == 0) return Text("等待串口数据…", Modifier.padding(12.dp), color = palette.textMuted, fontSize = DeskType.caption)
    Box(Modifier.horizontalScroll(rememberScrollState())) { PickOrSelect(link.picked != null) {
        LazyColumn(Modifier.width(640.dp).fillMaxHeight(), list, contentPadding = PaddingValues(10.dp)) {
            items(rows, key = { frame.offset + it * 16L }) { row ->
                val start = frame.offset + row * 16L
                Text(hexRow(frame.offset + row * 16L, frame.hex, row * 16, minOf(row * 16 + 16, frame.hex.size)),
                    color = palette.textPrimary, fontFamily = MonoFamily, fontSize = DeskType.caption, maxLines = 1, softWrap = false, modifier = Modifier.pickLine(link, start))
            }
        }
    } }
}

@Composable
private fun SerialSend(link: SerialLink, session: SerialSession, active: Boolean) {
    val palette = LocalDeskPalette.current
    val scope = rememberCoroutineScope()
    var error by remember(session) { mutableStateOf<String?>(null) }
    var sending by remember(session) { mutableStateOf(false) }
    val input = remember(link.draft, link.hexInput, link.ending) { parseSerialInput(link.draft, link.hexInput, link.ending) }
    val bytes = (input as? SerialInput.Ready)?.bytes
    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        SettingsField("发送", link.draft, { link.draft = it; error = null }, Modifier.weight(1f), placeholder = if (link.hexInput) "01 A0 FF" else "输入文本", mono = true)
        TaskAction("发送", enabled = !active && !sending && link.draft.isNotEmpty() && bytes?.isNotEmpty() == true) {
            sending = true
            scope.launch {
                error = session.send(checkNotNull(bytes))
                if (error == null) link.draft = ""
                sending = false
            }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        WindowChip("文本", !link.hexInput) { link.hexInput = false }
        WindowChip("HEX", link.hexInput) { link.hexInput = true }
        TaskPick("", SerialEnding.entries.map { it to it.label }, link.ending) { link.ending = it }
        val invalid = (input as? SerialInput.Invalid)?.reason
        Text(error ?: invalid ?: if (active) "容器正在使用，暂不能发送" else if (link.draft.isEmpty()) "" else "共 ${bytes?.size ?: 0} 字节",
            Modifier.weight(1f), color = if (error != null || invalid != null) palette.danger else palette.textMuted, fontSize = DeskType.caption)
    }
}
