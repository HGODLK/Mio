package com.mio.ui.sidebar

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.dp
import com.mio.AppGraph
import com.mio.ui.chat.PopupCard
import com.mio.ui.chat.PopupOption
import com.mio.ui.components.AnchoredPopup
import com.mio.ui.components.BoundsReporter
import com.mio.ui.components.DeskIconButton
import com.mio.ui.settings.createUnnamedLocalWorkspace
import com.mio.ui.settings.rememberWorkspaceSystemFolderPicker
import com.mio.ui.storage.DeviceWorkspaceFlow

@Composable
internal fun SidebarWorkspaceHeading(graph: AppGraph) {
    var anchor by remember { mutableStateOf(Rect.Zero) }
    var expanded by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    val systemPicker = rememberWorkspaceSystemFolderPicker(graph) { picking = false }

    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        SidebarSectionHeading("工作区", Modifier.weight(1f))
        DeskIconButton(
            Icons.Rounded.Add, "新建工作区", { expanded = true },
            modifier = BoundsReporter { anchor = it }, selected = expanded,
            size = 30.dp, iconSize = 17.dp,
        )
    }
    AnchoredPopup(expanded, { expanded = false }, anchor, Modifier.width(206.dp)) {
        PopupCard {
            PopupOption("新建空白工作区", null, false, enabled = expanded) {
                expanded = false
                createUnnamedLocalWorkspace(graph)
                    .onSuccess { graph.threads.selectProject(it.id) }
                    .onFailure { graph.shell.showToast(it.message ?: "无法创建工作区") }
            }
            PopupOption("打开设备文件夹", null, false, enabled = expanded) {
                expanded = false
                picking = true
            }
            PopupOption("通过系统选择文件夹", null, false, enabled = expanded) {
                expanded = false
                systemPicker()
            }
        }
    }
    if (picking) DeviceWorkspaceFlow(
        graph = graph, onClose = { picking = false }, onBound = { picking = false },
        embedded = false, onSystemPick = systemPicker, modifier = Modifier.fillMaxSize(),
    )
}
