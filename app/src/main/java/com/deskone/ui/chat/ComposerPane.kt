package com.deskone.ui.chat

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deskone.AppGraph
import com.deskone.core.model.AgentBackend
import com.deskone.theme.DeskRadius
import com.deskone.core.model.ChatThread
import com.deskone.motion.deskSpring
import com.deskone.state.SettingsSection
import com.deskone.theme.LocalDeskPalette
import kotlin.math.roundToInt
import com.deskone.theme.DeskType
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Computer

/** 双层叠片 Composer：上层上下文托盘进入对话后弹簧收起，下层为输入与模型控制。 */
@Composable
fun ComposerPane(
    graph: AppGraph,
    thread: ChatThread,
    draft: String,
    onDraftChange: (String) -> Unit,
    onSend: () -> Unit,
    onOpenCode: () -> Unit,
    onOpenBrowser: () -> Unit,
    onOpenOffice: () -> Unit,
) {
    val palette = LocalDeskPalette.current
    val safetyGate by graph.settings.safetyGateEnabled.collectAsState()
    val agentBackend by graph.settings.agentBackend.collectAsState()
    val activeThreadId by graph.chat.activeThreadId.collectAsState()
    val agentThreadId by graph.agent.activeThreadId.collectAsState()
    val streaming = activeThreadId == thread.id || agentThreadId == thread.id || thread.messages.lastOrNull()?.streaming == true

    ComposerStack(
        trayVisible = thread.contextTrayVisible,
        tray = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp)
                    .height(44.dp)
                    .clip(RoundedCornerShape(16.dp, 16.dp, 8.dp, 8.dp))
                    .background(palette.tray)
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TrayChip(Icons.Rounded.Computer, "此设备") { graph.shell.openSettings(SettingsSection.RUNTIME) }
                TrayChip(Icons.Rounded.Folder, graph.threads.currentProject().name) { onOpenCode() }
                TrayChip(Icons.Rounded.Language, "浏览器") { onOpenBrowser() }
                TrayChip(Icons.Rounded.Description, "文档") { onOpenOffice() }
            }
        },
        composer = {
            Surface(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                shape = RoundedCornerShape(20.dp),
                color = palette.composer,
                border = null,
                shadowElevation = 10.dp,
            ) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 7.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val snapshot by graph.agent.snapshot.collectAsState()
                        val installProgress by graph.agent.installProgress.collectAsState()
                        val busyBackends by graph.agent.busy.collectAsState()
                        AgentBackend.entries.forEach { backend ->
                            val selected = backend == thread.backend
                            val info = snapshot.backends.firstOrNull { it.id == backend.wire }
                            val progress = installProgress[backend.wire]
                            val suffix = when {
                                backend == AgentBackend.DSH -> ""
                                backend.wire in busyBackends || progress != null -> " · 安装中"
                                info == null -> ""
                                !info.installed -> " · 未安装"
                                info.authMissing -> " · 未登录"
                                else -> ""
                            }
                            Box(
                                modifier = Modifier
                                    .height(26.dp)
                                    .clip(RoundedCornerShape(DeskRadius.control))
                                    .background(if (selected) palette.accentSoft else palette.low)
                                    .clickable {
                                        graph.settings.selectAgentBackend(backend)
                                        graph.threads.switchBackend(thread.id, backend)
                                    }
                                    .padding(horizontal = 9.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = backend.label + suffix,
                                    color = if (selected) palette.accent else palette.textSecondary,
                                    fontSize = DeskType.caption,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    maxLines = 1,
                                )
                            }
                        }
                        val currentInfo = snapshot.backends.firstOrNull { it.id == thread.backend.wire }
                        if (thread.backend != AgentBackend.DSH && currentInfo != null && !currentInfo.installed && !currentInfo.stale) {
                            Box(
                                modifier = Modifier
                                    .height(26.dp)
                                    .clip(RoundedCornerShape(DeskRadius.control))
                                    .background(palette.accent)
                                    .clickable(enabled = busyBackends.isEmpty()) { graph.agent.installBackend(thread.backend.wire) }
                                    .padding(horizontal = 9.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "安装 ${thread.backend.label}",
                                    color = palette.onAccent,
                                    fontSize = DeskType.caption,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                    BasicTextField(
                        value = draft,
                        onValueChange = onDraftChange,
                        textStyle = TextStyle(color = palette.textPrimary, fontSize = DeskType.body, lineHeight = 22.sp),
                        cursorBrush = SolidColor(palette.accent),
                        maxLines = 6,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = {
                            if (!streaming && draft.isNotBlank()) onSend()
                        }),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 26.dp, max = 132.dp),
                        decorationBox = { inner ->
                            Box {
                                if (draft.isEmpty()) {
                                    Text("和 DeskOne 一起工作", color = palette.textMuted, fontSize = DeskType.body)
                                }
                                inner()
                            }
                        },
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth().height(34.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { onDraftChange((draft + "@").take(16_000)) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = "添加上下文", tint = palette.textSecondary, modifier = Modifier.size(18.dp))
                        }
                        Spacer(Modifier.width(5.dp))
                        Row(
                            modifier = Modifier
                                .height(28.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (safetyGate) palette.approval.copy(alpha = 0.15f) else palette.low)
                                .clickable { graph.settings.setSafetyGate(!safetyGate) }
                                .padding(horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                Icons.Rounded.Shield,
                                contentDescription = null,
                                tint = if (safetyGate) palette.approval else palette.textMuted,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                if (safetyGate) "写操作确认" else "自动执行",
                                color = if (safetyGate) palette.approval else palette.textSecondary,
                                fontSize = DeskType.caption,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        ModelPicker(graph)
                        Spacer(Modifier.width(7.dp))
                        val canSend = streaming || draft.isNotBlank()
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(if (streaming) palette.high else if (draft.isNotBlank()) palette.sendBg else palette.high)
                                .clickable(enabled = canSend) { if (streaming) { if (thread.backend == AgentBackend.DSH) graph.chat.stop() else graph.agent.stop() } else onSend() },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = if (streaming) Icons.Rounded.Stop else Icons.Rounded.Send,
                                contentDescription = if (streaming) "停止生成" else "发送",
                                tint = if (streaming) palette.textPrimary else if (draft.isNotBlank()) palette.sendFg else palette.textMuted,
                                modifier = Modifier.size(17.dp),
                            )
                        }
                    }
                }
            }
        },
    )
}

