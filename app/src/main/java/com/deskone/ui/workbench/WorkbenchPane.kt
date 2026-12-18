package com.deskone.ui.workbench

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.Icon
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deskone.AppGraph
import com.deskone.motion.deskTween
import com.deskone.state.WorkbenchTab
import com.deskone.theme.LocalDeskPalette
import com.deskone.ui.browser.BrowserTabPane
import com.deskone.ui.code.CodeTabPane
import com.deskone.ui.components.DeskDivider
import com.deskone.ui.components.DeskIconButton
import com.deskone.ui.office.OfficeTabPane
import com.deskone.ui.terminal.TerminalDrawer
import com.deskone.theme.DeskType
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Language

@Composable
fun WorkbenchPane(
    graph: AppGraph,
    modifier: Modifier = Modifier,
    terminalPersistent: Boolean = false,
) {
    val palette = LocalDeskPalette.current
    val shell by graph.shell.state.collectAsState()
    val active = shell.activeTab
    Column(modifier.background(palette.base)) {
        WorkbenchTabBar(graph, active)
        DeskDivider()
        Box(Modifier.weight(1f).fillMaxWidth()) {
            BrowserTabPane(
                graph = graph,
                modifier = if (active == WorkbenchTab.BROWSER) Modifier.fillMaxSize() else Modifier.size(0.dp),
            )
            if (active == WorkbenchTab.CODE) {
                CodeTabPane(graph, Modifier.fillMaxSize())
            }
            if (active == WorkbenchTab.OFFICE) {
                OfficeTabPane(graph, Modifier.fillMaxSize())
            }
        }
        TerminalDrawer(graph, persistent = terminalPersistent)
    }
}

@Composable
private fun WorkbenchTabBar(graph: AppGraph, active: WorkbenchTab) {
    val palette = LocalDeskPalette.current
    val shellState by graph.shell.state.collectAsState()
    val tabs = listOf(WorkbenchTab.BROWSER, WorkbenchTab.CODE, WorkbenchTab.OFFICE)
    val activeIndex = tabs.indexOf(active).coerceAtLeast(0)
    val indicator = remember { Animatable(activeIndex.toFloat()) }
    val tabWidth = 96.dp
    val tabWidthPx = with(LocalDensity.current) { tabWidth.toPx() }
    LaunchedEffect(activeIndex) {
        val v = indicator.velocity
        indicator.animateTo(activeIndex.toFloat(), deskTween(260), initialVelocity = v)
    }
    Row(Modifier.fillMaxWidth().height(42.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f).fillMaxHeight().clipToBounds()) {
            Row(Modifier.fillMaxHeight()) {
                tabs.forEach { tab ->
                    val selected = tab == active
                    Box(
                        modifier = Modifier.width(tabWidth).fillMaxHeight().clickable { graph.shell.selectTab(tab) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = when (tab) { WorkbenchTab.BROWSER -> Icons.Rounded.Language; WorkbenchTab.CODE -> Icons.Rounded.Code; WorkbenchTab.OFFICE -> Icons.Rounded.Description },
                                contentDescription = null,
                                tint = if (selected) palette.textPrimary else palette.textMuted,
                                modifier = Modifier.size(15.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = when (tab) { WorkbenchTab.BROWSER -> "浏览器"; WorkbenchTab.CODE -> "代码"; WorkbenchTab.OFFICE -> "文档" },
                                color = if (selected) palette.textPrimary else palette.textMuted,
                                fontSize = DeskType.body,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        }
                    }
                }
            }
            Box(
                Modifier
                    .align(Alignment.BottomStart)
                    .width(tabWidth)
                    .height(2.dp)
                    .graphicsLayer { translationX = indicator.value * tabWidthPx }
                    .background(palette.accent),
            )
        }
        DeskIconButton(
            icon = Icons.Rounded.Add,
            contentDescription = "新建浏览器标签",
            onClick = {
                graph.shell.selectTab(WorkbenchTab.BROWSER)
                graph.browser.newTab()
            },
            size = 30.dp,
            iconSize = 16.dp,
        )
        DeskIconButton(
            icon = Icons.Rounded.Terminal,
            contentDescription = "展开终端",
            onClick = { graph.shell.toggleTerminal() },
            selected = shellState.terminalOpen,
            size = 30.dp,
            iconSize = 16.dp,
        )
        DeskIconButton(
            icon = Icons.Rounded.Close,
            contentDescription = "收起工作台",
            onClick = { graph.shell.setWorkbench(false) },
            size = 30.dp,
            iconSize = 16.dp,
        )
        Spacer(Modifier.width(2.dp))
    }
}