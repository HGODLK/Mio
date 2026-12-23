package com.mio.ui.workbench

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardDoubleArrowRight
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mio.AppGraph
import com.mio.state.WorkbenchTab
import com.mio.theme.*
import com.mio.ui.browser.BrowserTabPane
import com.mio.ui.code.CodeTabPane
import com.mio.ui.components.*
import com.mio.ui.office.OfficeTabPane

@Composable
fun WorkbenchPane(graph: AppGraph, modifier: Modifier = Modifier) {
    val shell by graph.shell.state.collectAsState()
    val tab = shell.activeTab
    Column(modifier.deskPanel()) {
        // 窄屏一次显示一个工具窗，顶部切换已打开的内容。
        Row(Modifier.height(44.dp).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            PhoneWindows(graph, shell, Modifier.weight(1f))
            DeskIconButton(Icons.Rounded.KeyboardDoubleArrowRight, "返回会话", { graph.shell.setWorkbench(false) })
            if (tab != WorkbenchTab.TERMINAL) DeskIconButton(Icons.Rounded.Close, "关闭${tab.label}", { graph.shell.closePane(tab) })
        }
        PhoneTabContent(tab, Modifier.weight(1f)) { ToolPane(graph, tab) }
    }
}

@Composable
internal fun ToolPane(graph: AppGraph, tab: WorkbenchTab, title: Modifier = Modifier) {
    when (tab) {
        WorkbenchTab.CODE -> CodeTabPane(graph, Modifier.fillMaxSize())
        WorkbenchTab.BROWSER -> BrowserTabPane(graph, Modifier.fillMaxSize())
        WorkbenchTab.DOCUMENTS -> OfficeTabPane(graph, Modifier.fillMaxSize(), documents = true)
        WorkbenchTab.OFFICE -> OfficeTabPane(graph, Modifier.fillMaxSize())
        WorkbenchTab.TERMINAL -> DeviceHub(graph, title)
        WorkbenchTab.SERIAL, WorkbenchTab.USB, WorkbenchTab.BLUETOOTH, WorkbenchTab.NETWORK, WorkbenchTab.PORTS -> com.mio.usb.DevicePage(graph, tab)
        WorkbenchTab.TASKS -> com.mio.ui.task.TaskCenterPane(graph, Modifier.fillMaxSize()) { thread ->
            graph.threads.selectThread(thread.id)
            graph.shell.revealChat()
        }
        WorkbenchTab.GIT -> com.mio.ui.git.GitView(graph, Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 6.dp))
        WorkbenchTab.CHAT -> Unit
    }
}
