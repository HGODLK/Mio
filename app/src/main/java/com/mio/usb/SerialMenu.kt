package com.mio.usb

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.mio.ui.chat.*
import com.mio.ui.components.AnchoredPopup
import com.mio.ui.components.BoundsReporter
import com.mio.ui.components.DeskIconButton

private enum class SerialMenuPage { MAIN, EXPORT, AXIS }

/** 不常用的操作都收在这里；内容随显示方式变化。 */
@Composable
internal fun SerialMenu(link: SerialLink, session: SerialSession?, frame: SerialFrame) {
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    var page by remember { mutableStateOf(SerialMenuPage.MAIN) }
    var anchor by remember { mutableStateOf(Rect.Zero) }
    val export = rememberSerialExport()
    fun act(action: () -> Unit) { open = false; action() }
    Box(BoundsReporter { anchor = it }) {
        DeskIconButton(Icons.Rounded.MoreHoriz, "更多串口操作", { page = SerialMenuPage.MAIN; open = true }, size = 36.dp)
    }
    AnchoredPopup(open, { open = false }, anchor, Modifier.width(216.dp)) {
        PopupCard {
            when (page) {
                SerialMenuPage.MAIN -> {
                    if (link.mode == SerialMode.TEXT) {
                        PopupOption("过滤", null, link.filterOpen) { act { link.filterOpen = !link.filterOpen; if (!link.filterOpen) link.filter = "" } }
                        PopupOption("时间戳", null, link.stamps) { act { link.stamps = !link.stamps } }
                    }
                    if (link.mode == SerialMode.PLOT) PopupOption("纵轴范围…", if (link.fixed == null) "自动" else "已固定", false) { page = SerialMenuPage.AXIS }
                    else PopupOption("选行引用", null, false) { act { link.picked = emptySet() } }
                    PopupOption("导出…", null, false) { page = SerialMenuPage.EXPORT }
                    if (session != null) {
                        PopupDivider()
                        PopupOption("复制容器终端命令", null, false) { act { copyToClipboard(context, session.command + " monitor " + session.speed.value) } }
                        PopupOption("复制虚拟串口命令", null, false) { act { copyToClipboard(context, session.command + " pty " + session.speed.value) } }
                    }
                }
                SerialMenuPage.EXPORT -> SerialExportOptions(link, frame) { name, build -> act { export(name, build) } }
                SerialMenuPage.AXIS -> AxisOptions(link)
            }
        }
    }
}

@Composable
private fun AxisOptions(link: SerialLink) {
    var low by remember(link) { mutableStateOf(link.fixed?.first?.let(::number).orEmpty()) }
    var high by remember(link) { mutableStateOf(link.fixed?.second?.let(::number).orEmpty()) }
    fun apply() {
        val a = low.toDoubleOrNull(); val b = high.toDoubleOrNull()
        link.fixed = if (a != null && b != null && a < b) a to b else null
    }
    PopupHeading("两项都填写且上限更大时生效")
    Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SerialInputBox(high, { high = it; apply() }, "上限（自动）", Modifier.fillMaxWidth(), KeyboardType.Text)
        SerialInputBox(low, { low = it; apply() }, "下限（自动）", Modifier.fillMaxWidth(), KeyboardType.Text)
    }
    PopupOption("恢复自动", null, false, enabled = low.isNotEmpty() || high.isNotEmpty()) { low = ""; high = ""; apply() }
}
