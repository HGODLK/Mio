package com.deskone.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deskone.AppGraph
import com.deskone.core.model.AgentBackend
import com.deskone.core.model.ChatThread
import com.deskone.core.model.effortTitle
import com.deskone.dsh.AgentSessionCapabilities
import com.deskone.state.SettingsSection
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import com.deskone.ui.components.AnchoredPopup

/**
 * 输入框底部：左边是 + 与当前 Agent 的权限模式，右边是 Agent · 模型 · 思考强度。
 * 所有可选项均来自当前 Host 会话的 capabilities，不在客户端写死任何 Agent 的三档模式。
 */
@Composable
fun ComposerPane(
    graph: AppGraph,
    thread: ChatThread,
    draft: String,
    onDraftChange: (String) -> Unit,
    onSend: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalDeskPalette.current
    val agentThreadId by graph.agent.activeThreadId.collectAsState()
    val streaming = agentThreadId == thread.id || thread.messages.lastOrNull()?.streaming == true
    val allCaps by graph.agent.threadCapabilities.collectAsState()
    val caps = allCaps[thread.id]

    Surface(
        modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp),
        shape = RoundedCornerShape(20.dp),
        color = palette.composer,
        border = null,
        shadowElevation = 6.dp,
    ) {
        Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 10.dp, top = 12.dp, bottom = 8.dp)) {
            BasicTextField(
                value = draft,
                onValueChange = onDraftChange,
                textStyle = TextStyle(color = palette.textPrimary, fontSize = DeskType.body, lineHeight = 22.sp),
                cursorBrush = SolidColor(palette.accent),
                maxLines = 8,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { if (!streaming && draft.isNotBlank()) onSend() }),
                modifier = Modifier.fillMaxWidth().heightIn(min = 24.dp, max = 176.dp),
                decorationBox = { inner ->
                    Box {
                        if (draft.isEmpty()) {
                            Text(
                                if (thread.backend == AgentBackend.NONE) "先选择 Agent，再输入要做的事" else if (thread.messages.isEmpty()) "说说要做什么，@ 可以引用文件" else "继续说，或者让它改点什么",
                                color = palette.textMuted, fontSize = DeskType.body,
                            )
                        }
                        inner()
                    }
                },
            )
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth().height(34.dp), verticalAlignment = Alignment.CenterVertically) {
                ComposerIconButton(Icons.Rounded.Add, "引用文件") { onDraftChange((draft + "@").take(16_000)) }
                Spacer(Modifier.width(4.dp))
                PermissionModeChip(graph, thread, caps)
                Spacer(Modifier.weight(1f))
                AgentModelPicker(graph, thread, caps)
                Spacer(Modifier.width(6.dp))
                val canSend = (streaming || draft.isNotBlank()) && thread.backend != AgentBackend.NONE
                Box(
                    modifier = Modifier.size(32.dp).clip(CircleShape)
                        .background(if (!streaming && canSend) palette.sendBg else palette.high)
                        .clickable(enabled = streaming || canSend) {
                            if (streaming) graph.agent.stop() else onSend()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (streaming) Icons.Rounded.Stop else Icons.Rounded.ArrowUpward,
                        contentDescription = if (streaming) "停止" else "发送",
                        tint = when { streaming -> palette.textPrimary; canSend -> palette.sendFg; else -> palette.textMuted },
                        modifier = Modifier.size(17.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ComposerIconButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    val palette = LocalDeskPalette.current
    Box(modifier = Modifier.size(30.dp).clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = label, tint = palette.textSecondary, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun PermissionModeChip(graph: AppGraph, thread: ChatThread, caps: AgentSessionCapabilities?) {
    val palette = LocalDeskPalette.current
    var expanded by remember { mutableStateOf(false) }
    var anchor by remember { mutableStateOf(Rect.Zero) }
    val modes = caps?.modes.orEmpty()
    val current = modes.firstOrNull { it.id == caps?.mode }
    val title = current?.label ?: modes.firstOrNull()?.label ?: "权限模式"
    val icon = if (caps?.mode?.contains("bypass", ignoreCase = true) == true || caps?.mode == "full-access") Icons.Rounded.LockOpen else Icons.Rounded.Shield
    val enabled = modes.isNotEmpty()

    Box(Modifier.onGloballyPositioned { anchor = it.boundsInWindow() }) {
        Row(
            modifier = Modifier.height(30.dp).clip(RoundedCornerShape(10.dp))
                .clickable(enabled = enabled) { expanded = true }.padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(icon, contentDescription = null, tint = if (enabled) palette.textSecondary else palette.textMuted, modifier = Modifier.size(15.dp))
            Text(title, color = if (enabled) palette.textSecondary else palette.textMuted, fontSize = DeskType.detail, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 170.dp))
            if (enabled) Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = null, tint = palette.textMuted, modifier = Modifier.size(15.dp))
        }
    }
    AnchoredPopup(expanded = expanded, onDismiss = { expanded = false }, anchorBounds = anchor, alignEnd = false, modifier = Modifier.width(300.dp)) {
        PopupCard {
            PopupHeading("${thread.backend.label} · 权限模式")
            if (modes.isEmpty()) {
                Text("当前会话没有报告可切换的权限模式", color = palette.textMuted, fontSize = DeskType.caption, modifier = Modifier.padding(10.dp))
            }
            Column(Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState())) {
                modes.forEach { mode ->
                    PopupOption(
                        title = mode.label,
                        subtitle = mode.description,
                        selected = mode.id == caps?.mode,
                        onClick = { graph.agent.setMode(thread.id, mode.id); expanded = false },
                    )
                }
            }
        }
    }
}

@Composable
private fun AgentModelPicker(graph: AppGraph, thread: ChatThread, caps: AgentSessionCapabilities?) {
    val palette = LocalDeskPalette.current
    val snapshot by graph.agent.snapshot.collectAsState()
    val installProgress by graph.agent.installProgress.collectAsState()
    val busyBackends by graph.agent.busy.collectAsState()
    var expanded by remember { mutableStateOf(false) }
    var anchor by remember { mutableStateOf(Rect.Zero) }

    fun statusOf(backend: AgentBackend): String {
        if (backend == AgentBackend.NONE) return ""
        val info = snapshot.backends.firstOrNull { it.id == backend.wire }
        return when {
            backend.wire in busyBackends || installProgress[backend.wire] != null -> "安装中"
            info == null -> if (graph.engine.status.value.ready) "" else "等待运行时"
            !info.installed -> "未安装"
            info.authMissing -> "未登录"
            else -> ""
        }
    }

    val modelLabel = caps?.model?.let { id -> caps.models.firstOrNull { it.id == id }?.label ?: id }
    val effortLabel = caps?.effort?.takeIf { it.isNotBlank() }?.let(::effortTitle)
    val label = when {
        thread.backend == AgentBackend.NONE -> "选择 Agent"
        else -> listOfNotNull(thread.backend.label, modelLabel, effortLabel).joinToString(" · ")
    }

    Box(Modifier.onGloballyPositioned { anchor = it.boundsInWindow() }) {
        Row(
            modifier = Modifier.height(30.dp).clip(RoundedCornerShape(10.dp)).clickable { expanded = true }.padding(start = 8.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, color = palette.textSecondary, fontSize = DeskType.detail, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 240.dp))
            val status = statusOf(thread.backend)
            if (status.isNotEmpty()) Text(" · $status", color = palette.approval, fontSize = DeskType.detail, maxLines = 1)
            Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = null, tint = palette.textMuted, modifier = Modifier.size(16.dp))
        }
    }

    AnchoredPopup(expanded = expanded, onDismiss = { expanded = false }, anchorBounds = anchor, modifier = Modifier.width(340.dp)) {
        PopupCard {
            PopupHeading("Agent")
            AgentBackend.entries.filter { it != AgentBackend.NONE }.forEach { backend ->
                PopupOption(
                    title = backend.label,
                    subtitle = statusOf(backend).ifEmpty { null },
                    selected = backend == thread.backend,
                    onClick = {
                        graph.settings.selectAgentBackend(backend)
                        graph.threads.switchBackend(thread.id, backend)
                        expanded = false
                    },
                )
            }
            val info = snapshot.backends.firstOrNull { it.id == thread.backend.wire }
            if (thread.backend != AgentBackend.NONE && info != null && !info.installed && !info.stale) {
                val installing = thread.backend.wire in busyBackends || installProgress[thread.backend.wire] != null
                Box(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp).fillMaxWidth().height(34.dp)
                        .clip(RoundedCornerShape(10.dp)).background(if (installing) palette.high else palette.accent)
                        .clickable(enabled = !installing) { graph.agent.installBackend(thread.backend.wire) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        if (installing) "正在安装 ${thread.backend.label}" else "下载 ${thread.backend.label}",
                        color = if (installing) palette.textSecondary else palette.onAccent,
                        fontSize = DeskType.detail, fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            if (thread.backend != AgentBackend.NONE) {
                caps?.models?.takeIf { it.isNotEmpty() }?.let { list ->
                    PopupDivider()
                    PopupHeading("模型")
                    Column(Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState())) {
                        list.forEach { item ->
                            PopupOption(
                                title = item.label,
                                subtitle = item.description,
                                selected = item.id == caps.model,
                                onClick = { graph.agent.setModel(thread.id, item.id); expanded = false },
                            )
                        }
                    }
                }
                caps?.efforts?.takeIf { it.isNotEmpty() }?.let { levels ->
                    PopupDivider()
                    PopupHeading("思考强度")
                    Column(Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState())) {
                        levels.forEach { level ->
                            PopupOption(
                                title = level.label.ifBlank { effortTitle(level.id) },
                                subtitle = level.description,
                                selected = level.id == caps.effort,
                                onClick = { graph.agent.setEffort(thread.id, level.id); expanded = false },
                            )
                        }
                    }
                }
            }
            PopupDivider()
            PopupOption("管理模型与 Agent", null, false) {
                graph.shell.openSettings(SettingsSection.MODELS)
                expanded = false
            }
        }
    }
}

@Composable
internal fun PopupCard(content: @Composable () -> Unit) {
    val palette = LocalDeskPalette.current
    Surface(shape = RoundedCornerShape(16.dp), color = palette.container, border = null, shadowElevation = 16.dp) {
        Column(Modifier.fillMaxWidth().padding(6.dp)) { content() }
    }
}

@Composable
internal fun PopupHeading(text: String) {
    Text(text, color = LocalDeskPalette.current.textMuted, fontSize = DeskType.caption, modifier = Modifier.padding(start = 10.dp, end = 10.dp, top = 6.dp, bottom = 2.dp))
}

@Composable
internal fun PopupDivider() {
    Box(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp).height(0.7.dp).background(LocalDeskPalette.current.subtle))
}

@Composable
internal fun PopupOption(title: String, subtitle: String?, selected: Boolean, onClick: () -> Unit) {
    val palette = LocalDeskPalette.current
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 38.dp).clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = palette.textPrimary, fontSize = DeskType.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, color = palette.textMuted, fontSize = DeskType.caption, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (selected) Icon(Icons.Rounded.Check, contentDescription = "已选", tint = palette.textPrimary, modifier = Modifier.size(16.dp))
    }
}