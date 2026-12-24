package com.mio.ui.terminal

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.mio.AppGraph
import com.mio.data.terminal.GuestPty
import com.mio.data.terminal.TerminalConfig
import com.mio.motion.deskTween
import com.mio.theme.DeskType
import com.mio.theme.LocalDeskPalette
import com.mio.theme.MonoFamily
import com.termux.terminal.TerminalSession
import com.termux.view.TerminalView
import kotlin.math.roundToInt

private val TerminalBackground = Color(TerminalConfig.TERMINAL_BACKGROUND)
private val TerminalForeground = Color(TerminalConfig.TERMINAL_FOREGROUND)

/** 交互式终端面板。标题、会话选择和更多操作在“终端与设备”的页签栏。 */
@Composable
fun TerminalDrawer(graph: AppGraph) {
    val state by graph.pty.state.collectAsState()
    TerminalBody(graph, state, Modifier.fillMaxSize().background(TerminalBackground))
}

@Composable
private fun TerminalBody(
    graph: AppGraph,
    state: GuestPty.State,
    modifier: Modifier = Modifier,
) {
    val owner = state.sessionId
    // 首次打开当前工作区的终端卡片时自动启动 Bash；已退出/结束/失败的会话不会自动重开。
    LaunchedEffect(owner) {
        if (owner.isNotEmpty()) graph.pty.ensureStarted(owner)
    }
    val generation = state.generation
    var client by remember(owner, generation) { mutableStateOf<DeskTerminalViewClient?>(null) }
    val session = remember(owner, generation) { graph.pty.terminalSession(owner, generation) }
    // TerminalView 按物理像素计算字号/行高/列行：这里必须用设备真实 density 与系统 fontScale，
    // 不能用被“整体界面缩放”放大后的 LocalDensity，否则界面缩放会改变终端实际字号和 PTY 列行。
    val context = LocalContext.current
    val deviceDensity = context.resources.displayMetrics.density
    // 系统配置（含系统字体缩放）变化时需要重组，不能用 LocalContext.resources 手读 Configuration。
    val deviceFontScale = LocalConfiguration.current.fontScale
    val textSizePx = remember(state.fontSizeSp, deviceDensity, deviceFontScale) {
        TerminalDimensions.fontSizePx(state.fontSizeSp, deviceDensity, deviceFontScale)
    }
    // 占位文字与真实终端使用同一套物理密度，避免缩放档位下启动占位和 TerminalView 字号不一致。
    val placeholderDensity = remember(deviceDensity, deviceFontScale) { Density(deviceDensity, deviceFontScale) }

    Column(modifier) {
        Box(Modifier.fillMaxWidth().weight(1f)) {
            if (owner.isEmpty() || session == null) {
                // 无会话时展示状态占位：等待工作区 / 正在连接 / 启动失败可重试 / 已结束可重启。
                TerminalStatusTransition(
                    stateKey = Triple(owner, state.status, state.error),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    CompositionLocalProvider(LocalDensity provides placeholderDensity) {
                        TerminalPlaceholder(
                            state = state,
                            owner = owner,
                            onStart = { if (owner.isNotEmpty()) graph.pty.start(owner) },
                            modifier = Modifier.fillMaxSize().padding(TerminalConfig.CONTENT_PADDING_DP.dp),
                        )
                    }
                }
            } else {
                key(owner, generation) {
                    TerminalAndroidHost(
                        graph = graph,
                        owner = owner,
                        generation = generation,
                        session = session,
                        textSizePx = textSizePx,
                        modifier = Modifier.fillMaxSize(),
                        onClient = { client = it },
                    )
                }
            }
            androidx.compose.animation.AnimatedVisibility(client?.selecting == true, Modifier.align(Alignment.BottomEnd).padding(12.dp),
                enter = androidx.compose.animation.fadeIn(deskTween(140)), exit = androidx.compose.animation.fadeOut(deskTween(110))) {
                com.mio.ui.QuoteHandle("引用到对话") {
                    client?.takeSelection()?.let { text ->
                        com.mio.ui.quote.QuotePayload(listOf(com.mio.ui.quote.QuoteItem.Snippet(null, "终端 ${state.number}", "终端 ${state.number}（${state.workspaceName}）的输出", text)))
                    }
                }
            }
            if (session != null) {
                // 已有会话时只在边缘叠加紧凑状态条，不遮挡终端输出、不重建 TerminalView。
                TerminalSessionStatusOverlay(
                    state = state,
                    onStart = { if (owner.isNotEmpty()) graph.pty.start(owner) },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        TerminalKeys(client)
    }
}

/** 无会话时的状态占位内容（深色背景，使用真实物理密度排版）。 */
@Composable
private fun TerminalPlaceholder(
    state: GuestPty.State,
    owner: String,
    onStart: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val textStyle = androidx.compose.ui.text.TextStyle(
        color = TerminalForeground,
        fontFamily = MonoFamily,
        fontSize = state.fontSizeSp.sp,
        lineHeight = (state.fontSizeSp * TerminalConfig.LINE_HEIGHT_MULTIPLIER).sp,
    )
    Column(modifier, verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp)) {
        when {
            owner.isEmpty() -> Text("等待工作区就绪…", style = textStyle.copy(color = TerminalForeground.copy(alpha = 0.55f)))
            state.status == GuestPty.Status.FAILED -> {
                Text("终端启动失败：${state.error ?: "未知错误"}", style = textStyle)
                TerminalStatusButton("重试启动", onStart)
            }
            state.status == GuestPty.Status.EXITED -> {
                Text("终端会话已结束", style = textStyle)
                TerminalStatusButton("重新启动", onStart)
            }
            else -> Text(
                if (state.generation > 1) "正在重启终端…" else "正在连接终端…",
                style = textStyle.copy(color = TerminalForeground.copy(alpha = 0.8f)),
            )
        }
    }
}

@Composable
private fun TerminalStatusButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    TerminalPressBox(
        onClick = onClick,
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(TerminalForeground.copy(alpha = 0.14f)),
    ) {
        Text(
            label,
            color = TerminalForeground,
            fontFamily = MonoFamily,
            fontSize = DeskType.detail,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

/** 已有会话时的状态覆盖层：顶部连接/重启提示，底部启动失败或会话结束操作条。 */
@Composable
private fun TerminalSessionStatusOverlay(
    state: GuestPty.State,
    onStart: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalDeskPalette.current
    val starting = state.alive && state.status == GuestPty.Status.STARTING
    val barVisible = state.status == GuestPty.Status.FAILED || state.status == GuestPty.Status.EXITED
    // 底部操作条收起期间保留最后一份状态与错误文案，避免淡出中途文案跳变。
    var retainedStatus by remember { mutableStateOf<GuestPty.Status?>(null) }
    var retainedError by remember { mutableStateOf<String?>(null) }
    SideEffect {
        if (barVisible) {
            retainedStatus = state.status
            retainedError = state.error
        }
    }
    Box(modifier) {
        Box(Modifier.align(Alignment.TopCenter).padding(top = 8.dp)) {
            TerminalFadeCollapse(visible = starting) {
                Row(
                    Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(TerminalForeground.copy(alpha = 0.12f))
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        if (state.generation > 1) "正在重启终端…" else "正在连接终端…",
                        color = TerminalForeground,
                        fontSize = DeskType.caption,
                        fontFamily = MonoFamily,
                    )
                }
            }
        }
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
            TerminalFadeCollapse(visible = barVisible, modifier = Modifier.fillMaxWidth()) {
                val status = retainedStatus ?: return@TerminalFadeCollapse
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(palette.container)
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (status == GuestPty.Status.FAILED) {
                            "终端启动失败：${retainedError ?: "未知错误"}"
                        } else {
                            "会话已结束"
                        },
                        color = if (status == GuestPty.Status.FAILED) palette.danger else palette.textPrimary,
                        fontSize = DeskType.detail,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                    )
                    TerminalStatusButton(if (status == GuestPty.Status.FAILED) "重试" else "重新启动", onStart)
                }
            }
        }
    }
}

