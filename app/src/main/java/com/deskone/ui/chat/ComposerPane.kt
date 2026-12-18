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
import com.deskone.state.SettingsSection
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import com.deskone.ui.components.AnchoredPopup

/**
 * 输入框：上方不放任何东西；底部左边是"+"和权限模式，右边是 Agent 与模型选择、发送或停止。
 * 浏览器、文档都从顶部按需打开，不挂在这里。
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
    val activeThreadId by graph.chat.activeThreadId.collectAsState()
    val agentThreadId by graph.agent.activeThreadId.collectAsState()
    val streaming = activeThreadId == thread.id || agentThreadId == thread.id || thread.messages.lastOrNull()?.streaming == true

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
                keyboardActions = KeyboardActions(onSend = {
                    if (!streaming && draft.isNotBlank()) onSend()
                }),
                modifier = Modifier.fillMaxWidth().heightIn(min = 24.dp, max = 176.dp),
                decorationBox = { inner ->
                    Box {
                        if (draft.isEmpty()) {
                            Text(
                                if (thread.messages.isEmpty()) "说说要做什么，@ 可以引用文件" else "继续说，或者让它改点什么",
                                color = palette.textMuted,
                                fontSize = DeskType.body,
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
                PermissionModeChip(graph, thread)
                Spacer(Modifier.weight(1f))
                AgentModelPicker(graph, thread)
                Spacer(Modifier.width(6.dp))
                val canSend = streaming || draft.isNotBlank()
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(if (!streaming && draft.isNotBlank()) palette.sendBg else palette.high)
                        .clickable(enabled = canSend) {
                            if (streaming) {
                                if (thread.backend == AgentBackend.DSH) graph.chat.stop() else graph.agent.stop()
                            } else {
                                onSend()
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (streaming) Icons.Rounded.Stop else Icons.Rounded.ArrowUpward,
                        contentDescription = if (streaming) "停止" else "发送",
                        tint = when {
                            streaming -> palette.textPrimary
                            draft.isNotBlank() -> palette.sendFg
                            else -> palette.textMuted
                        },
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
    Box(
        modifier = Modifier.size(30.dp).clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = label, tint = palette.textSecondary, modifier = Modifier.size(18.dp))
    }
}

/** 权限模式：请求批准（默认）或完全访问。完全访问时 DSH 的审批会自动放行。 */
@Composable
private fun PermissionModeChip(graph: AppGraph, thread: ChatThread) {
    val palette = LocalDeskPalette.current
    val askFirst by graph.settings.safetyGateEnabled.collectAsState()
    var expanded by remember { mutableStateOf(false) }
    var anchor by remember { mutableStateOf(Rect.Zero) }
    val tint = if (askFirst) palette.textSecondary else palette.approval

    Box(Modifier.onGloballyPositioned { anchor = it.boundsInWindow() }) {
        Row(
            modifier = Modifier
                .height(30.dp)
                .clip(RoundedCornerShape(10.dp))
                .clickable { expanded = true }
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(if (askFirst) Icons.Rounded.Shield else Icons.Rounded.LockOpen, contentDescription = null, tint = tint, modifier = Modifier.size(15.dp))
            Text(if (askFirst) "请求批准" else "完全访问", color = tint, fontSize = DeskType.detail, maxLines = 1)
        }
    }
    AnchoredPopup(
        expanded = expanded,
        onDismiss = { expanded = false },
        anchorBounds = anchor,
        alignEnd = false,
        modifier = Modifier.width(280.dp),
    ) {
        PopupCard {
            PopupOption(
                title = "请求批准",
                subtitle = "改文件、跑命令前先问你",
                selected = askFirst,
                onClick = {
                    graph.settings.setSafetyGate(true)
                    expanded = false
                },
            )
            PopupOption(
                title = "完全访问",
                subtitle = "不再询问，直接执行",
                selected = !askFirst,
                onClick = {
                    graph.settings.setSafetyGate(false)
                    expanded = false
                },
            )
            if (thread.backend != AgentBackend.DSH) {
                Text(
                    "${thread.backend.label} 暂时按它自己的设置审批，这里只管 DSH。",
                    color = palette.textMuted,
                    fontSize = DeskType.caption,
                    lineHeight = 17.sp,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
        }
    }
}

/** Agent、模型和思考强度合在一个选择里，像 Codex 那样放在输入框右下角。 */
@Composable
private fun AgentModelPicker(graph: AppGraph, thread: ChatThread) {
    val palette = LocalDeskPalette.current
    val models by graph.settings.models.collectAsState()
    val selectedKey by graph.settings.selectedModelKey.collectAsState()
    val effort by graph.settings.selectedEffort.collectAsState()
    val snapshot by graph.agent.snapshot.collectAsState()
    val installProgress by graph.agent.installProgress.collectAsState()
    val busyBackends by graph.agent.busy.collectAsState()
    var expanded by remember { mutableStateOf(false) }
    var anchor by remember { mutableStateOf(Rect.Zero) }
    val current = models.firstOrNull { it.key == selectedKey } ?: models.firstOrNull()

    fun statusOf(backend: AgentBackend): String {
        if (backend == AgentBackend.DSH) return ""
        val info = snapshot.backends.firstOrNull { it.id == backend.wire }
        return when {
            backend.wire in busyBackends || installProgress[backend.wire] != null -> "安装中"
            info == null -> ""
            !info.installed -> "未安装"
            info.authMissing -> "未登录"
            else -> ""
        }
    }

    val label = if (thread.backend == AgentBackend.DSH) {
        listOfNotNull(current?.displayName ?: "未配置模型", effort.takeIf { it.isNotBlank() }?.let { effortTitle(it) }).joinToString(" ")
    } else {
        thread.backend.label
    }

    Box(Modifier.onGloballyPositioned { anchor = it.boundsInWindow() }) {
        Row(
            modifier = Modifier
                .height(30.dp)
                .clip(RoundedCornerShape(10.dp))
                .clickable { expanded = true }
                .padding(start = 8.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (thread.backend == AgentBackend.DSH) {
                Text("DSH", color = palette.textMuted, fontSize = DeskType.detail, maxLines = 1)
                Spacer(Modifier.width(6.dp))
            }
            Text(
                text = label,
                color = palette.textSecondary,
                fontSize = DeskType.detail,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 220.dp),
            )
            val status = statusOf(thread.backend)
            if (status.isNotEmpty()) {
                Text(" · $status", color = palette.approval, fontSize = DeskType.detail, maxLines = 1)
            }
            Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = null, tint = palette.textMuted, modifier = Modifier.size(16.dp))
        }
    }

    AnchoredPopup(
        expanded = expanded,
        onDismiss = { expanded = false },
        anchorBounds = anchor,
        modifier = Modifier.width(320.dp),
    ) {
        PopupCard {
            PopupHeading("Agent")
            AgentBackend.entries.forEach { backend ->
                PopupOption(
                    title = backend.label,
                    subtitle = statusOf(backend).ifEmpty { null },
                    selected = backend == thread.backend,
                    onClick = {
                        graph.settings.selectAgentBackend(backend)
                        graph.threads.switchBackend(thread.id, backend)
                    },
                )
            }
            val info = snapshot.backends.firstOrNull { it.id == thread.backend.wire }
            if (thread.backend != AgentBackend.DSH && info != null && !info.installed && !info.stale) {
                val installing = thread.backend.wire in busyBackends || installProgress[thread.backend.wire] != null
                Box(
                    modifier = Modifier
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                        .fillMaxWidth()
                        .height(34.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (installing) palette.high else palette.accent)
                        .clickable(enabled = !installing && busyBackends.isEmpty()) { graph.agent.installBackend(thread.backend.wire) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        if (installing) "正在安装 ${thread.backend.label}" else "安装 ${thread.backend.label}",
                        color = if (installing) palette.textSecondary else palette.onAccent,
                        fontSize = DeskType.detail,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            if (thread.backend == AgentBackend.DSH) {
                PopupDivider()
                PopupHeading("模型")
                if (models.isEmpty()) {
                    Text(
                        "还没有可用的模型，先到设置里填 DSH 的 API Key。",
                        color = palette.textMuted,
                        fontSize = DeskType.caption,
                        lineHeight = 17.sp,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
                Column(Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState())) {
                    models.forEach { item ->
                        PopupOption(
                            title = item.displayName,
                            subtitle = item.providerName,
                            selected = item.key == current?.key,
                            onClick = { graph.settings.selectModel(item.key) },
                        )
                    }
                }
                val levels = current?.reasoningLevels.orEmpty()
                if (levels.isNotEmpty()) {
                    PopupDivider()
                    PopupHeading("思考强度")
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        levels.forEach { level ->
                            val active = level == effort || (effort.isBlank() && level == current?.defaultEffort)
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(30.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (active) palette.high else Color.Transparent)
                                    .clickable { graph.settings.setEffort(level) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    effortTitle(level),
                                    color = if (active) palette.textPrimary else palette.textSecondary,
                                    fontSize = DeskType.detail,
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                )
                            }
                        }
                    }
                }
            }
            PopupDivider()
            PopupOption(
                title = "管理模型与 Agent",
                subtitle = null,
                selected = false,
                onClick = {
                    graph.shell.openSettings(SettingsSection.MODELS)
                    expanded = false
                },
            )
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
    Text(
        text,
        color = LocalDeskPalette.current.textMuted,
        fontSize = DeskType.caption,
        modifier = Modifier.padding(start = 10.dp, end = 10.dp, top = 6.dp, bottom = 2.dp),
    )
}

@Composable
internal fun PopupDivider() {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 4.dp)
            .height(0.7.dp)
            .background(LocalDeskPalette.current.subtle),
    )
}

@Composable
internal fun PopupOption(title: String, subtitle: String?, selected: Boolean, onClick: () -> Unit) {
    val palette = LocalDeskPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 38.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = palette.textPrimary, fontSize = DeskType.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) {
                Text(subtitle, color = palette.textMuted, fontSize = DeskType.caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (selected) Icon(Icons.Rounded.Check, contentDescription = "已选", tint = palette.textPrimary, modifier = Modifier.size(16.dp))
    }
}
