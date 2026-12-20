package com.mio.ui.settings

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mio.AppGraph
import com.mio.core.model.AgentBackend
import com.mio.core.model.ModelSource
import com.mio.dsh.AgentBackendAuthView
import com.mio.dsh.AgentBackendInfo
import com.mio.motion.deskTween
import com.mio.state.ModelSourceCatalog
import com.mio.theme.LocalDeskPalette

private val ModelSourceOptions = listOf(ModelSource.OFFICIAL_LOGIN, ModelSource.PROVIDER)

/**
 * Claude Code / Codex 各自独立的模型来源分段控件（官方登录 / 服务商）。
 * 高度 36dp、外圆角 12dp、内边距 3dp、选中胶囊 9dp、13sp、滑动 220ms，无阴影。
 * 选中胶囊用中性浮层（textPrimary 低透明度叠在 high 轨道上），只靠对比与字重区分，
 * 不再占用卡片的强调色——每张卡的 accent 留给“使用”或“使用中”。
 */
@Composable
internal fun ModelSourceSegmented(
    selected: ModelSource,
    onSelect: (ModelSource) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalDeskPalette.current
    BoxWithConstraints(
        modifier
            .width(196.dp)
            .height(36.dp)
            .clip(RoundedCornerShape(12.dp))
            // 轨道用 high 而不是 container：设置卡片本身也是 container 底，否则分段外框会隐身。
            .background(palette.high)
            .padding(3.dp),
    ) {
        val slide by animateDpAsState(
            if (selected == ModelSourceOptions.first()) 0.dp else maxWidth / 2,
            deskTween(220),
            label = "模型来源胶囊",
        )
        Box(
            Modifier
                .offset(x = slide)
                .width(maxWidth / 2)
                .fillMaxHeight()
                .clip(RoundedCornerShape(9.dp))
                .background(palette.textPrimary.copy(alpha = 0.12f)),
        )
        Row(Modifier.fillMaxWidth().fillMaxHeight()) {
            ModelSourceOptions.forEach { option ->
                val active = option == selected
                val labelColor by animateColorAsState(
                    targetValue = if (active) palette.textPrimary else palette.textSecondary,
                    animationSpec = deskTween(220),
                    label = "模型来源文字",
                )
                Box(
                    Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(9.dp)).clickable { if (!active) onSelect(option) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        option.label,
                        color = labelColor,
                        fontSize = 13.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/**
 * Agent 卡内的模型来源 / 账号子区（浅底圆角、与卡头用分隔线和缩进分层）：
 * - Claude Code / Codex：来源分段 + 当前来源一行 + 唯一的“管理服务商 ›”；官方模式下登录状态只在这里出现。
 * - DSH：不显示分段，只显示“服务商：当前 xxx”和同款文字入口。
 * - Antigravity：只有官方账号登录，不显示分段和服务商入口，账号状态与登录操作也只在这里出现。
 */
@Composable
internal fun ModelSourceSection(
    graph: AppGraph,
    backend: AgentBackend,
    info: AgentBackendInfo?,
    modifier: Modifier = Modifier,
) {
    when (agentSourceKind(backend)) {
        AgentSourceKind.DSH_PROVIDER -> DshProviderSource(
            graph = graph,
            info = info,
            onManageProviders = { graph.shell.openProviders() },
            modifier = modifier,
        )
        AgentSourceKind.SWITCHABLE -> SwitchableSourceSection(graph, backend, info, modifier)
        AgentSourceKind.OFFICIAL_ONLY -> OfficialOnlySection(graph, backend, info, modifier)
        null -> Unit
    }
}

/** 卡内子区的统一外壳：浅底、14dp 圆角、内边距 12/10，与外层卡片容器形成层次。 */
@Composable
private fun SourceSubsection(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val palette = LocalDeskPalette.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(palette.low)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content,
    )
}

/** Claude Code / Codex：分段切换来源，官方模式展示登录状态与账号操作，服务商模式展示当前服务商。 */
@Composable
private fun SwitchableSourceSection(
    graph: AppGraph,
    backend: AgentBackend,
    info: AgentBackendInfo?,
    modifier: Modifier = Modifier,
) {
    val palette = LocalDeskPalette.current
    val storedSources by graph.agent.modelSources.sources.collectAsState()
    val selectedChannels by graph.agent.modelSources.selectedChannels.collectAsState()
    val channels by graph.agent.channels.collectAsState()
    val providers by graph.providers.providers.collectAsState()
    val officialAuth by graph.agent.officialAuth.collectAsState()
    val candidates = remember(backend, channels, providers) {
        ModelSourceCatalog.candidatesFor(backend, channels.channels, providers)
    }
    val source = ModelSourceCatalog.effectiveSource(storedSources[backend.wire], candidates)
    val auth = officialAuth[backend.wire]
    // 官方模式只查询登录状态；账号可用模型由会话/模型选择器按需读取。
    LaunchedEffect(backend, source) {
        if (source == ModelSource.OFFICIAL_LOGIN) graph.agent.refreshOfficialAuth(backend.wire)
    }
    SourceSubsection(modifier) {
        // 窄屏时把标题与分段上下排，避免 196dp 的分段把“模型来源”挤没；所有卡片使用同一断点。
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth < 280.dp) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("模型来源", color = palette.textPrimary, fontSize = SettingsType.body, fontWeight = FontWeight.Medium)
                    ModelSourceSegmented(
                        selected = source,
                        onSelect = { next -> graph.agent.setModelSource(backend, next, report = graph.shell::showToast) },
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("模型来源", color = palette.textPrimary, fontSize = SettingsType.body, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                    ModelSourceSegmented(
                        selected = source,
                        onSelect = { next -> graph.agent.setModelSource(backend, next, report = graph.shell::showToast) },
                    )
                }
            }
        }
        if (source == ModelSource.OFFICIAL_LOGIN) {
            OfficialAccountBlock(
                graph = graph,
                backend = backend,
                info = info,
                auth = auth,
                requireInstalled = false,
                // 官方模式下“管理服务商 ›”也保留在当前来源这一行，全卡只有这一个服务商入口。
                statusTrailing = { ProviderManageLink(onClick = { graph.shell.openProviders() }) },
            )
        } else {
            ProviderSourceRow(
                currentName = ModelSourceCatalog.effectiveChannel(
                    backend = backend,
                    source = source,
                    storedChannelId = selectedChannels[backend.wire],
                    channels = channels.channels,
                    candidates = candidates,
                )?.name,
                hasCandidates = candidates.isNotEmpty(),
                onManageProviders = { graph.shell.openProviders() },
            )
        }
    }
}

/** DSH：没有官方登录分段，只显示当前绑定服务商和与 Claude/Codex 相同的文字入口。 */
@Composable
private fun DshProviderSource(
    graph: AppGraph,
    info: AgentBackendInfo?,
    onManageProviders: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalDeskPalette.current
    val providers by graph.providers.providers.collectAsState()
    val boundNames = providers
        .filter { it.bindings.contains(AgentBackend.DSH.wire) && it.available && it.hasKey && !it.pending }
        .map { it.name }
    val currentName = dshProviderName(info?.activeChannel?.name, boundNames)
    SourceSubsection(modifier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                providerSourceLine(currentName, hasCandidates = false, missingLabel = "服务商：未绑定"),
                color = if (currentName != null) palette.textSecondary else palette.textMuted,
                fontSize = SettingsType.secondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            ProviderManageLink(onClick = onManageProviders)
        }
    }
}

/** Antigravity：只有官方账号登录，不显示来源分段，也不提供服务商入口。 */
@Composable
private fun OfficialOnlySection(
    graph: AppGraph,
    backend: AgentBackend,
    info: AgentBackendInfo?,
    modifier: Modifier = Modifier,
) {
    val palette = LocalDeskPalette.current
    val officialAuth by graph.agent.officialAuth.collectAsState()
    val host by graph.agent.hostState.collectAsState()
    LaunchedEffect(backend, info?.installed, host.phase) {
        if (info?.installed == true) graph.agent.refreshOfficialAuth(backend.wire)
    }
    SourceSubsection(modifier) {
        Text("账号登录", color = palette.textPrimary, fontSize = SettingsType.body, fontWeight = FontWeight.Medium)
        OfficialAccountBlock(
            graph = graph,
            backend = backend,
            info = info,
            auth = officialAuth[backend.wire],
            requireInstalled = true,
            statusTrailing = null,
        )
    }
}

/** 服务商模式：当前服务商（或缺失提示）+ 唯一的“管理服务商 ›”文字入口。 */
@Composable
private fun ProviderSourceRow(currentName: String?, hasCandidates: Boolean, onManageProviders: () -> Unit) {
    val palette = LocalDeskPalette.current
    val hasCurrent = !currentName.isNullOrBlank()
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            providerSourceLine(currentName, hasCandidates, missingLabel = "服务商：没有兼容服务商"),
            color = if (hasCurrent) palette.textSecondary else palette.textMuted,
            fontSize = SettingsType.secondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        ProviderManageLink(onClick = onManageProviders)
    }
}

