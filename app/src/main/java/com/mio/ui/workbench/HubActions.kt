package com.mio.ui.workbench

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.mio.AppGraph
import com.mio.motion.deskTween
import com.mio.state.SettingsSection
import com.mio.state.WorkbenchTab
import com.mio.ui.chat.PopupCard
import com.mio.ui.chat.PopupOption
import com.mio.ui.components.AnchoredPopup
import com.mio.ui.components.BoundsReporter
import com.mio.ui.components.DeskIconButton
import com.mio.ui.terminal.TerminalMenuItems
import kotlinx.coroutines.launch

/** “终端与设备”右侧的固定按钮：终端页可新建，其余操作收进“更多”。 */
@Composable
internal fun HubActions(graph: AppGraph, page: WorkbenchTab) {
    if (page == WorkbenchTab.TERMINAL) NewTerminalButton(graph)
    var open by remember(page) { mutableStateOf(false) }
    var anchor by remember { mutableStateOf(Rect.Zero) }
    fun act(action: () -> Unit) { open = false; action() }
    Box(BoundsReporter { anchor = it }) { DeskIconButton(Icons.Rounded.MoreHoriz, "更多操作", { open = true }, size = 34.dp, iconSize = 17.dp) }
    AnchoredPopup(open, { open = false }, anchor, Modifier.width(188.dp)) {
        PopupCard {
            if (page == WorkbenchTab.TERMINAL) TerminalMenuItems(graph.pty, ::act)
            PopupOption("权限管理", null, false) { act { graph.shell.openSettings(SettingsSection.PERMISSIONS) } }
        }
    }
}

@Composable
private fun NewTerminalButton(graph: AppGraph) {
    val state by graph.pty.state.collectAsState()
    val scope = rememberCoroutineScope()
    // 加号轻转半圈，确认点击已受理；图标本身对称，退回 0° 不产生视觉跳变。
    val spin = remember { Animatable(0f) }
    Box(Modifier.graphicsLayer { rotationZ = spin.value }) {
        DeskIconButton(Icons.Rounded.Add, "新建独立终端", {
            scope.launch {
                spin.snapTo(0f)
                spin.animateTo(180f, deskTween(280))
            }
            graph.pty.newTerminal()
        }, enabled = state.sessionId.isNotEmpty(), size = 34.dp, iconSize = 17.dp)
    }
}
