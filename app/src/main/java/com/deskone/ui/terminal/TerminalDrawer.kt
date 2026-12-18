package com.deskone.ui.terminal

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import com.deskone.ui.components.SpringReveal
import com.deskone.theme.DeskType

/** 底部可拉起终端抽屉；4:3 模式默认常驻展开。 */
@Composable
fun TerminalDrawer(graph: AppGraph, persistent: Boolean) {
    val palette = LocalDeskPalette.current
    val shell by graph.shell.state.collectAsState()
    val terminal by graph.terminal.state.collectAsState()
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
                    "TERMINAL · ${terminal.displayCwd}",
                    color = palette.textSecondary,
                    fontFamily = MonoFamily,
                    fontSize = DeskType.caption,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    if (open) "▾ 收起" else "▸ 展开",
                    color = palette.textMuted,
                    fontSize = DeskType.caption,
                )
            }
            SpringReveal(visible = open, stiffness = 260f) {
                TerminalAndroidHost(
                    graph = graph,
                    modifier = Modifier.fillMaxWidth().height(if (persistent) 150.dp else 176.dp),
                )
            }
        }
    }
}

@Composable
private fun TerminalAndroidHost(graph: AppGraph, modifier: Modifier = Modifier) {
    val state by graph.terminal.state.collectAsState()
    AndroidView(
        modifier = modifier,
        factory = { context -> TerminalNativeView(context) },
        update = { view ->
            view.render(
                output = state.output,
                cwd = state.displayCwd,
                running = state.running,
                onCommand = graph.terminal::run,
            )
        },
    )
}