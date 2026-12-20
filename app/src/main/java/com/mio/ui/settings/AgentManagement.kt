package com.mio.ui.settings

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mio.AppGraph
import com.mio.core.model.AgentBackend
import com.mio.dsh.AgentBackendInfo
import com.mio.dsh.AgentInstallProgress
import com.mio.state.ToolchainCatalog
import com.mio.state.ToolchainPhase
import com.mio.state.ToolchainSpec
import com.mio.state.ToolchainStatus
import com.mio.theme.LocalDeskPalette
import com.mio.theme.MonoFamily
import java.util.Locale

/*
 * 工具卡片的统一排版尺寸：
 * 主操作槽（使用 / 使用中）与次级维护槽（重装 / 下载 / 卸载）各占固定列宽，
 * Agent 卡与工具链卡的维护按钮因此落在同一竖列；窄屏时整组操作换到下一行并右对齐。
 */
private val ToolCardPrimarySlotWidth = 92.dp
private val ToolCardSecondarySlotWidth = 72.dp
private val ToolCardSlotSpacing = 8.dp
private val ToolCardStackBreakpoint = 360.dp

/** “Agent”分类页：先显示状态列表，按需打开单个后端的模型来源与账号登录，不叠弹窗。 */
@Composable
internal fun AgentSettingsSection(graph: AppGraph, scrollState: ScrollState, onSubagents: () -> Unit) {
    SettingsPage(scrollState) {
        SettingsCard {
            SettingsRow("子代理", "模型、思考强度、并发与权限", onClick = onSubagents) {
                Text("›", color = LocalDeskPalette.current.textSecondary, fontSize = SettingsType.sectionTitle)
            }
        }
        AgentRows(graph)
        var showTools by remember { mutableStateOf(false) }
        SettingsCard {
            SettingsRow("开发工具链", if (showTools) "收起" else "展开查看安装状态与管理选项", onClick = { showTools = !showTools }) {
                Text(if (showTools) "−" else "＋")
            }
        }
        if (showTools) ToolchainRows(graph)
    }
}

