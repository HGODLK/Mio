package com.deskone.ui.workbench

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.deskone.AppGraph
import com.deskone.state.WorkbenchTab
import com.deskone.motion.deskTween
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import com.deskone.ui.browser.BrowserTabPane
import com.deskone.ui.code.CodeTabPane
import com.deskone.ui.components.DeskDivider
import com.deskone.ui.components.DeskIconButton
import com.deskone.ui.office.OfficeTabPane
import com.deskone.ui.terminal.TerminalDrawer

/**
 * 右侧面板：文件、浏览器、文档，按需从顶栏打开。
 * 只组合当前这一页；浏览器不再在后台以 0 尺寸常驻，WebView 实例由 BrowserController 保留，切回来页面还在。
 * 终端只在打开时出现，不再常驻一条路径栏。
 */
@Composable
fun WorkbenchPane(
    graph: AppGraph,
    modifier: Modifier = Modifier,
    terminalPersistent: Boolean = false,
) {
    val palette = LocalDeskPalette.current
    val shell by graph.shell.state.collectAsState()
    val active = shell.activeTab
    // 不同时组合两套重量级页面：切换时只保留当前页并做短淡入/位移动画，WebView/编辑器/文档解析器不重复创建。
    val reveal = remember { Animatable(1f) }
    LaunchedEffect(active) {
        reveal.snapTo(0.82f)
        reveal.animateTo(1f, deskTween(180))
    }
    Column(modifier.clipToBounds().background(palette.base)) {
        PanelTabBar(graph, active, terminalOpen = shell.terminalOpen)
        DeskDivider()
        Box(Modifier.weight(1f).fillMaxWidth().clipToBounds().graphicsLayer {
            alpha = reveal.value
            translationX = (1f - reveal.value) * 10.dp.toPx()
        }) {
            when (active) {
                WorkbenchTab.CODE -> CodeTabPane(graph, Modifier.fillMaxSize())
                WorkbenchTab.BROWSER -> BrowserTabPane(graph, Modifier.fillMaxSize())
                WorkbenchTab.OFFICE -> OfficeTabPane(graph, Modifier.fillMaxSize())
            }
        }
        androidx.compose.animation.AnimatedVisibility(
            visible = shell.terminalOpen,
            enter = androidx.compose.animation.expandVertically(deskTween(240)) + androidx.compose.animation.fadeIn(deskTween(160)),
            exit = androidx.compose.animation.shrinkVertically(deskTween(190)) + androidx.compose.animation.fadeOut(deskTween(140)),
        ) {
            TerminalDrawer(graph, persistent = terminalPersistent)
        }
    }
}

@Composable
private fun PanelTabBar(graph: AppGraph, active: WorkbenchTab, terminalOpen: Boolean) {
    val palette = LocalDeskPalette.current
    Row(
        modifier = Modifier.fillMaxWidth().height(44.dp).padding(start = 8.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(palette.low).padding(2.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            WorkbenchTab.entries.forEach { tab ->
                val selected = tab == active
                val tabBackground by animateColorAsState(if (selected) palette.high else Color.Transparent, deskTween(180), label = "工作台页签背景")
                Box(
                    modifier = Modifier
                        .height(28.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(tabBackground)
                        .clickable { graph.shell.selectTab(tab) }
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        tab.label,
                        color = if (selected) palette.textPrimary else palette.textMuted,
                        fontSize = DeskType.detail,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    )
                }
            }
        }
        Spacer(Modifier.weight(1f))
        DeskIconButton(
            icon = Icons.Rounded.Terminal,
            contentDescription = if (terminalOpen) "收起终端" else "打开终端",
            onClick = { graph.shell.toggleTerminal() },
            selected = terminalOpen,
            size = 30.dp,
            iconSize = 16.dp,
        )
        DeskIconButton(
            icon = Icons.Rounded.Close,
            contentDescription = "收起面板",
            onClick = { graph.shell.setWorkbench(false) },
            size = 30.dp,
            iconSize = 16.dp,
        )
        Spacer(Modifier.width(2.dp))
    }
}
