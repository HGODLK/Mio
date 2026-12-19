package com.deskone.ui.startup

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deskone.motion.deskTween
import com.deskone.state.initialization.AgentInitializationState
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import kotlinx.coroutines.launch

private val StartupEasing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
private val MaskLight = Color(0xFFF7F8FA)
private val MaskDark = Color(0xFF121314)

/**
 * 启动遮罩门禁：初始化未就绪前只显示纯色遮罩并吞掉所有输入；
 * Ready 后等工作台首帧布局完成，再按 260ms/220ms 同时淡入工作台、淡出遮罩。
 * 不设计启动动画、Logo、加载圈或延迟。
 */
@Composable
fun StartupGate(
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
    if (revealed) {
        content()
        return
    }
    val palette = LocalDeskPalette.current
    val maskColor = if (light) MaskLight else MaskDark
    val canReveal = state is AgentInitializationState.Ready || state == AgentInitializationState.ConfigurationRequired
    val contentAlpha = remember { Animatable(0f) }
    val maskAlpha = remember { Animatable(1f) }
    val overlayFocus = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    var animating by remember { mutableStateOf(false) }

    LaunchedEffect(canReveal) {
        if (!canReveal) return@LaunchedEffect
        // 工作台先以透明度 0 完成首帧布局，再启动淡入，避免首帧跳变。
        withFrameNanos { }
        withFrameNanos { }
        animating = true
        val fadeIn = launch { contentAlpha.animateTo(1f, tween(260, easing = StartupEasing)) }
        val fadeOut = launch { maskAlpha.animateTo(0f, tween(220, easing = StartupEasing)) }
        fadeIn.join()
        fadeOut.join()
        onRevealed()
    }

    LaunchedEffect(canReveal, state) {
        if (canReveal && state == AgentInitializationState.ConfigurationRequired) {
            // 等 LaunchedEffect(canReveal) 完成淡入并标记 revealed 后再打开设置，避免重复触发。
            kotlinx.coroutines.delay(300)
            if (state == AgentInitializationState.ConfigurationRequired) onOpenSettings()
        }
    }

    LaunchedEffect(canReveal) {
        if (!canReveal) runCatching { overlayFocus.requestFocus() }
    }

    Box(Modifier.fillMaxSize()) {
        if (canReveal) {
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = contentAlpha.value }) { content() }
        }
        // 遮罩消失前始终盖在最上层，吞掉指针与键盘，工作台无法提前接收输入。
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = maskAlpha.value }
                .background(maskColor)
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            event.changes.forEach { it.consume() }
                        }
                    }
                }
                .focusRequester(overlayFocus)
                .focusable()
                .onPreviewKeyEvent { true },
            contentAlignment = Alignment.Center,
        ) {
            when {
                state is AgentInitializationState.Failed -> InitErrorCard(state, onRetry, onOpenSettings, onViewLogs)
                slowHint && !animating -> SlowHint(onCancel)
            }
        }
    }
}

@Composable
private fun SlowHint(onCancel: () -> Unit) {
    val palette = LocalDeskPalette.current
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("正在初始化 DeskOne…", color = palette.textSecondary, fontSize = DeskType.detail)
        Text(
            "取消",
            color = palette.accent,
            fontSize = DeskType.detail,
            modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onCancel).padding(horizontal = 14.dp, vertical = 6.dp),
        )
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
        Text("DeskOne 初始化失败", color = palette.textPrimary, fontSize = DeskType.title, fontWeight = FontWeight.SemiBold)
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