/** 仅组合选中的后端管理卡。 */
@Composable
internal fun AgentRows(graph: AppGraph) {
    val palette = LocalDeskPalette.current
    val snapshot by graph.agent.snapshot.collectAsState()
    val installing by graph.agent.installProgress.collectAsState()
    val busy by graph.agent.busy.collectAsState()
    val engine by graph.engine.status.collectAsState()
    val current by graph.settings.agentBackend.collectAsState()
    // 已有启动快照时直接展示，避免每次进入都重新探测工具。
    LaunchedEffect(engine.ready) { if (engine.ready && snapshot.backends.isEmpty()) graph.agent.refreshBackends() }

    val selectedId by graph.threads.selectedThreadId.collectAsState()
    val active = current
    var detail by remember { mutableStateOf<AgentBackend?>(null) }
    SettingsGroupTitle("Agent 后端", Modifier.searchTarget("agents"))
    val backends = AgentBackend.entries.filter { it != AgentBackend.NONE }.sortedByDescending { it == active }
    androidx.compose.animation.AnimatedContent(
        targetState = detail,
        transitionSpec = {
            val direction = if (targetState == null) -1 else 1
            (androidx.compose.animation.slideInVertically(com.mio.motion.deskTween(220)) { direction * 32 } +
                    androidx.compose.animation.fadeIn(com.mio.motion.deskTween(190))) togetherWith
                (androidx.compose.animation.slideOutVertically(com.mio.motion.deskTween(170)) { -direction * 32 } +
                    androidx.compose.animation.fadeOut(com.mio.motion.deskTween(150)))
        },
        label = "后端详情",
    ) { selected ->
        if (selected == null) {
            SettingsCard {
                backends.forEachIndexed { index, backend ->
                    if (index > 0) SettingsCardDivider()
                    val info = snapshot.backends.firstOrNull { it.id == backend.wire }
                    SettingsRow(backend.label, when {
                        backend.wire in busy || installing[backend.wire] != null -> "处理中"
                        info?.installed != true -> "未安装"
                        backend == active -> "当前使用"
                        else -> "已安装"
                    }, onClick = { detail = backend }) { Text("›", color = palette.textMuted) }
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val backend = selected
                val info = snapshot.backends.firstOrNull { it.id == backend.wire }
                val progress = installing[backend.wire]
                val working = backend.wire in busy || progress != null
                SettingsChoice("‹ 全部 Agent", false, { detail = null })
                AgentCard(
                    graph = graph,
                    backend = backend,
                    info = info,
                    progress = progress,
                    working = working,
                    ready = engine.ready,
                    current = active,
                    selectedThreadId = selectedId,
                )
            }
        }
    }
}

/** 单个 Agent 卡：卡头（名称 + 安装状态 + 使用/重装）+ 下载进度 + 卡内模型来源/账号子区。 */
@Composable
private fun AgentCard(
    graph: AppGraph,
    backend: AgentBackend,
    info: AgentBackendInfo?,
    progress: AgentInstallProgress?,
    working: Boolean,
    ready: Boolean,
    current: AgentBackend,
    selectedThreadId: String,
) {
    val palette = LocalDeskPalette.current
    val installed = info?.installed == true
    val actions = agentCardActionState(
        backend = backend,
        current = current,
        installed = installed,
        engineReady = ready,
        working = working,
    )
    val status = agentInstallStatusText(
        AgentInstallInfo(
            reported = info != null,
            installed = installed,
            version = info?.version,
            installVersion = info?.installVersion,
            installing = progress != null,
            engineReady = ready,
        ),
    )
    var confirming by remember(selectedThreadId, backend) { mutableStateOf(false) }
    if (confirming) AgentSwitchPrompt(graph, selectedThreadId, current, backend) { confirming = false }
    SettingsCard {
        SettingsCardBody {
            ToolCardHeader(
                title = backend.label,
                status = status,
                // 安装完成用语义成功色；这里只表达安装状态，不再重复“已登录”。
                statusColor = if (installed && !working) palette.cdp else palette.textSecondary,
                primary = {
                    if (actions.primaryStatic) {
                        // 使用中是静态标签，不再是深色实底的假按钮；全卡选中态只出现这一次。
                        SettingsInUseTag(Modifier.fillMaxWidth())
                    } else {
                        SettingsChoice(
                            label = actions.primaryLabel,
                            selected = true,
                            onClick = { confirming = true },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = actions.primaryEnabled,
                        )
                    }
                },
                secondary = {
                    AgentVersionPicker(graph, backend, info, actions.maintenanceLabel, actions.maintenanceEnabled)
                },
            )
            if (progress != null) {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "下载：${progress.stage}${progress.text?.let { " · $it" } ?: ""}",
                    color = palette.textSecondary,
                    fontSize = SettingsType.secondary,
                    lineHeight = SettingsType.secondaryLine,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(5.dp))
                Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(99.dp)).background(palette.high)) {
                    Box(
                        Modifier
                            .fillMaxWidth(agentInstallProgressFraction(progress.stage))
                            .height(4.dp)
                            .background(if (progress.stage == "failed") palette.danger else palette.accent),
                    )
                }
            }
        }
        // 模型来源/账号是卡内子区：low 浅底圆角，不再与后端名称平级；用留白代替分隔线。
        ModelSourceSection(
            graph = graph,
            backend = backend,
            info = info,
            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 2.dp, bottom = 14.dp),
        )
    }
}

/** 工具卡片头部：左侧名称与状态，右侧固定槽位的主操作（可空）和次级维护操作。 */
@Composable
private fun ToolCardHeader(
    title: String,
    status: String,
    statusColor: Color,
    primary: (@Composable () -> Unit)?,
    secondary: @Composable () -> Unit,
) {
    val palette = LocalDeskPalette.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stacked = maxWidth < ToolCardStackBreakpoint
        if (stacked) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = title,
                        color = palette.textPrimary,
                        fontSize = SettingsType.cardTitle,
                        lineHeight = SettingsType.cardTitleLine,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = status,
                        color = statusColor,
                        fontSize = SettingsType.secondary,
                        lineHeight = SettingsType.secondaryLine,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                    ToolCardActions(primary, secondary)
                }
            }
        } else {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = title,
                        color = palette.textPrimary,
                        fontSize = SettingsType.cardTitle,
                        lineHeight = SettingsType.cardTitleLine,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = status,
                        color = statusColor,
                        fontSize = SettingsType.secondary,
                        lineHeight = SettingsType.secondaryLine,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                ToolCardActions(primary, secondary)
            }
        }
    }
}