/** AndroidView 内部持有的一次视图实例；字号变化只更新 TerminalView，不重建视图、不重启进程。 */
private class TerminalViewHolder(
    val view: TerminalView,
    val client: DeskTerminalViewClient,
    var appliedTextSizePx: Int,
)

@Composable
private fun TerminalAndroidHost(
    graph: AppGraph,
    owner: String,
    generation: Long,
    session: TerminalSession,
    textSizePx: Int,
    modifier: Modifier = Modifier,
    onClient: (DeskTerminalViewClient) -> Unit,
) {
    AndroidView<TerminalFrame>(
        modifier = modifier,
        factory = { context ->
            val client = DeskTerminalViewClient(graph.pty, owner, generation)
            val view = TerminalView(context, null).apply {
                setBackgroundColor(TerminalConfig.TERMINAL_BACKGROUND)
                // 字号参数是像素：sp 经密度与系统字体缩放换算，行高由 TerminalRenderer 固定为字号 × 1.35。
                setTextSize(textSizePx)
                setTypeface(context.resources.getFont(com.mio.R.font.sarasa_mono_sc_regular))
                isFocusable = true
                isFocusableInTouchMode = true
                setTerminalViewClient(client)
                enableHistoryScroll()
                setOnFocusChangeListener { _, focused -> client.focused = focused }
                setTerminalCursorBlinkerRate(TerminalConfig.CURSOR_BLINK_MS)
            }
            client.view = view
            onClient(client)
            graph.pty.bind(owner, generation, client)
            view.attachSession(session)

            val paddingPx = (TerminalConfig.CONTENT_PADDING_DP * context.resources.displayMetrics.density).roundToInt()
            val container = TerminalFrame(context, view, paddingPx).apply { setBackgroundColor(TerminalConfig.TERMINAL_BACKGROUND) }
            container.tag = TerminalViewHolder(view, client, textSizePx)

            container
        },
        update = { container ->
            val holder = container.tag as? TerminalViewHolder ?: return@AndroidView
            if (holder.view.currentSession !== session) {
                graph.pty.bind(owner, generation, holder.client)
                holder.view.attachSession(session)
            }
            if (holder.appliedTextSizePx != textSizePx) {
                holder.appliedTextSizePx = textSizePx
                // setTextSize 会重建 TerminalRenderer 并触发 updateSize：列行重算、模拟器 resize、PTY 尺寸防抖通知。
                holder.view.keepReading { holder.view.setTextSize(textSizePx) }
            }
        },
        onRelease = { container ->
            val holder = container.tag as? TerminalViewHolder ?: return@AndroidView
            holder.view.setTerminalCursorBlinkerState(false, false)
            graph.pty.unbind(owner, generation, holder.client)
            holder.client.view = null
        },
    )
}
