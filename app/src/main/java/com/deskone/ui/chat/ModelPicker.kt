package com.deskone.ui.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.deskone.AppGraph
import com.deskone.core.model.AgentBackend
import com.deskone.core.model.ChatThread
import com.deskone.core.model.ModelLabels
import com.deskone.core.model.ModelSource
import com.deskone.core.model.ModelSourceRef
import com.deskone.core.model.NativeModelRouting
import com.deskone.core.model.effortTitle
import com.deskone.dsh.AgentSessionCapabilities
import com.deskone.state.ModelSourceCatalog
import com.deskone.state.ProviderChoice
import com.deskone.state.ProviderModelChoice
import com.deskone.state.ProviderRecord
import com.deskone.theme.*
import com.deskone.ui.components.AnchoredPopup

/**
 * 输入框右侧的模型与推理等级入口。
 * 列表只来自当前会话的真实能力或当前来源下可路由的服务商：
 * 官方登录不混入第三方模型；服务商模式按服务商分组并支持按服务商名/模型 ID/显示名搜索。
 * 模型名称始终使用真实 ID，不美化大小写、不删除日期版本后缀。
 */
@Composable
internal fun AgentModelPicker(
    graph: AppGraph,
    thread: ChatThread,
    caps: AgentSessionCapabilities?,
    setupHint: String?,
    busy: Boolean,
) {
    val palette = LocalDeskPalette.current
    var expanded by remember(thread.id, thread.backend) { mutableStateOf(false) }
    var anchor by remember { mutableStateOf(Rect.Zero) }
    val providers by graph.providers.providers.collectAsState()
    val channels by graph.agent.channels.collectAsState()
    var search by remember(expanded) { mutableStateOf("") }
    var confirm by remember(thread.id) { mutableStateOf<Pair<ProviderChoice, ProviderModelChoice>?>(null) }
    var page by remember(expanded) { mutableIntStateOf(0) }

    val source = thread.modelSource ?: ModelSourceRef.fromThread(thread)?.source
    val providerMode = thread.backend != AgentBackend.NONE && ModelSourceCatalog.supportsSource(thread.backend) &&
        (source == ModelSource.PROVIDER || (source == null && !thread.isDraft && thread.modelChannelId != null))
    val providerChoices = remember(thread.backend, channels, providers, thread.id) {
        if (providerMode) ModelSourceCatalog.candidatesFor(thread.backend, channels.channels, providers) else emptyList()
    }
    val channelModels = remember(thread.id, thread.modelChannelId, caps?.model, channels, providers) {
        graph.agent.channelModelsFor(thread).ifEmpty {
            // 旧会话没有来源记录时，退回当前全局绑定服务商的模型顺序做 Claude 槽位展示映射。
            providers.firstOrNull { thread.backend.wire in it.bindings && it.available && !it.pending && it.models.isNotEmpty() }
                ?.models?.map { it.id.trim() }.orEmpty()
        }
    }
    val displayModel = displayModelId(thread.backend, caps?.model.orEmpty(), channelModels)
    val currentProviderId = thread.modelChannelId
        ?: providerChoices.firstOrNull { it.models.any { model -> model.displayName == displayModel } }?.id
        ?: providerChoices.firstOrNull()?.id
    val effort = caps?.effort?.let(::effortTitle)
    val summary = listOfNotNull(displayModel.takeIf { it.isNotBlank() }, effort?.takeIf { displayModel.isNotBlank() }).joinToString("  ")
    val modelLoading = busy || (caps == null && setupHint == null)

    Box(Modifier.onGloballyPositioned { anchor = it.boundsInWindow() }) {
        Row(
            modifier = Modifier.height(30.dp).clip(RoundedCornerShape(10.dp)).clickable(enabled = setupHint == null) { expanded = true }.padding(start = 8.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (modelLoading && summary.isBlank()) {
                CircularProgressIndicator(color = palette.textMuted, strokeWidth = 1.5.dp, modifier = Modifier.size(13.dp))
                Spacer(Modifier.width(4.dp))
            } else {
                Text(
                    summary,
                    color = if (setupHint != null) palette.textMuted else palette.textSecondary,
                    fontSize = DeskType.detail,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false).widthIn(max = 260.dp),
                )
            }
            if (setupHint == null) Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = null, tint = palette.textMuted, modifier = Modifier.size(16.dp))
        }
    }

    AnchoredPopup(expanded = expanded, onDismiss = { expanded = false }, anchorBounds = anchor, modifier = Modifier.width(360.dp)) {
        PopupCard {
            when (page) {
                0 -> {
                    ChoiceRow("模型", displayModel.ifBlank { "—" }) { page = 1 }
                    if (!caps?.efforts.isNullOrEmpty()) ChoiceRow("推理等级", effort ?: caps?.effort.orEmpty()) { page = 2 }
                }
                2 -> {
                    ChoiceRow("‹  推理等级", "") { page = 0 }
                    caps?.efforts.orEmpty().distinctBy { it.id }.forEach { option ->
                        PopupOption(option.label.ifBlank { effortTitle(option.id) }, option.description, option.id == caps?.effort) {
                            graph.agent.setEffort(thread.id, option.id, graph.shell::showToast)
                            expanded = false
                        }
                    }
                }
                else -> {
                    ChoiceRow("‹  模型", "") { page = 0 }
                    BasicTextField(
                        search,
                        { search = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                        textStyle = TextStyle(color = palette.textSecondary, fontSize = DeskType.detail),
                        decorationBox = { field ->
                            Box {
                                if (search.isEmpty()) Text(if (providerMode) "搜索服务商或模型…" else "搜索模型…", color = palette.textMuted, fontSize = DeskType.detail)
                                field()
                            }
                        },
                    )
                    val query = search.trim()
                    var count = 0
                    if (providerMode) {
                        providerChoices.forEach { provider ->
                            val items = provider.models.filter { model ->
                                query.isEmpty() || listOf(provider.name, model.modelId, model.displayName).any { it.contains(query, ignoreCase = true) }
                            }
                            if (items.isNotEmpty()) PopupHeading(provider.name)
                            items.forEach { model ->
                                count++
                                val selected = provider.id == currentProviderId && model.displayName == displayModel.takeIf { it.isNotBlank() }
                                PopupOption(model.displayName, null, selected) {
                                    expanded = false
                                    if (provider.id != currentProviderId) {
                                        confirm = provider to model
                                    } else {
                                        graph.agent.setModel(thread.id, model.requestModelId, graph.shell::showToast)
                                    }
                                }
                            }
                        }
                        if (count == 0) {
                            if (busy || caps == null) PopupOption("正在读取当前来源的模型…", null, false, enabled = false) {}
                            else PopupHeading(if (providerChoices.isEmpty()) "当前没有兼容且可用的服务商" else "没有匹配的模型")
                            if (providerChoices.isEmpty() && !busy) {
                                PopupOption("打开服务商设置", null, false) {
                                    expanded = false
                                    graph.shell.openProviders()
                                }
                            }
                        }
                    } else {
                        val options = caps?.models.orEmpty().distinctBy { it.id }.filter { option ->
                            query.isEmpty() || ModelLabels.extractModelId(option.id).contains(query, ignoreCase = true) ||
                                (option.label ?: "").contains(query, ignoreCase = true)
                        }
                        if (options.isNotEmpty()) PopupHeading(if (source == ModelSource.OFFICIAL_LOGIN) "${thread.backend.label} · 官方登录" else thread.backend.label)
                        options.forEach { option ->
                            count++
                            val optionId = ModelLabels.extractModelId(option.id)
                            val selected = optionId == displayModel || option.id == caps?.model
                            PopupOption(optionId, null, selected) {
                                expanded = false
                                graph.agent.setModel(thread.id, option.id, graph.shell::showToast)
                            }
                        }
                        if (count == 0) {
                            if (busy || caps == null) PopupOption("正在读取账号可用模型…", null, false, enabled = false) {}
                            else PopupHeading(if (source == ModelSource.OFFICIAL_LOGIN) "当前账号没有报告可用模型" else "没有匹配的模型")
                            if (caps != null && !busy) PopupOption("重新读取模型列表", null, false) {
                                graph.agent.loadModels(thread.id, graph.shell::showToast)
                            }
                        }
                    }
                }
            }
        }
    }
    confirm?.let { (provider, model) ->
        com.deskone.ui.components.GlassPrompt(
            onDismissRequest = { confirm = null },
            title = { Text("切换到 ${provider.name}？") },
            text = { Text("将把 ${thread.backend.label} 的模型来源切换为该服务商。已有消息的对话会保留原来源和记录，并新建一个预备对话继续输入。") },
            confirmButton = {
                TextButton(onClick = {
                    confirm = null
                    val draft = ChatDraftMemory.get(thread.id)
                    graph.agent.switchProvider(thread, provider.id, model.requestModelId, { ChatDraftMemory.put(it, draft) }, graph.shell::showToast)
                }) { Text("切换") }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("取消") } },
        )
    }
}

/** 显示真实模型 ID；Claude 服务商槽位映射回渠道里的真实模型，其余原样保留。 */
internal fun displayModelId(backend: AgentBackend, rawModel: String, channelModels: List<String>): String {
    val raw = ModelLabels.extractModelId(rawModel)
    if (raw.isBlank()) return ""
    if (backend == AgentBackend.CLAUDE_CODE && channelModels.isNotEmpty()) {
        NativeModelRouting.claudeSlotMap(channelModels)[raw]?.let { return it }
    }
    return raw
}

@Composable
private fun ChoiceRow(title: String, value: String, onClick: () -> Unit) {
    val palette = LocalDeskPalette.current
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, color = palette.textPrimary, fontSize = DeskType.detail)
        Spacer(Modifier.width(16.dp))
        Text(
            value,
            Modifier.weight(1f),
            color = palette.textMuted,
            fontSize = DeskType.detail,
            textAlign = androidx.compose.ui.text.style.TextAlign.End,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (value.isNotBlank()) Text("  ›", color = palette.textMuted)
    }
}