/**
 * 官方登录状态块：登录状态 + 账号只在这里出现一次。
 * 账号信息经过 [accountLabel] 过滤，ok/missing 或说明句不会变成“当前账号：ok”。
 */
@Composable
private fun OfficialAccountBlock(
    graph: AppGraph,
    backend: AgentBackend,
    info: AgentBackendInfo?,
    auth: AgentBackendAuthView?,
    requireInstalled: Boolean,
    statusTrailing: (@Composable () -> Unit)? = null,
) {
    val palette = LocalDeskPalette.current
    val busy by graph.agent.busy.collectAsState()
    val working = backend.wire in busy
    val state = if (requireInstalled && info?.installed != true) OfficialLoginState.UNKNOWN
        else officialLoginState(auth?.auth, info?.auth).let {
            if (it == OfficialLoginState.LOADING && auth != null) OfficialLoginState.UNKNOWN else it
        }
    // 没有账号信息就不占一行；状态字段里的原始值一律不展示。
    val account = if (state == OfficialLoginState.LOGGED_IN) accountLabel(auth?.message, info?.oauth, info?.auth) else null
    val installed = info?.installed == true
    val actions = officialAuthActions(state, allowLogout = officialLogoutSupported(backend))
    val statusColor by animateColorAsState(
        targetValue = when (state) {
            OfficialLoginState.LOGGED_IN -> palette.cdp
            OfficialLoginState.LOGGED_OUT -> palette.textSecondary
            else -> palette.textMuted
        },
        animationSpec = deskTween(180),
        label = "官方账号登录状态色",
    )
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                SettingsStateSwitch(
                    target = state,
                    modifier = Modifier.fillMaxWidth(),
                    label = "官方账号登录状态",
                ) { value ->
                    val currentState = value as? OfficialLoginState ?: state
                    Text(
                        if (requireInstalled && !installed) "请先下载 ${backend.label}" else officialLoginLabel(currentState),
                        modifier = Modifier.clickable(enabled = installed && currentState == OfficialLoginState.UNKNOWN) {
                            graph.agent.refreshOfficialAuth(backend.wire)
                        },
                        color = statusColor,
                        fontSize = SettingsType.secondary,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (state == OfficialLoginState.LOGGED_IN) com.mio.ui.components.QuotaView(auth)
                SettingsReveal(visible = account != null, durationMillis = 190) {
                    account?.let {
                        Text("账号：$it", color = palette.textSecondary, fontSize = SettingsType.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            statusTrailing?.invoke()
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            actions.forEach { action ->
                // 登录相关动作全部是低强调次级按钮，卡片的 accent 只留给“使用 / 使用中”。
                SettingsChoice(
                    label = officialAuthActionLabel(action),
                    selected = false,
                    onClick = {
                        when (action) {
                            OfficialAuthAction.LOGIN -> graph.agent.loginBackend(backend.wire)
                            OfficialAuthAction.RELOGIN -> graph.agent.loginBackend(backend.wire, force = true)
                            OfficialAuthAction.LOGOUT -> graph.agent.logoutProvider(backend.wire)
                        }
                    },
                    enabled = officialAuthActionEnabled(action, state, working) && (!requireInstalled || installed),
                )
            }
        }
    }
}

/** Claude Code / Codex / DSH 共用的唯一服务商管理文字入口，样式与旧的服务商模式入口一致。 */
@Composable
private fun ProviderManageLink(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val palette = LocalDeskPalette.current
    Text(
        "管理服务商 ›",
        color = palette.accent,
        fontSize = SettingsType.secondary,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable { onClick() }
            .padding(horizontal = 6.dp, vertical = 4.dp),
    )
}