/** 操作槽固定宽度：保证所有卡片的主操作、维护按钮分别纵向对齐。 */
@Composable
private fun ToolCardActions(primary: (@Composable () -> Unit)?, secondary: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(ToolCardSlotSpacing)) {
        if (primary != null) {
            Box(Modifier.width(ToolCardPrimarySlotWidth), contentAlignment = Alignment.Center) { primary() }
        } else {
            // 工具链卡没有主操作，也保留同宽占位，让下载/卸载与 Agent 卡的重装/下载落在同一竖列。
            Spacer(Modifier.width(ToolCardPrimarySlotWidth))
        }
        Box(Modifier.width(ToolCardSecondarySlotWidth), contentAlignment = Alignment.Center) { secondary() }
    }
}

/** 按需工具链：清单来自 ToolchainCatalog，每项一张独立卡片，占用空间由 guest 内 dpkg 的 Installed-Size 相加。 */
@Composable
internal fun ToolchainRows(graph: AppGraph) {
    val statuses by graph.toolchains.statuses.collectAsState()
    LaunchedEffect(Unit) { graph.toolchains.refresh() }
    SettingsGroupTitle("按需工具链", Modifier.searchTarget("toolchains"))
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ToolchainCatalog.all.forEach { spec ->
            ToolchainCard(graph = graph, spec = spec, status = statuses[spec.id] ?: ToolchainStatus())
        }
    }
}

/** 单个工具链卡：下载/卸载与 Agent 卡的重装/下载同槽位、同为次级按钮。 */
@Composable
private fun ToolchainCard(graph: AppGraph, spec: ToolchainSpec, status: ToolchainStatus) {
    val palette = LocalDeskPalette.current
    val working = status.phase == ToolchainPhase.INSTALLING || status.phase == ToolchainPhase.REMOVING
    val action = toolchainActionState(status.phase)
    SettingsCard {
        SettingsCardBody {
            ToolCardHeader(
                title = spec.title,
                status = "${spec.description} · ${toolchainStatus(status)}",
                statusColor = if (status.phase == ToolchainPhase.ERROR) palette.danger else palette.textSecondary,
                primary = null,
                secondary = {
                    SettingsChoice(
                        label = action.label,
                        selected = false,
                        onClick = {
                            if (status.phase == ToolchainPhase.INSTALLED) graph.toolchains.uninstall(spec.id) else graph.toolchains.install(spec.id)
                        },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = action.enabled,
                    )
                },
            )
            if (working) {
                status.progress?.let { progress ->
                    Spacer(Modifier.height(8.dp))
                    Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(99.dp)).background(palette.high)) {
                        Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).height(4.dp).background(palette.accent))
                    }
                }
                status.message?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = it,
                        color = palette.textSecondary,
                        fontSize = SettingsType.secondary,
                        fontFamily = MonoFamily,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            status.message?.takeIf { status.phase == ToolchainPhase.ERROR }?.let {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = it,
                    color = palette.danger,
                    fontSize = SettingsType.secondary,
                    lineHeight = SettingsType.secondaryLine,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private fun toolchainStatus(status: ToolchainStatus): String = when (status.phase) {
    ToolchainPhase.INSTALLED -> "已安装 · ${formatSize(status.usedBytes)}"
    ToolchainPhase.INSTALLING -> "安装中" + (status.progress?.let { " ${(it * 100).toInt()}%" } ?: "")
    ToolchainPhase.REMOVING -> "正在卸载"
    ToolchainPhase.NOT_INSTALLED -> "未安装"
    ToolchainPhase.ERROR -> "失败"
    ToolchainPhase.UNKNOWN -> "检测中"
}

private fun formatSize(bytes: Long): String = if (bytes <= 0) "占用未知" else String.format(Locale.US, "%.1f MB", bytes / 1024.0 / 1024.0)
@Composable
internal fun AgentSwitchPrompt(
    graph: AppGraph, threadId: String, current: AgentBackend, backend: AgentBackend, dismiss: () -> Unit,
) {
    val sameOwner = graph.threads.thread(threadId)?.backend == backend
    com.mio.ui.components.GlassPrompt(
        onDismissRequest = dismiss,
        title = { Text("切换到 ${backend.label}？") },
        text = { Text("将停止 ${current.label} 的全部活动会话，保留历史记录。" +
            if (sameOwner) "切换后继续当前对话。" else "已有消息的对话会另开新会话。") },
        confirmButton = { close ->
            androidx.compose.material3.TextButton(onClick = {
                close()
                graph.agent.switchBackend(threadId, backend) {
                    graph.settings.selectAgentBackend(backend)
                    graph.threads.switchBackend(threadId, backend)
                }
            }) { Text("确认切换") }
        },
        dismissButton = { close -> androidx.compose.material3.TextButton(onClick = close) { Text("取消") } },
    )
}
