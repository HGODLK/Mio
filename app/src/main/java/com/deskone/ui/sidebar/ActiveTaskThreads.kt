package com.deskone.ui.sidebar

import androidx.compose.runtime.*
import com.deskone.AppGraph

/** 父回合可能先结束，后台子任务仍需保留入口。 */
@Composable
internal fun activeTaskThreads(graph: AppGraph): Set<String> {
    val parents = graph.agent.runningThreads.collectAsState()
    val children = graph.agent.subagents.states.collectAsState()
    return remember(graph) {
        derivedStateOf { parents.value + children.value.filterValues { it.runningCount > 0 }.keys }
    }.value
}
