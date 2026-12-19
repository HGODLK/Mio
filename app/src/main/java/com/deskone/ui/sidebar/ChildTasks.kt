package com.deskone.ui.sidebar

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.deskone.AppGraph
import com.deskone.core.model.ChatThread
import com.deskone.state.orderSubagentsForTasks
import com.deskone.state.subagentStatusLabel
import com.deskone.state.subagentTone
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import com.deskone.ui.chat.SubagentStatusDot

/** 父回合可能先结束，后台子任务仍需保留入口。 */
@Composable
internal fun activeTaskThreads(graph: AppGraph): Set<String> {
    val parents = graph.agent.runningThreads.collectAsState()
    val children = graph.agent.subagents.states.collectAsState()
    return remember(graph) {
        derivedStateOf { parents.value + children.value.filterValues { it.runningCount > 0 }.keys }
    }.value
}

@Composable
internal fun ChildTasks(graph: AppGraph, thread: ChatThread, onlyRunning: Boolean, onJump: () -> Unit) {
    val states by graph.agent.subagents.states.collectAsState()
    val children = states[thread.id]?.items ?: return
    val caps by graph.agent.threadCapabilities.collectAsState()
    val palette = LocalDeskPalette.current
    orderSubagentsForTasks(children).forEach { child ->
        if (onlyRunning && !child.running && !child.hasPendingAuthorization) return@forEach
        key(child.agentId) {
            Row(
                Modifier.fillMaxWidth().clickable {
                    onJump()
                    graph.agent.selectSubagent(thread.id, child.agentId)
                }.padding(start = 20.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SubagentStatusDot(subagentTone(child))
                Column(Modifier.weight(1f)) {
                    Text(child.displayName, color = palette.textPrimary, fontSize = DeskType.detail,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(subagentStatusLabel(child), color = palette.textSecondary, fontSize = DeskType.caption)
                }
                if (child.running && caps[thread.id]?.subagents == true) {
                    SidebarTextAction("停止", color = palette.danger) {
                        graph.agent.stopSubagent(thread.id, child.agentId)
                    }
                }
            }
        }
    }
}
