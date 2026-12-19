package com.deskone.ui.settings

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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deskone.AppGraph
import com.deskone.core.model.AgentBackend
import com.deskone.core.model.ModelLabels
import com.deskone.core.model.ModelSource
import com.deskone.core.model.ModelSourceRef
import com.deskone.motion.deskTween
import com.deskone.state.ModelSourceCatalog
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette

/**
 * Claude Code / Codex 各自独立的模型来源分段控件（官方登录 / 服务商）。
 * 高度 36dp、外圆角 12dp、内边距 3dp、选中胶囊 9dp、13sp、滑动 220ms，无阴影、无珊瑚红。
 */
@Composable
internal fun ModelSourceSegmented(
    selected: ModelSource,
    onSelect: (ModelSource) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalDeskPalette.current
    val options = listOf(ModelSource.OFFICIAL_LOGIN, ModelSource.PROVIDER)
    BoxWithConstraints(
        modifier
            .width(196.dp)
            .height(36.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(palette.container)
            .padding(3.dp),
    ) {
        val slide by animateDpAsState(if (selected == options.first()) 0.dp else maxWidth / 2, deskTween(220), label = "模型来源胶囊")
        Box(
            Modifier
                .offset(x = slide)
                .width(maxWidth / 2)
                .fillMaxHeight()
                .clip(RoundedCornerShape(9.dp))
                .background(palette.selected),
        )
        Row(Modifier.fillMaxWidth().fillMaxHeight()) {
            options.forEach { option ->
                val active = option == selected
                Box(
                    Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(9.dp)).clickable { if (!active) onSelect(option) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        option.label,
                        color = if (active) palette.textPrimary else palette.textMuted,
                        fontSize = 13.sp,
                        fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                    )
                }
            }
        }
    }
}

@Composable
internal fun ModelSourceSection(graph: AppGraph, backend: AgentBackend, modifier: Modifier = Modifier) {
    if (!ModelSourceCatalog.supportsSource(backend)) return
    val palette = LocalDeskPalette.current
    val snapshot by graph.agent.snapshot.collectAsState()
    val storedSources by graph.agent.modelSources.sources.collectAsState()
    val channels by graph.agent.channels.collectAsState()
    val providers by graph.providers.providers.collectAsState()
    val officialAuth by graph.agent.officialAuth.collectAsState()
    val sourceModels by graph.agent.sourceModels.collectAsState()
    val info = snapshot.backends.firstOrNull { it.id == backend.wire }
    val candidates = remember(backend, channels, providers) {
        ModelSourceCatalog.candidatesFor(backend, channels.channels, providers)
    }
    val source = ModelSourceCatalog.effectiveSource(storedSources[backend.wire], candidates)
    val auth = officialAuth[backend.wire]
    var probing by remember(backend, source) { mutableStateOf(false) }
    var probeError by remember(backend, source) { mutableStateOf<String?>(null) }
    var search by remember(backend, source) { mutableStateOf("") }
    val officialKey = backend.wire + "/official"
    val cachedOfficial = sourceModels[officialKey]

    LaunchedEffect(backend, source, cachedOfficial, auth?.auth) {
        if (source != ModelSource.OFFICIAL_LOGIN) return@LaunchedEffect
        graph.agent.refreshOfficialAuth(backend.wire)
        if (cachedOfficial == null && auth?.auth != "missing") {
            probing = true
            probeError = null
            graph.agent.probeSourceModels(backend, ModelSourceRef(ModelSource.OFFICIAL_LOGIN))
                .onFailure { probeError = it.message ?: "无法读取账号可用模型" }
            probing = false
        }
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("模型来源", color = palette.textPrimary, fontSize = DeskType.body, fontWeight = FontWeight.Medium)
                Text(
                    if (source == ModelSource.OFFICIAL_LOGIN) "只显示该账号实际可用的模型，不使用第三方服务商" else "只显示协议兼容且能实际路由的服务商模型",
                    color = palette.textMuted, fontSize = DeskType.caption, lineHeight = 17.sp,
                )
            }
            Spacer(Modifier.width(12.dp))
            ModelSourceSegmented(source, onSelect = { next ->
                graph.agent.setModelSource(backend, next, report = graph.shell::showToast)
            })
        }
        if (source == ModelSource.OFFICIAL_LOGIN) {
            OfficialSourcePanel(
                graph = graph,
                backend = backend,
                authState = auth?.auth,
                authMessage = auth?.message?.takeIf { it.isNotBlank() && it != "登录成功" } ?: info?.oauth?.takeIf { it.isNotBlank() },
                probing = probing,
                probeError = probeError,
                models = cachedOfficial.orEmpty(),
                onRetry = {
                    probeError = null
                    graph.agent.setModelSource(backend, ModelSource.OFFICIAL_LOGIN, report = graph.shell::showToast)
                },
            )
        } else {
            ProviderSourcePanel(
                graph = graph,
                candidates = candidates,
                search = search,
                onSearch = { search = it },
            )
        }
    }
}

