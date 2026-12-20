package com.deskone.ui.workbench

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.deskone.AppGraph
import com.deskone.state.WorkbenchTab
import com.deskone.theme.*
import com.deskone.ui.browser.BrowserTabPane
import com.deskone.ui.code.CodeTabPane
import com.deskone.ui.components.*
import com.deskone.ui.office.OfficeTabPane
import com.deskone.ui.terminal.TerminalDrawer

@Composable
fun WorkbenchPane(graph: AppGraph, modifier: Modifier = Modifier) {
    val shell by graph.shell.state.collectAsState()
    val tab = shell.activeTab
    Column(modifier.deskPanel()) {
        PhoneTabContent(tab) {
            Column(Modifier.fillMaxSize()) {
                if (tab == WorkbenchTab.TERMINAL) {
                    ToolPane(graph, tab, onClose = { graph.shell.setWorkbench(false) })
                } else {
                    Row(Modifier.height(36.dp).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(tab.label, Modifier.weight(1f), color = LocalDeskPalette.current.textPrimary, fontSize = DeskType.detail)
                        DeskIconButton(Icons.Rounded.Close, "关闭窗口", { graph.shell.setWorkbench(false) })
                    }
                    ToolPane(graph, tab)
                }
            }
        }
    }
}

@Composable
internal fun ToolPane(
    graph: AppGraph,
    tab: WorkbenchTab,
    drag: Modifier = Modifier,
    onClose: (() -> Unit)? = null,
) {
    when (tab) {
        WorkbenchTab.CODE -> CodeTabPane(graph, Modifier.fillMaxSize())
        WorkbenchTab.BROWSER -> BrowserTabPane(graph, Modifier.fillMaxSize())
        WorkbenchTab.DOCUMENTS -> OfficeTabPane(graph, Modifier.fillMaxSize(), documents = true)
        WorkbenchTab.OFFICE -> OfficeTabPane(graph, Modifier.fillMaxSize())
        WorkbenchTab.TERMINAL -> TerminalDrawer(
            graph = graph,
            persistent = true,
            dragModifier = drag,
            onClose = onClose,
        )
        WorkbenchTab.CHAT -> Unit
    }
}
