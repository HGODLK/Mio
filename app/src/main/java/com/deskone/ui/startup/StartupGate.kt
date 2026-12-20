package com.deskone.ui.startup

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deskone.state.initialization.AgentInitializationState
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette

/** 仅就绪后挂载工作台，配置和失败恢复不依赖工作台。 */
@Composable
fun StartupGate(
    launchStart: Long,
    state: AgentInitializationState,
    revealed: Boolean,
    slowHint: Boolean,
    light: Boolean,
    onRetry: () -> Unit,
    onOpenSettings: () -> Unit,
    onViewLogs: () -> Unit,
    onCancel: () -> Unit,
    onRevealed: () -> Unit,
    content: @Composable () -> Unit,
) {
    val ready = state is AgentInitializationState.Ready
    val exit = remember { Animatable(if (revealed) 815f else 0f) }
    val lastStatus = remember { mutableStateOf("正在初始化") }
    LaunchedEffect(ready, state.takeUnless { ready }, revealed) {
        if (revealed) return@LaunchedEffect
        if (ready) {
            if (com.deskone.motion.DeskMotionDurationScale.reduceMotion) exit.snapTo(815f)
            else exit.animateTo(815f, tween(815, easing = androidx.compose.animation.core.LinearEasing))
            onRevealed()
        } else {
            exit.snapTo(0f)
            if (state !is AgentInitializationState.Failed) lastStatus.value = state.launchLabel()
            if (state == AgentInitializationState.ConfigurationRequired) onOpenSettings()
        }
    }
    Box(Modifier.fillMaxSize().then(if (revealed) Modifier else Modifier.background(launchBackground(light)))) {
        if (ready || revealed) {
            Box(Modifier.fillMaxSize().graphicsLayer {
                val show = if (revealed) 1f else ease((exit.value - 355) / 460)
                alpha = show
                translationY = (1f - show) * 12.dp.toPx()
            }) { content() }
        }
        if (!revealed) {
            Box(Modifier.fillMaxSize().pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) awaitPointerEvent().changes.forEach { it.consume() }
                }
            }, contentAlignment = Alignment.Center) {
                when (state) {
                    is AgentInitializationState.Failed -> InitErrorCard(state, onRetry, onOpenSettings, onViewLogs)
                    AgentInitializationState.ConfigurationRequired -> Text(
                        "配置 Agent 和模型服务", Modifier.clickable(onClick = onOpenSettings).padding(16.dp),
                        color = LocalDeskPalette.current.accent,
                    )
                    else -> MioLaunch(launchStart, light, lastStatus.value, { exit.value },
                        onCancel = if (slowHint && !ready) onCancel else null)
                }
            }
        }
    }
}

@Composable
private fun InitErrorCard(
    state: AgentInitializationState.Failed,
    onRetry: () -> Unit,
    onOpenSettings: () -> Unit,
    onViewLogs: () -> Unit,
) {
    val palette = LocalDeskPalette.current
    Column(
        Modifier
            .widthIn(max = 440.dp)
            .padding(horizontal = 24.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(palette.base)
            .border(1.dp, palette.border, RoundedCornerShape(22.dp))
            .padding(horizontal = 22.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Mio 初始化失败", color = palette.textPrimary, fontSize = DeskType.title, fontWeight = FontWeight.SemiBold)
        Text(state.reason, color = palette.textSecondary, fontSize = DeskType.detail, lineHeight = 21.sp, textAlign = TextAlign.Start)
        if (!state.retryable) {
            Text("这项配置无法仅靠重试恢复，请先在设置中完成配置。", color = palette.textMuted, fontSize = DeskType.caption)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
            if (state.retryable) {
                StartupAction("重试", primary = true, onClick = onRetry)
            }
            StartupAction("打开设置", primary = !state.retryable, onClick = onOpenSettings)
            StartupAction("查看日志", primary = false, onClick = onViewLogs)
        }
    }
}

@Composable
private fun StartupAction(label: String, primary: Boolean, onClick: () -> Unit) {
    val palette = LocalDeskPalette.current
    Text(
        label,
        color = if (primary) palette.onAccent else palette.textPrimary,
        fontSize = DeskType.detail,
        fontWeight = if (primary) FontWeight.SemiBold else FontWeight.Normal,
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (primary) palette.accent else palette.low)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 9.dp),
    )
}
