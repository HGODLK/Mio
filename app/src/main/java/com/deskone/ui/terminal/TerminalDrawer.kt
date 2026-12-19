package com.deskone.ui.terminal

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.deskone.AppGraph
import com.deskone.theme.LocalDeskPalette
import com.deskone.theme.MonoFamily
import com.deskone.ui.components.DeskDivider
import com.deskone.theme.DeskType

/** 底部可拉起终端抽屉；4:3 模式默认常驻展开。 */
@Composable
fun TerminalDrawer(graph: AppGraph, persistent: Boolean) {
    val palette = LocalDeskPalette.current
    val shell by graph.shell.state.collectAsState()
    val terminal by graph.terminal.state.collectAsState()
    val pty by graph.pty.state.collectAsState()
    val open = shell.terminalOpen

    Box(Modifier.fillMaxWidth().background(androidx.compose.ui.graphics.Color(0xFF0D0E0F))) {
        androidx.compose.foundation.layout.Column(Modifier.fillMaxWidth()) {
            DeskDivider(color = palette.subtle)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(32.dp)
                    .background(palette.low)
                    .clickable { graph.shell.toggleTerminal() }
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(">_", color = palette.cdp, fontFamily = MonoFamily, fontSize = DeskType.caption, fontWeight = FontWeight.Bold)
                androidx.compose.foundation.layout.Spacer(Modifier.padding(horizontal = 4.dp))
                Text(
                    if (pty == null) "快速命令 · ${terminal.displayCwd}" else "Bash · PTY",
                    color = palette.textSecondary,
                    fontFamily = MonoFamily,
                    fontSize = DeskType.caption,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
                fun send(text: String) {
                    if (!graph.pty.send(terminal.projectId, text)) graph.shell.showToast("终端未连接或输入队列已满")
                }
                if (pty?.alive == true) {
                    TerminalAction("中断") { send("\u0003") }
                    TerminalAction("EOF") { send("\u0004") }
                } else {
                    TerminalAction(if (pty == null) "启动 Bash" else "重启") { graph.pty.start() }
                }
                if (pty != null) TerminalAction("结束") { graph.pty.close() }
                Text(
                    if (open) "▾ 收起" else "▸ 展开",
                    color = palette.textMuted,
                    fontSize = DeskType.caption,
                )
            }
            androidx.compose.runtime.key(terminal.projectId, pty != null) {
                TerminalAndroidHost(
                    graph = graph,
                    modifier = Modifier.fillMaxWidth().then(if (persistent) Modifier.fillMaxHeight() else Modifier.height(if (pty != null) 256.dp else 176.dp)),
                )
            }
        }
    }
}

@Composable
private fun TerminalAndroidHost(graph: AppGraph, modifier: Modifier = Modifier) {
    val state by graph.terminal.state.collectAsState()
    val pty by graph.pty.state.collectAsState()
    AndroidView(
        modifier = modifier,
        factory = { context -> TerminalNativeView(context) },
        update = { view ->
            val session = pty
            view.interactive = session != null
            view.sendControl = { graph.pty.send(state.projectId, it) }
            view.render(
                output = session?.output ?: state.output,
                history = if (session == null) state.history else emptyList(),
                running = if (session == null) state.running else !session.alive,
                onCommand = { line ->
                    if (session == null) graph.terminal.run(line)
                    else if (!graph.pty.send(state.projectId, line + "\n")) graph.shell.showToast("终端未连接或输入队列已满")
                },
            )
        },
    )
}
@Composable
private fun TerminalAction(label: String, action: () -> Unit) {
    Text(label, Modifier.clickable(onClick = action).padding(horizontal = 8.dp, vertical = 6.dp),
        color = LocalDeskPalette.current.textPrimary, fontSize = DeskType.caption)
}
