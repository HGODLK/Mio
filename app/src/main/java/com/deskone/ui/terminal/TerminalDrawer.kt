package com.deskone.ui.terminal

import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.doOnAttach
import com.deskone.AppGraph
import com.deskone.data.terminal.GuestPty
import com.deskone.data.terminal.TerminalConfig
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import com.deskone.theme.MonoFamily
import com.deskone.ui.ProvideUiScaleDensity
import com.deskone.ui.components.DeskIconButton
import com.termux.terminal.TerminalSession
import com.termux.view.TerminalView
import kotlin.math.roundToInt

private val TerminalBackground = Color(TerminalConfig.TERMINAL_BACKGROUND)
private val TerminalForeground = Color(TerminalConfig.TERMINAL_FOREGROUND)

/**
 * 真正的交互式终端面板（工作台卡片与手机端共用）。
 *
 * 唯一标题行：`⠿ 终端 · Bash · 工作区名` + ＋（新建/重启）+ ⋯（结束会话/重启终端/字号）+ ×。
 * [dragModifier] 由工作台卡片传入，只贴在标题左侧文字区，正文触摸/键盘输入不受影响。
 * [onClose] 为 null 时不渲染关闭按钮（由外层负责关闭）。
 */
@Composable
fun TerminalDrawer(
    graph: AppGraph,
    persistent: Boolean,
    dragModifier: Modifier = Modifier,
    onClose: (() -> Unit)? = null,
) {
    val state by graph.pty.state.collectAsState()
    // persistent 保留原有入口签名：工作台卡片/抽屉都直接填满可用高度，不再使用固定高度输出区。
    @Suppress("UNUSED_EXPRESSION")
    persistent
    Column(Modifier.fillMaxSize()) {
        TerminalHeader(graph, state, dragModifier, onClose)
        TerminalBody(
            graph = graph,
            state = state,
            modifier = Modifier.fillMaxWidth().weight(1f).background(TerminalBackground),
        )
    }
}

@Composable
private fun TerminalHeader(
    graph: AppGraph,
    state: GuestPty.State,
    dragModifier: Modifier,
    onClose: (() -> Unit)?,
) {
    val palette = LocalDeskPalette.current
    var menuOpen by remember { mutableStateOf(false) }
    LaunchedEffect(state.workspaceId) { menuOpen = false }
    val workspaceName = state.workspaceName.ifBlank { "工作区" }
    val owner = state.workspaceId
    val alive = state.alive

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(TerminalConfig.TITLE_ROW_DP.dp)
            .padding(start = 8.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 标题区是 PaneGrid 拖拽手势的命中区域；⠿ 与标题文案放在同一行内。
        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .then(dragModifier)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "⠿ 终端 · Bash · $workspaceName",
                color = palette.textSecondary,
                fontSize = DeskType.detail,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        DeskIconButton(
            icon = Icons.Rounded.Add,
            contentDescription = if (alive) "重启终端" else "新建终端",
            onClick = {
                if (owner.isEmpty()) return@DeskIconButton
                if (alive) graph.pty.restart(owner) else graph.pty.start(owner)
            },
            size = 26.dp,
            iconSize = 15.dp,
        )
        Box {
            DeskIconButton(
                icon = Icons.Rounded.MoreHoriz,
                contentDescription = "更多终端操作",
                onClick = { menuOpen = true },
                size = 26.dp,
                iconSize = 15.dp,
            )
            DropdownMenu(
                expanded = menuOpen,
                onDismissRequest = { menuOpen = false },
                containerColor = palette.container,
            ) {
                // DropdownMenu 基于 Popup，独立窗口会重置 LocalDensity；这里补回整体界面缩放。
                ProvideUiScaleDensity {
                    DropdownMenuItem(
                        text = {
                            Text(
                                "结束会话",
                                color = if (alive) palette.textPrimary else palette.textMuted,
                                fontSize = DeskType.detail,
                            )
                        },
                        enabled = alive,
                        onClick = {
                            menuOpen = false
                            if (owner.isNotEmpty()) graph.pty.terminate(owner)
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("重启终端", color = palette.textPrimary, fontSize = DeskType.detail) },
                        enabled = owner.isNotEmpty(),
                        onClick = {
                            menuOpen = false
                            if (owner.isNotEmpty()) graph.pty.restart(owner)
                        },
                    )
                    HorizontalDivider(color = palette.subtle)
                    DropdownMenuItem(
                        text = { Text("增大字号", color = palette.textPrimary, fontSize = DeskType.detail) },
                        enabled = state.fontSizeSp < TerminalConfig.MAX_FONT_SP,
                        onClick = {
                            menuOpen = false
                            graph.pty.setFontSize(owner, state.fontSizeSp + 1)
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("减小字号", color = palette.textPrimary, fontSize = DeskType.detail) },
                        enabled = state.fontSizeSp > TerminalConfig.MIN_FONT_SP,
                        onClick = {
                            menuOpen = false
                            graph.pty.setFontSize(owner, state.fontSizeSp - 1)
                        },
                    )
                }
            }
        }
        if (onClose != null) {
            DeskIconButton(
                icon = Icons.Rounded.Close,
                contentDescription = "关闭终端",
                onClick = onClose,
                size = 26.dp,
                iconSize = 15.dp,
            )
        }
    }
}

