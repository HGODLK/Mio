package com.mio.ui.permission

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import com.mio.AppGraph
import com.mio.state.SettingsSection

/** 审批卡片的公共动作。卡片散布在主对话、工具块和子代理里，统一从这里取，不逐层传参。 */
internal class GateActions(
    val offersSession: (String) -> Boolean,
    val allowSession: (String) -> Unit,
    val openSettings: () -> Unit,
)

internal val LocalGateActions = staticCompositionLocalOf<GateActions?> { null }

@Composable
internal fun GateActionsHost(graph: AppGraph, content: @Composable () -> Unit) {
    val actions = remember(graph) {
        GateActions(graph.agent.autoApproval::offersSession, graph.agent.autoApproval::allowSession) {
            graph.shell.openSettings(SettingsSection.PERMISSIONS)
        }
    }
    CompositionLocalProvider(LocalGateActions provides actions, content = content)
}

/** “本会话无需询问”与权限设置入口；计划确认类请求只保留设置入口。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun GateSessionRow(gate: String) {
    val actions = LocalGateActions.current ?: return
    FlowRow {
        if (remember(gate) { actions.offersSession(gate) }) {
            TextButton({ actions.allowSession(gate) }) { Text("本会话无需询问") }
        }
        TextButton(actions.openSettings) { Text("权限设置") }
    }
}
