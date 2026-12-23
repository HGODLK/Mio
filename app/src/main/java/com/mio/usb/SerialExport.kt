package com.mio.usb

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.mio.ui.chat.PopupCard
import com.mio.ui.chat.PopupOption
import com.mio.ui.components.AnchoredPopup
import com.mio.ui.components.BoundsReporter
import com.mio.ui.task.TaskAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 导出缓冲中仍保留的内容：原始字节、带时间日志或波形数据。 */
@Composable
internal fun SerialExport(link: SerialLink, frame: SerialFrame) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    var anchor by remember { mutableStateOf(Rect.Zero) }
    var make by remember { mutableStateOf<(() -> ByteArray)?>(null) }
    val saved: (Uri?) -> Unit = { uri ->
        val build = make
        if (uri != null && build != null) scope.launch {
            val done = withContext(Dispatchers.IO) { runCatching { checkNotNull(context.contentResolver.openOutputStream(uri)).use { it.write(build()) } }.isSuccess }
            Toast.makeText(context, if (done) "已导出" else "导出失败", Toast.LENGTH_SHORT).show()
        }
        make = null
    }
    val file = rememberLauncherForActivityResult(CreateDocument("application/octet-stream"), saved)
    fun export(name: String, build: () -> ByteArray) { open = false; make = build; runCatching { file.launch(name) } }
    Box(BoundsReporter { anchor = it }) { TaskAction("导出") { open = true } }
    AnchoredPopup(open, { open = false }, anchor, Modifier.width(210.dp)) {
        PopupCard {
            PopupOption("原始字节", "仅接收的数据", false) { export("serial.bin") { link.buffer.raw() } }
            PopupOption("带时间的日志", "收发与断线记录", false) {
                export("serial.log") {
                    val text = SerialText(Int.MAX_VALUE)
                    link.buffer.since(-1).forEach(text::add)
                    text.lines().joinToString("\n") { it.stamped() }.toByteArray()
                }
            }
            PopupOption("波形 CSV", if (frame.channels.isEmpty()) "暂无可识别的数值" else null, false, enabled = frame.channels.isNotEmpty()) {
                export("serial.csv") {
                    val text = SerialText(); val plot = SerialPlot(Int.MAX_VALUE)
                    link.buffer.since(-1).forEach { record -> text.add(record).forEach(plot::add) }
                    plotCsv(plot.samples(), plot.channels).toByteArray()
                }
            }
        }
    }
}