@Composable
private fun TrayChip(icon: ImageVector, text: String, onClick: () -> Unit) {
    val palette = LocalDeskPalette.current
    Row(
        modifier = Modifier
            .height(28.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(palette.low)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = palette.textMuted, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(6.dp))
        Text(
            text = text,
            color = palette.textSecondary,
            fontSize = DeskType.caption,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ComposerStack(
    trayVisible: Boolean,
    tray: @Composable () -> Unit,
    composer: @Composable () -> Unit,
) {
    val progress = remember { Animatable(if (trayVisible) 1f else 0f) }
    LaunchedEffect(trayVisible) {
        val velocity = progress.velocity
        progress.animateTo(if (trayVisible) 1f else 0f, deskSpring(280f), initialVelocity = velocity)
    }
    val density = LocalDensity.current
    Layout(
        content = {
            Box(
                modifier = Modifier.graphicsLayer {
                    val p = progress.value.coerceIn(0f, 1f)
                    alpha = p
                    translationY = -(1f - p) * 26.dp.toPx()
                },
            ) { tray() }
            composer()
        },
        modifier = Modifier.fillMaxWidth().clipToBounds(),
    ) { measurables, constraints ->
        val trayPlace = measurables[0].measure(constraints.copy(minHeight = 0))
        val composerPlace = measurables[1].measure(constraints)
        val overlap = with(density) { 10.dp.roundToPx() }
        val extra = ((trayPlace.height - overlap).coerceAtLeast(0) * progress.value.coerceIn(0f, 1f)).roundToInt()
        layout(constraints.maxWidth, composerPlace.height + extra) {
            trayPlace.placeRelative(0, 0)
            composerPlace.placeRelative(0, extra)
        }
    }
}