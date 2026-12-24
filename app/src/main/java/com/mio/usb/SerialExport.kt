package com.mio.usb

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.mio.ui.chat.PopupOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 选择保存位置并写出；菜单收起后仍需等待结果，因此放在菜单之外。 */
@Composable
internal fun rememberSerialExport(): (String, () -> ByteArray) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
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
    return { name, build -> make = build; runCatching { file.launch(name) } }
}

/** 导出缓冲中仍保留的内容：原始字节、带时间日志或波形数据。 */
@Composable
internal fun SerialExportOptions(link: SerialLink, frame: SerialFrame, export: (String, () -> ByteArray) -> Unit) {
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