@Composable
private fun OfficialSourcePanel(
    graph: AppGraph,
    backend: AgentBackend,
    authState: String?,
    authMessage: String?,
    probing: Boolean,
    probeError: String?,
    models: List<com.deskone.dsh.AgentOption>,
    onRetry: () -> Unit,
) {
    val palette = LocalDeskPalette.current
    val busy by graph.agent.busy.collectAsState()
    val working = backend.wire in busy
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    when (authState) {
                        "ok" -> "${backend.label} 官方账号 · 已登录"
                        "missing" -> "${backend.label} 官方账号 · 未登录"
                        "unknown" -> "${backend.label} 官方账号 · 登录状态未知"
                        else -> "${backend.label} 官方账号 · 正在读取登录状态"
                    },
                    color = if (authState == "ok") palette.cdp else palette.textSecondary,
                    fontSize = DeskType.detail,
                )
                authMessage?.let { Text("当前账号：$it", color = palette.textMuted, fontSize = DeskType.caption, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            if (authState == "missing") {
                SettingsChoice("登录", false, { graph.agent.loginBackend(backend.wire) }, enabled = !working)
            } else {
                SettingsChoice("重新登录", false, { graph.agent.loginBackend(backend.wire, force = true) }, enabled = !working)
                Spacer(Modifier.width(6.dp))
                SettingsChoice("退出登录", false, { graph.agent.logoutProvider(backend.wire) }, enabled = !working && authState == "ok")
            }
        }
        Text("当前账号可用模型", color = palette.textSecondary, fontSize = DeskType.caption, fontWeight = FontWeight.Medium)
        when {
            probing -> Text("正在读取账号可用模型…", color = palette.textMuted, fontSize = DeskType.caption)
            probeError != null -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("读取失败：$probeError", color = palette.danger, fontSize = DeskType.caption, modifier = Modifier.weight(1f))
                SettingsChoice("重试", false, onRetry)
            }
            authState == "missing" -> Text("登录后显示该账号实际可用的模型。", color = palette.textMuted, fontSize = DeskType.caption)
            models.isEmpty() -> Text("平台没有报告可用模型；可尝试重新登录或刷新。", color = palette.textMuted, fontSize = DeskType.caption)
            else -> Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                models.distinctBy { it.id }.forEach { option ->
                    val id = ModelLabels.extractModelId(option.id).ifBlank { option.id }
                    Text(id, color = palette.textSecondary, fontSize = DeskType.detail, modifier = Modifier.padding(vertical = 3.dp))
                }
            }
        }
    }
}

@Composable
private fun ProviderSourcePanel(
    graph: AppGraph,
    candidates: List<com.deskone.state.ProviderChoice>,
    search: String,
    onSearch: (String) -> Unit,
) {
    val palette = LocalDeskPalette.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("服务商与模型", color = palette.textSecondary, fontSize = DeskType.caption, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            SettingsChoice("管理服务商", false, { graph.shell.openProviders() })
        }
        if (candidates.isEmpty()) {
            Text("还没有兼容且可用的服务商，请先在服务商管理中添加并配置模型。", color = palette.textMuted, fontSize = DeskType.caption, lineHeight = 18.sp)
            return@Column
        }
        BasicTextField(
            search,
            onSearch,
            singleLine = true,
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(palette.low).padding(horizontal = 10.dp, vertical = 8.dp),
            textStyle = TextStyle(color = palette.textSecondary, fontSize = DeskType.detail),
            decorationBox = { field ->
                Box {
                    if (search.isEmpty()) Text("搜索服务商、模型 ID 或显示名称…", color = palette.textMuted, fontSize = DeskType.detail)
                    field()
                }
            },
        )
        val query = search.trim()
        val filtered = candidates.mapNotNull { provider ->
            val models = provider.models.filter { model ->
                query.isEmpty() || listOf(provider.name, model.modelId, model.displayName).any { it.contains(query, ignoreCase = true) }
            }
            if (models.isEmpty()) null else provider to models
        }
        if (filtered.isEmpty()) {
            Text("没有匹配的服务商或模型", color = palette.textMuted, fontSize = DeskType.caption)
        } else {
            filtered.forEach { (provider, models) ->
                Text(provider.name, color = palette.textPrimary, fontSize = DeskType.detail, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 4.dp))
                models.forEach { model ->
                    Text(model.displayName, color = palette.textSecondary, fontSize = DeskType.detail, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 10.dp, top = 2.dp, bottom = 2.dp))
                }
            }
        }
    }
}
