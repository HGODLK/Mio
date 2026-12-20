package com.deskone.ui.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import com.deskone.AppGraph
import com.deskone.state.WorkbenchTab
import com.deskone.ui.components.AnchoredPopup
import com.deskone.ui.components.DeskIconButton
import com.deskone.ui.components.WindowGlass

/** 窄窗给主标题和子代理切换留出可点击的宽度。 */
@Composable
internal fun CompactWorkbenchMenu(graph: AppGraph, panes: List<WorkbenchTab>, terminalOpen: Boolean) {
    var expanded by remember { mutableStateOf(false) }
    var anchor by remember { mutableStateOf(Rect.Zero) }
    DeskIconButton(Icons.Rounded.MoreHoriz, "工作台工具", { expanded = true },
        modifier = Modifier.onGloballyPositioned { anchor = it.boundsInWindow() })
    AnchoredPopup(expanded, { expanded = false }, anchor) {
        WindowGlass(shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.width(164.dp).padding(6.dp)) {
                for ((tab, name) in listOf(WorkbenchTab.CODE to "文件", WorkbenchTab.BROWSER to "浏览器", WorkbenchTab.DOCUMENTS to "文档", WorkbenchTab.OFFICE to "Office")) {
                    PopupOption(name, null, tab in panes) {
                        expanded = false
                        graph.shell.togglePanel(tab)
                    }
                }
                PopupOption("USB 设备", null, false) {
                    expanded = false
                    graph.agent.usb.visible.value = true
                }
                PopupOption("终端", null, terminalOpen) {
                    expanded = false
                    graph.shell.toggleTerminalPanel()
                }
            }
        }
    }
}
