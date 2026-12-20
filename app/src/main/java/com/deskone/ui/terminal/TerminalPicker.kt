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
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.selectable
import androidx.compose.animation.core.animateDpAsState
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
            Box(Modifier.animateContentSize(deskTween(200))) {
                val active = sessions.indexOfFirst { it.value.sessionId == current.sessionId }
                val top by animateDpAsState((active.coerceAtLeast(0) * 52 + 10).dp, deskTween(200), label = "当前终端")
                if (active >= 0) Box(Modifier.offset(y = top).size(3.dp, 32.dp)
                    .background(palette.accent, androidx.compose.foundation.shape.CircleShape))
                Column {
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
                                val selected = state.sessionId == current.sessionId
                                Column(Modifier.weight(1f).height(52.dp).selectable(selected, interactionSource = null,
                                    indication = null, onClick = {
                                        pty.switchTerminal(state.sessionId)
                                        expanded = false
                                    }).padding(start = 12.dp), verticalArrangement = Arrangement.Center) {
                                    Text("终端 ${state.number} · Bash", fontSize = DeskType.detail,
                                        color = if (selected) palette.accent else palette.textPrimary)
                                    Text(label, color = palette.textMuted, fontSize = DeskType.caption)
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
}
