package com.mio.ui.terminal

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.dp
import com.mio.data.terminal.GuestPty
import com.mio.data.terminal.TerminalConfig
import com.mio.motion.deskTween
import com.mio.theme.*
import com.mio.ui.chat.PopupCard
import com.mio.ui.chat.PopupDivider
import com.mio.ui.chat.PopupHeading
import com.mio.ui.chat.PopupOption
import com.mio.ui.components.*
import com.mio.ui.workbench.WindowChip

/** 终端页签：未选中时切到终端，选中后显示当前会话名，再点一次选择会话。 */
@Composable
internal fun TerminalTab(pty: GuestPty, selected: Boolean, modifier: Modifier = Modifier, onSelect: () -> Unit) {
    val current by pty.state.collectAsState()
    var expanded by remember(current.workspaceId) { mutableStateOf(false) }
    var anchor by remember { mutableStateOf(Rect.Zero) }
    Box(modifier.then(BoundsReporter { anchor = it })) {
        WindowChip(if (selected && current.sessionId.isNotEmpty()) "终端 ${current.number} ⌄" else "终端", selected) {
            if (selected && current.sessionId.isNotEmpty()) expanded = true else onSelect()
        }
        AnchoredPopup(expanded, { expanded = false }, anchor, Modifier.width(248.dp), alignEnd = false) {
            PopupCard { TerminalSessions(pty, current) { expanded = false } }
        }
    }
}

@Composable
private fun TerminalSessions(pty: GuestPty, current: GuestPty.State, onDone: () -> Unit) {
    val palette = LocalDeskPalette.current
    val sessions by pty.sessions.collectAsState()
    PopupHeading(current.workspaceName)
    Box {
        val active = remember(sessions, current.sessionId) { sessions.indexOfFirst { it.value.sessionId == current.sessionId } }
        val top by animateDpAsState((active.coerceAtLeast(0) * 52 + 10).dp, deskTween(200), label = "当前终端")
        if (active >= 0) Box(Modifier.offset(y = top).size(3.dp, 32.dp).background(palette.accent, CircleShape))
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
                                onDone()
                            }).padding(start = 12.dp), verticalArrangement = Arrangement.Center) {
                            Text("终端 ${state.number} · Bash", fontSize = DeskType.detail,
                                color = if (selected) palette.accent else palette.textPrimary)
                            Text(label, color = palette.textMuted, fontSize = DeskType.caption)
                        }
                        if (sessions.size > 1) DeskIconButton(Icons.Rounded.Close, "关闭终端 ${state.number}",
                            { pty.closeTerminal(state.sessionId) }, size = 34.dp, iconSize = 15.dp)
                    }
                }
            }
        }
    }
}

/** “更多”菜单里的终端操作；执行后由 [act] 收起菜单。 */
@Composable
internal fun TerminalMenuItems(pty: GuestPty, act: (() -> Unit) -> Unit) {
    val state by pty.state.collectAsState()
    val owner = state.sessionId
    PopupOption("重启终端", null, false, enabled = owner.isNotEmpty()) { act { pty.restart(owner) } }
    PopupOption("结束会话", null, false, enabled = state.alive && owner.isNotEmpty()) { act { pty.terminate(owner) } }
    PopupDivider()
    // 字号常需连续调整，点按后菜单保持打开。
    PopupOption("增大字号", null, false, enabled = owner.isNotEmpty() && state.fontSizeSp < TerminalConfig.MAX_FONT_SP) { pty.setFontSize(owner, state.fontSizeSp + 1) }
    PopupOption("减小字号", null, false, enabled = owner.isNotEmpty() && state.fontSizeSp > TerminalConfig.MIN_FONT_SP) { pty.setFontSize(owner, state.fontSizeSp - 1) }
    PopupDivider()
}
