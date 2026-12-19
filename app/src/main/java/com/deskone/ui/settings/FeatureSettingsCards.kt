package com.deskone.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deskone.AppGraph
import com.deskone.theme.LocalDeskPalette

/**
 * 新增功能设置卡片的共用部件。
 *
 * 全盘挂载与原生系统提示词都需要重启 Agent 主机才能生效，共用控制器里的
 * runtimeRestartPending：有回复在跑时按钮禁用并说明回合结束后自动重启；
 * 空闲时由控制器自动重启，也可以点“立即重启”马上应用。
 */
@Composable
internal fun RuntimeRestartNotice(graph: AppGraph, modifier: Modifier = Modifier) {
    val palette = LocalDeskPalette.current
    val pending by graph.features.runtimeRestartPending.collectAsState()
    val runningThreads by graph.agent.runningThreads.collectAsState()
    val engine by graph.engine.status.collectAsState()
    if (!pending) return
    val busy = runningThreads.isNotEmpty()
    // applyPendingRestart 只在主机处于 running 阶段时执行；启动/停止途中由控制器在进入运行态后自动应用。
    val canRestartNow = !busy && engine.phase == "running"
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(palette.low)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = "等待 Agent 主机重启生效",
                color = palette.approval,
                fontSize = SettingsType.body,
                fontWeight = FontWeight.SemiBold,
                lineHeight = SettingsType.bodyLine,
            )
            Text(
                text = when {
                    busy -> "当前回复结束后自动重启"
                    !canRestartNow -> "Agent 主机启动后自动生效"
                    else -> "空闲时会自动重启，也可以立即重启"
                },
                color = palette.textSecondary,
                fontSize = SettingsType.secondary,
                lineHeight = SettingsType.secondaryLine,
            )
        }
        Spacer(Modifier.width(8.dp))
        SettingsChoice(
            label = "立即重启",
            selected = false,
            onClick = { graph.features.applyPendingRestart() },
            enabled = canRestartNow,
        )
    }
}