@Composable
private fun TerminalBody(
    graph: AppGraph,
    state: GuestPty.State,
    modifier: Modifier = Modifier,
) {
    val owner = state.workspaceId
    // 首次打开当前工作区的终端卡片时自动启动 Bash；已退出/结束/失败的会话不会自动重开。
    LaunchedEffect(owner) {
        if (owner.isNotEmpty()) graph.pty.ensureStarted(owner)
    }
    val generation = state.generation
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

    Box(modifier) {
        if (owner.isEmpty() || session == null) {
            // 会话同步创建后这一帧就会替换为真实 TerminalView，仅作深色占位，不含任何假终端/输入框。
            CompositionLocalProvider(LocalDensity provides placeholderDensity) {
                Box(
                    modifier = Modifier.fillMaxSize().padding(TerminalConfig.CONTENT_PADDING_DP.dp),
                    contentAlignment = Alignment.TopStart,
                ) {
                    Text(
                        text = when (state.status) {
                            GuestPty.Status.STARTING -> "正在启动 Bash…"
                            GuestPty.Status.FAILED -> state.error?.let { "终端启动失败：$it" } ?: "终端启动失败"
                            else -> ""
                        },
                        color = TerminalForeground,
                        fontFamily = MonoFamily,
                        fontSize = state.fontSizeSp.sp,
                        lineHeight = (state.fontSizeSp * TerminalConfig.LINE_HEIGHT_MULTIPLIER).sp,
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
                )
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
) {
    AndroidView<FrameLayout>(
        modifier = modifier,
        factory = { context ->
            val client = DeskTerminalViewClient(graph.pty, owner, generation)
            val view = TerminalView(context, null).apply {
                setBackgroundColor(TerminalConfig.TERMINAL_BACKGROUND)
                // 字号参数是像素：sp 经密度与系统字体缩放换算，行高由 TerminalRenderer 固定为字号 × 1.35。
                setTextSize(textSizePx)
                isFocusable = true
                isFocusableInTouchMode = true
                setTerminalViewClient(client)
                setTerminalCursorBlinkerRate(TerminalConfig.CURSOR_BLINK_MS)
            }
            client.view = view
            graph.pty.bind(owner, generation, client)
            view.attachSession(session)

            val paddingPx = (TerminalConfig.CONTENT_PADDING_DP * context.resources.displayMetrics.density).roundToInt()
            val container = FrameLayout(context).apply {
                setBackgroundColor(TerminalConfig.TERMINAL_BACKGROUND)
                setPadding(paddingPx, paddingPx, paddingPx, paddingPx)
                addView(
                    view,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT,
                    ),
                )
            }
            container.tag = TerminalViewHolder(view, client, textSizePx)

            // 自动获取键盘焦点；只在视图首次挂载时请求一次，之后不抢回用户主动移到别处的焦点。
            view.doOnAttach {
                view.post {
                    if (!view.isAttachedToWindow) return@post
                    view.requestFocus()
                    view.context.getSystemService(InputMethodManager::class.java)
                        ?.showSoftInput(view, 0)
                }
            }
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
                holder.view.setTextSize(textSizePx)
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
