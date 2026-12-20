package com.deskone.ui.terminal

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.deskone.data.terminal.GuestPty
import com.deskone.motion.deskTween
import com.deskone.theme.*
import com.deskone.ui.chat.PopupCard
import com.deskone.ui.chat.PopupOption
import com.deskone.ui.components.*

@Composable
internal fun TerminalPicker(pty: GuestPty, current: GuestPty.State) {
    val palette = LocalDeskPalette.current
    var expanded by remember(current.workspaceId) { mutableStateOf(false) }
    var anchor by remember { mutableStateOf(Rect.Zero) }
    val sessions by pty.sessions.collectAsState()
    Row(BoundsReporter { anchor = it }.clickable { expanded = true }.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text("终端 ${current.number} · ${current.workspaceName}", color = palette.textSecondary,
            fontSize = DeskType.detail, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false))
        Text(" ⌄", color = palette.textMuted)
    }
    AnchoredPopup(expanded, { expanded = false }, anchor, Modifier.width(248.dp), alignEnd = false) {
        PopupCard {
            Column(Modifier.animateContentSize(deskTween(200))) {
                sessions.forEach { flow ->
                    key(flow) {
                        val state by flow.collectAsState()
                        val label = when (state.status) {
                            GuestPty.Status.IDLE -> "未启动"
                            GuestPty.Status.STARTING -> "正在启动"
                            GuestPty.Status.RUNNING -> "运行中"
                            GuestPty.Status.EXITED -> "已退出"
                            GuestPty.Status.FAILED -> "启动失败"
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.weight(1f)) {
                                PopupOption("终端 ${state.number} · Bash", label, current.sessionId == state.sessionId) {
                                    expanded = false
                                    pty.switchTerminal(state.sessionId)
                                }
                            }
                            if (sessions.size > 1) DeskIconButton(Icons.Rounded.Close, "关闭终端 ${state.number}",
                                { pty.closeTerminal(state.sessionId) }, size = 28.dp, iconSize = 15.dp)
                        }
                    }
                }
            }
        }
    }
}
