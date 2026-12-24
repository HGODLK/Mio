package com.mio.ui.workbench

import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.mio.AppGraph
import com.mio.motion.retainedSwitch
import com.mio.state.*
import com.mio.theme.DeskType
import com.mio.theme.LocalDeskPalette
import com.mio.ui.components.DeskIconButton
import com.mio.ui.components.SlideRow
import com.mio.ui.components.keepVisible
import com.mio.ui.terminal.TerminalDrawer
import com.mio.ui.terminal.TerminalTab
import com.mio.usb.DevicePage

/** 终端与设备合并窗：页签切换内容，关闭窗口只隐藏，不断开设备也不结束终端。 */
@Composable
internal fun DeviceHub(graph: AppGraph, title: Modifier) {
    val state by graph.shell.state.collectAsState()
    val page = state.hubContent
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().height(40.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            // 标题手势只挂一次；页签右侧的空白同样可以拖动窗口。
            Row(Modifier.weight(1f).fillMaxHeight().then(if (state.isPhone) Modifier else title), verticalAlignment = Alignment.CenterVertically) {
                if (!state.isPhone) Text("⠿", Modifier.padding(horizontal = 8.dp, vertical = 6.dp), color = LocalDeskPalette.current.textMuted, fontSize = DeskType.detail)
                HubTabs(graph, state, page, Modifier.weight(1f, fill = false))
            }
            HubActions(graph, page)
            WindowButtons(graph, WorkbenchTab.TERMINAL)
        }
        val previous = remember { mutableStateOf(page) }
        val direction = remember(page) { hubOrder(page).compareTo(hubOrder(previous.value)) }
        SideEffect { previous.value = page }
        Box(Modifier.weight(1f).fillMaxWidth().retainedSwitch(page, direction = direction)) {
            if (page == WorkbenchTab.TERMINAL) TerminalDrawer(graph) else DevicePage(graph, page)
        }
    }
}

private fun hubOrder(tab: WorkbenchTab) = devicePages.indexOf(tab)

@Composable
private fun HubTabs(graph: AppGraph, state: ShellUiState, page: WorkbenchTab, modifier: Modifier) {
    val scroll = rememberScrollState()
    SlideRow(modifier, scroll, spacing = 4.dp) {
        TerminalTab(graph.pty, page == WorkbenchTab.TERMINAL, Modifier.keepVisible(page == WorkbenchTab.TERMINAL, scroll)) { graph.shell.openDevices(WorkbenchTab.TERMINAL) }
        for (tab in devicePages) key(tab) {
            var offset by remember { mutableStateOf(Offset.Zero) }
            var held by remember { mutableStateOf(false) }
            // 长按拖出页签即拆成独立窗口；拖动距离不够时回到原位。
            val pull = if (state.isPhone || tab in state.panes) Modifier else Modifier.pointerInput(tab) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { held = true },
                    onDragEnd = {
                        if (offset.getDistance() > 56.dp.toPx()) graph.shell.detach(tab)
                        offset = Offset.Zero; held = false
                    },
                    onDragCancel = { offset = Offset.Zero; held = false },
                ) { change, amount -> change.consume(); offset += amount }
            }
            WindowChip(tab.label, tab == page,
                Modifier.zIndex(if (held) 1f else 0f).keepVisible(tab == page, scroll).then(pull).graphicsLayer {
                    translationX = offset.x; translationY = offset.y; alpha = if (held) .82f else 1f
                }) {
                // 已拆出的页点按后聚焦它自己的窗口。
                graph.shell.openDevices(tab)
            }
        }
    }
}

/** 主窗口常驻入口：有串口连接时直达监视器，圆点表示设备在线。 */
@Composable
internal fun DeviceEntry(graph: AppGraph, state: ShellUiState) {
    val usb = graph.agent.usb
    val sessions by usb.sessions.collectAsState()
    val found by usb.raw.usb.collectAsState()
    val radio by usb.radio.connected.collectAsState()
    val palette = LocalDeskPalette.current
    val linked = sessions.isNotEmpty() || radio.isNotEmpty()
    val open = if (state.isPhone) state.toolVisible && state.activeTab == WorkbenchTab.TERMINAL else state.isShown(WorkbenchTab.TERMINAL)
    Box {
        DeskIconButton(Icons.Rounded.Terminal, when {
            linked -> "终端与设备，设备已连接"
            found.isNotEmpty() -> "终端与设备，发现 ${found.size} 个 USB 设备"
            else -> "终端与设备"
        }, { graph.toggleDevices() }, selected = open)
        if (linked || found.isNotEmpty()) Box(Modifier.align(Alignment.TopEnd).padding(top = 4.dp, end = 4.dp).size(6.dp)
            .background(if (linked) palette.accent else palette.textMuted, CircleShape))
    }
}

internal fun AppGraph.toggleDevices() {
    val now = shell.state.value
    val tab = WorkbenchTab.TERMINAL
    val showing = if (now.isPhone) now.toolVisible && now.activeTab == tab else now.isShown(tab)
    if (showing) shell.closePane(tab)
    else shell.openDevices(if (agent.usb.sessions.value.isNotEmpty()) WorkbenchTab.SERIAL else now.hubContent)
}

/** 设备页共用的滚动容器。 */
@Composable
internal fun DevicePageColumn(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
}
