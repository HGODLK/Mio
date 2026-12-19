package com.deskone.ui.settings

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import com.deskone.AppGraph
import com.deskone.core.model.AgentBackend
import com.deskone.core.model.ModelSource
import com.deskone.motion.deskTween
import com.deskone.state.ModelSourceCatalog
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette

private val ModelSourceOptions = listOf(ModelSource.OFFICIAL_LOGIN, ModelSource.PROVIDER)

/**
 * Claude Code / Codex 各自独立的模型来源分段控件（官方登录 / 服务商）。
 * 高度 36dp、外圆角 12dp、内边距 3dp、选中胶囊 9dp、13sp、滑动 220ms，无阴影。
 * 选中胶囊用 accent 实底 + onAccent 文字，未选中只用低对比灰底，选中态清晰可辨。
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
                .background(palette.accent),
        )
        Row(Modifier.fillMaxWidth().fillMaxHeight()) {
            ModelSourceOptions.forEach { option ->
                val active = option == selected
                val labelColor by animateColorAsState(
                    targetValue = if (active) palette.onAccent else palette.textSecondary,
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
 * 模型来源：只保留“官方登录 | 服务商”切换与一行简洁状态/操作。
 * 不再内联服务商列表、账号模型列表或搜索框；服务商与模型的完整管理交给“服务商管理”二级页。
 */
@Composable
internal fun ModelSourceSection(graph: AppGraph, backend: AgentBackend, modifier: Modifier = Modifier) {
    if (!ModelSourceCatalog.supportsSource(backend)) return
    val palette = LocalDeskPalette.current
    val snapshot by graph.agent.snapshot.collectAsState()
    val storedSources by graph.agent.modelSources.sources.collectAsState()
    val selectedChannels by graph.agent.modelSources.selectedChannels.collectAsState()
    val channels by graph.agent.channels.collectAsState()
    val providers by graph.providers.providers.collectAsState()
    val officialAuth by graph.agent.officialAuth.collectAsState()
    val info = snapshot.backends.firstOrNull { it.id == backend.wire }
    val candidates = remember(backend, channels, providers) {
        ModelSourceCatalog.candidatesFor(backend, channels.channels, providers)
    }
    val source = ModelSourceCatalog.effectiveSource(storedSources[backend.wire], candidates)
    val auth = officialAuth[backend.wire]

    // 官方模式只查询登录状态；账号可用模型由会话/模型选择器按需读取，设置页不再为了展示列表去探测模型。
    LaunchedEffect(backend, source) {
        if (source == ModelSource.OFFICIAL_LOGIN) graph.agent.refreshOfficialAuth(backend.wire)
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("模型来源", color = palette.textPrimary, fontSize = DeskType.body, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(12.dp))
            ModelSourceSegmented(source, onSelect = { next ->
                graph.agent.setModelSource(backend, next, report = graph.shell::showToast)
            })
        }
        if (source == ModelSource.OFFICIAL_LOGIN) {
            OfficialSourceStatus(
                graph = graph,
                backend = backend,
                authState = auth?.auth,
                authMessage = auth?.message?.takeIf { it.isNotBlank() && it != "登录成功" } ?: info?.oauth?.takeIf { it.isNotBlank() },
            )
        } else {
            ProviderSourceStatus(
                graph = graph,
                currentName = ModelSourceCatalog.effectiveChannel(
                    backend = backend,
                    source = source,
                    storedChannelId = selectedChannels[backend.wire],
                    channels = channels.channels,
                    candidates = candidates,
                )?.name,
                hasCandidates = candidates.isNotEmpty(),
            )
        }
    }
}

/** 官方登录：一行登录状态（必要时再带一行账号信息）和登录相关按钮；仅官方模式展示。 */
@Composable
private fun OfficialSourceStatus(
    graph: AppGraph,
    backend: AgentBackend,
    authState: String?,
    authMessage: String?,
) {
    val palette = LocalDeskPalette.current
    val busy by graph.agent.busy.collectAsState()
    val working = backend.wire in busy
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                when (authState) {
                    "ok" -> "官方账号 · 已登录"
                    "missing" -> "官方账号 · 未登录"
                    "unknown" -> "官方账号 · 登录状态未知"
                    else -> "官方账号 · 正在读取登录状态"
                },
                color = if (authState == "ok") palette.cdp else palette.textSecondary,
                fontSize = DeskType.detail,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            authMessage?.let {
                Text("当前账号：$it", color = palette.textMuted, fontSize = DeskType.caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (authState == "missing") {
                SettingsChoice("登录", true, { graph.agent.loginBackend(backend.wire) }, enabled = !working)
            } else {
                SettingsChoice("重新登录", true, { graph.agent.loginBackend(backend.wire, force = true) }, enabled = !working)
                SettingsChoice("退出登录", false, { graph.agent.logoutProvider(backend.wire) }, enabled = !working && authState == "ok")
            }
        }
    }
}

/** 服务商模式：只显示当前服务商（或缺失提示）与一个紧凑的“管理服务商”文字入口。 */
@Composable
private fun ProviderSourceStatus(graph: AppGraph, currentName: String?, hasCandidates: Boolean) {
    val palette = LocalDeskPalette.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            when {
                currentName != null -> "当前：$currentName"
                hasCandidates -> "尚未选择服务商"
                else -> "没有兼容服务商"
            },
            color = if (currentName != null) palette.textSecondary else palette.textMuted,
            fontSize = DeskType.detail,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        // 紧凑文字入口：点开永远先进入全部服务商列表（ProviderSettingsSection 初始目标固定为列表）。
        Text(
            "管理服务商 ›",
            color = palette.accent,
            fontSize = DeskType.detail,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable { graph.shell.openProviders() }
                .padding(horizontal = 6.dp, vertical = 4.dp),
        )
    }
}
