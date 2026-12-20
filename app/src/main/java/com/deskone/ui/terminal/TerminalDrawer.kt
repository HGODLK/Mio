@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.deskone.ui.terminal

import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.core.view.doOnAttach
import com.deskone.AppGraph
import com.deskone.data.terminal.GuestPty
import com.deskone.data.terminal.TerminalConfig
import com.deskone.motion.deskTween
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import com.deskone.theme.MonoFamily
import com.deskone.ui.ProvideUiScaleDensity
import com.deskone.ui.components.DeskIconButton
import com.termux.terminal.TerminalSession
import com.termux.view.TerminalView
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private val TerminalBackground = Color(TerminalConfig.TERMINAL_BACKGROUND)
private val TerminalForeground = Color(TerminalConfig.TERMINAL_FOREGROUND)

/**
 * 真正的交互式终端面板（工作台卡片与手机端共用）。
 *
 * 唯一标题行：`⠿ 终端 · Bash · 工作区名` + 键盘 + ＋（新建/重启）+ ⋯（结束会话/重启终端/字号）+ ×。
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
    val keyboard = remember { TerminalKeyboardLink() }
    var menuOpen by remember { mutableStateOf(false) }
    val imeVisible = WindowInsets.isImeVisible
    Column(Modifier.fillMaxSize()) {
        TerminalHeader(
            graph = graph,
            state = state,
            dragModifier = dragModifier,
            onClose = onClose,
            keyboard = keyboard,
            imeVisible = imeVisible,
            menuOpen = menuOpen,
            onMenuOpenChange = { menuOpen = it },
        )
        TerminalBody(
            graph = graph,
            state = state,
            keyboard = keyboard,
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
    keyboard: TerminalKeyboardLink,
    imeVisible: Boolean,
    menuOpen: Boolean,
    onMenuOpenChange: (Boolean) -> Unit,
) {
    val palette = LocalDeskPalette.current
    LaunchedEffect(state.workspaceId) { onMenuOpenChange(false) }
    val workspaceName = state.workspaceName.ifBlank { "工作区" }
    val owner = state.workspaceId
    val alive = state.alive
    val scope = rememberCoroutineScope()
    // 新建/重启时加号轻转半圈，确认点击已受理；图标本身对称，退回 0° 不产生视觉跳变。
    val spin = remember { Animatable(0f) }
    val restart: () -> Unit = {
        if (owner.isNotEmpty()) {
            scope.launch {
                spin.snapTo(0f)
                spin.animateTo(180f, deskTween(280))
            }
            if (alive) graph.pty.restart(owner) else graph.pty.start(owner)
        }
    }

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
            icon = Icons.Rounded.Keyboard,
            contentDescription = if (imeVisible) "收起键盘" else "显示键盘",
            onClick = { if (imeVisible) keyboard.hide() else keyboard.show() },
            selected = imeVisible,
            size = 26.dp,
            iconSize = 15.dp,
        )
        Box(Modifier.graphicsLayer { rotationZ = spin.value }) {
            DeskIconButton(
                icon = Icons.Rounded.Add,
                contentDescription = if (alive) "重启终端" else "新建终端",
                onClick = restart,
                size = 26.dp,
                iconSize = 15.dp,
            )
        }
        Box {
            var anchor by remember { mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
            Box(Modifier.onGloballyPositioned { anchor = it.boundsInWindow() }) {
            DeskIconButton(
                icon = Icons.Rounded.MoreHoriz,
                contentDescription = "更多终端操作",
                onClick = { onMenuOpenChange(true) },
                size = 26.dp,
                iconSize = 15.dp,
            )
            }
            com.deskone.ui.components.AnchoredPopup(menuOpen, { onMenuOpenChange(false) }, anchor,
                modifier = Modifier.widthIn(min = 164.dp, max = 208.dp)) {
                com.deskone.ui.chat.PopupCard {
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
                            onMenuOpenChange(false)
                            if (owner.isNotEmpty()) graph.pty.terminate(owner)
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("重启终端", color = palette.textPrimary, fontSize = DeskType.detail) },
                        enabled = owner.isNotEmpty(),
                        onClick = {
                            onMenuOpenChange(false)
                            if (owner.isNotEmpty()) {
                                scope.launch {
                                    spin.snapTo(0f)
                                    spin.animateTo(180f, deskTween(280))
                                }
                                graph.pty.restart(owner)
                            }
                        },
                    )
                    HorizontalDivider(color = palette.subtle)
                    DropdownMenuItem(
                        text = { Text("增大字号", color = palette.textPrimary, fontSize = DeskType.detail) },
                        enabled = state.fontSizeSp < TerminalConfig.MAX_FONT_SP,
                        onClick = {
                            onMenuOpenChange(false)
                            graph.pty.setFontSize(owner, state.fontSizeSp + 1)
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("减小字号", color = palette.textPrimary, fontSize = DeskType.detail) },
                        enabled = state.fontSizeSp > TerminalConfig.MIN_FONT_SP,
                        onClick = {
                            onMenuOpenChange(false)
                            graph.pty.setFontSize(owner, state.fontSizeSp - 1)
                        },
                    )
                }
            }
        }
        if (onClose != null) {
            val shell by graph.shell.state.collectAsState()
            val tab = com.deskone.state.WorkbenchTab.TERMINAL
            if (shell.panes.size > 1 && tab in shell.panes) {
                val full = shell.maximizedPane == tab
                DeskIconButton(if (full) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen,
                    if (full) "还原窗口" else "最大化窗口", { graph.shell.toggleMaximized(tab) }, size = 26.dp)
            }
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
    keyboard: TerminalKeyboardLink,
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
                    keyboard = keyboard,
                    modifier = Modifier.fillMaxSize(),
                )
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
    keyboard: TerminalKeyboardLink,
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
            keyboard.view = view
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
            if (keyboard.view !== holder.view && holder.view.isAttachedToWindow) keyboard.view = holder.view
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
            if (keyboard.view === holder.view) keyboard.view = null
        },
    )
}
