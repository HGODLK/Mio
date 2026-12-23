package com.mio.ui.settings

import androidx.compose.runtime.*
import com.mio.AppGraph
import com.mio.engine.EngineStatus
import com.mio.engine.runtime.RecoveryStage

/** 重装被中断后的阶段、结果与重试入口；进度来自磁盘标记，不做估算。 */
@Composable
internal fun RuntimeRecovery(graph: AppGraph, status: EngineStatus) {
    val retained = remember { mutableStateOf(status) }
    if (status.recovery != null) SideEffect { retained.value = status }
    SettingsReveal(visible = status.recovery != null) {
        val shown = if (status.recovery != null) status else retained.value
        val stage = shown.recovery ?: return@SettingsReveal
        val working = shown.phase in setOf("installing", "starting", "stopping")
        SettingsRow(
            title = when {
                stage == RecoveryStage.RESTORED -> "环境重装完成"
                working -> "正在重装环境"
                else -> "环境重装未完成"
            },
            subtitle = stage.label + (shown.error?.takeIf { !working && stage != RecoveryStage.RESTORED }?.let { "\n" + it } ?: ""),
            trailing = if (working || stage == RecoveryStage.RESTORED) null else {
                { SettingsChoice("继续重装", true, { graph.settings.installRuntime() }) }
            },
        )
    }
}
