package com.mio.ui.chat

import com.mio.ui.components.menuTransition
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
import androidx.compose.animation.*
import com.mio.motion.deskTween
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mio.AppGraph
import com.mio.core.model.AgentBackend
import com.mio.core.model.ChatThread
import com.mio.core.model.ModelLabels
import com.mio.core.model.ModelSource
import com.mio.core.model.ModelSourceRef
import com.mio.core.model.NativeModelRouting
import com.mio.core.model.effortTitle
import com.mio.dsh.AgentOption
import com.mio.dsh.AgentSessionCapabilities
import com.mio.state.ModelSourceCatalog
import com.mio.state.ProviderChoice
import com.mio.state.ProviderModelChoice
import com.mio.theme.*
import com.mio.ui.components.AnchoredPopup

/**
 * 输入框右侧的模型与推理等级入口。
 * 官方登录只列出官方能力模型；服务商只列出当前渠道由主机裁剪确认的模型，换服务商时原子切换来源。
 * 旧会话（来源隔离之前创建，主机没有来源记录）只读提示新建对话，不再展示混合模型列表。
 * 模型名称始终使用真实 ID，不美化大小写、不删除版本后缀。
 * 根页在下一轮可选项之后只读展示 [replyUsage]（最近一条已完成回复的实际模型与 Token），无数据时整块不显示。
 */
@Composable
internal fun AgentModelPicker(
    graph: AppGraph,
    thread: ChatThread,
    caps: AgentSessionCapabilities?,
    setupHint: String?,
    busy: Boolean,
    replyUsage: ReplyUsage? = null,
    trigger: Int = 0,
) {
    val palette = LocalDeskPalette.current
    var expanded by remember(thread.id, thread.backend) { mutableStateOf(false) }
    var anchor by remember { mutableStateOf(Rect.Zero) }
    val providers by graph.providers.providers.collectAsState()
    val channels by graph.agent.channels.collectAsState()
    androidx.compose.runtime.LaunchedEffect(trigger) { if (trigger > 0) expanded = true }
    var search by remember(thread.id) { mutableStateOf("") }
    var confirm by remember(thread.id) { mutableStateOf<Pair<ProviderChoice, ProviderModelChoice>?>(null) }
    var page by remember(thread.id) { mutableIntStateOf(0) }
    androidx.compose.runtime.LaunchedEffect(expanded) {
        if (!expanded) {
            kotlinx.coroutines.delay(235)
            page = 0
            search = ""
        }
    }

    val source = thread.modelSource ?: ModelSourceRef.fromThread(thread)?.source
    val sourceAware = thread.backend != AgentBackend.NONE && ModelSourceCatalog.supportsSource(thread.backend)
    val providerMode = sourceAware && source == ModelSource.PROVIDER
    val auth by graph.agent.officialAuth.collectAsState()
    androidx.compose.runtime.LaunchedEffect(expanded, thread.backend, source) {
        if (expanded && !providerMode && (source != null || thread.backend == AgentBackend.ANTIGRAVITY))
            graph.agent.refreshOfficialAuth(thread.backend.wire)
    }
    val legacy = sourceAware && thread.backend != AgentBackend.DSH && !thread.isDraft && source == null
    val channelModels = remember(thread.id, thread.modelChannelId, channels, providers) {
        graph.agent.channelModelsFor(thread)
    }
    val displayModel = ModelSourceCatalog.displayModelId(
        backend = thread.backend,
        capsModel = caps?.model,
        options = caps?.models.orEmpty(),
        providerSource = providerMode,
        channelModels = channelModels,
    )
    val currentRequest = caps?.model.orEmpty()
    // 当前服务商的模型以主机按来源裁剪后的能力为准；其他服务商用于原子切换，槽位映射与主机一致。
    val baseChoices = remember(thread.backend, channels.channels, providers, providerMode, thread.id, thread.modelChannelId) {
        if (providerMode) ModelSourceCatalog.candidatesFor(thread.backend, channels.channels, providers) else emptyList()
    }
    val scopedCurrent = remember(caps?.models, caps?.model, providerMode, baseChoices, thread.modelChannelId) {
        val options = caps?.models.orEmpty()
        if (!providerMode) emptyList() else options.mapNotNull { option ->
            val actual = ModelSourceCatalog.actualModelOf(options, option.id) ?: return@mapNotNull null
            ProviderModelChoice(modelId = actual, requestModelId = option.id, displayName = baseChoices.find { it.id == thread.modelChannelId }?.models?.find { it.modelId == actual }?.displayName ?: actual)
        }
    }
    val currentProviderId = thread.modelChannelId
        ?: baseChoices.firstOrNull { it.models.any { model -> model.requestModelId == currentRequest || model.modelId == displayModel } }?.id
        ?: baseChoices.firstOrNull()?.id
    val providerChoices = if (!providerMode) emptyList() else buildList {
        baseChoices.forEach { choice ->
            add(if (choice.id == currentProviderId && scopedCurrent.isNotEmpty()) choice.copy(models = scopedCurrent) else choice)
        }
        if (!currentProviderId.isNullOrBlank() && none { it.id == currentProviderId } && scopedCurrent.isNotEmpty()) {
            add(ProviderChoice(currentProviderId, thread.modelChannelName?.takeIf { it.isNotBlank() } ?: currentProviderId, scopedCurrent))
        }
    }

    val currentName = if (providerMode) providerChoices.find { it.id == currentProviderId }?.models
        ?.find { it.requestModelId == currentRequest || it.modelId == displayModel }?.displayName ?: displayModel
        else caps?.models?.find { it.id == currentRequest }?.let(::officialOptionDisplay) ?: displayModel
    val effort = caps?.effort?.let(::effortTitle)
    val summary = when {
        legacy -> "旧会话"
        caps == null && setupHint == null && !busy -> "模型未加载"
        else -> listOfNotNull(
            currentName.takeIf { it.isNotBlank() },
            effort?.takeIf { displayModel.isNotBlank() && !legacy },
        ).joinToString("  ")
    }
    // 只有确实有请求在途（preparing / 模型切换 / 回退）且还没有能力时才显示加载圆；
    // 自动 attach 失败后显示“模型未加载”，点开弹窗即可手动重试，不再假装一直在读取。
    val modelLoading = busy && summary.isBlank() && setupHint == null && !legacy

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
                    color = if (setupHint != null || legacy) palette.textMuted else palette.textSecondary,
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
        PopupCard(animateSize = false) {
            AnimatedContent(page, transitionSpec = {
                menuTransition(if (targetState == 0) -1 else 1)
            }, label = "选择器切页") { shown ->
                Column {
                    when (shown) {
                0 -> {
                    if (legacy) {
                        PopupHeading("旧会话 · 来源未记录")
                        Text(
                            "此对话创建于模型来源隔离之前，不能在这里切换模型。请新建对话，按当前官方登录或服务商来源选择模型。",
                            color = palette.textSecondary,
                            fontSize = DeskType.detail,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                        PopupOption("新建对话", null, false) {
                            expanded = false
                            graph.threads.newThread(thread.backend)
                        }
                    } else {
                        if (!providerMode) com.mio.ui.components.QuotaView(auth[thread.backend.wire], "$currentName $currentRequest")
                        ChoiceRow("模型", currentName.ifBlank { "—" }) { page = 1 }
                        if (!caps?.efforts.isNullOrEmpty()) ChoiceRow("推理等级", effort ?: caps.effort.orEmpty()) { page = 2 }
                        // 最近一次已完成回复的用量只读展示：只出现在根页且非旧会话，用分隔线与下一轮可选设置区分；
                        // 不用带“›”的 ChoiceRow 或可点 PopupOption，避免被当成可切换的模型/推理选项。长模型名允许换行。
                        replyUsage?.let { usage ->
                            PopupDivider()
                            PopupHeading("最近回复")
                            Text(
                                text = usage.copy(model = when (usage.model) {
                                    displayModel, currentRequest -> currentName
                                    else -> providerChoices.find { it.id == currentProviderId }?.models
                                        ?.find { it.modelId == usage.model }?.displayName ?: usage.model
                                }).text,
                                color = palette.textMuted,
                                fontSize = DeskType.caption,
                                lineHeight = 18.sp,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                    }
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
                        textStyle = TextStyle(fontFamily = com.mio.theme.SarasaUi, color = palette.textSecondary, fontSize = DeskType.detail),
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
                        if (caps == null) {
                            if (busy) {
                                PopupOption("正在读取当前来源的模型…", null, false, enabled = false) {}
                            } else {
                                PopupHeading("尚未读取到模型列表")
                                PopupOption("重新读取模型列表", null, false) {
                                    graph.agent.loadModels(thread.id, graph.shell::showToast)
                                }
                            }
                        } else {
                            providerChoices.forEach { provider ->
                                val items = provider.models.filter { model ->
                                    query.isEmpty() || listOf(provider.name, model.modelId, model.displayName).any { it.contains(query, ignoreCase = true) }
                                }
                                if (items.isNotEmpty()) PopupHeading(if (provider.id == currentProviderId) "${provider.name} · 当前" else provider.name)
                                items.forEach { model ->
                                    count++
                                    val selected = provider.id == currentProviderId && (model.requestModelId == currentRequest || model.modelId == displayModel)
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
                                PopupHeading(if (providerChoices.isEmpty()) "当前没有兼容且可用的服务商" else "没有匹配的模型")
                                if (providerChoices.isEmpty() && !busy) {
                                    PopupOption("打开服务商设置", null, false) {
                                        expanded = false
                                        graph.shell.openProviders()
                                    }
                                }
                                if (!busy) PopupOption("重新读取模型列表", null, false) {
                                    graph.agent.loadModels(thread.id, graph.shell::showToast)
                                }
                            }
                        }
                    } else {
                        if (caps == null) {
                            if (busy) {
                                PopupOption("正在读取账号可用模型…", null, false, enabled = false) {}
                            } else {
                                PopupHeading("尚未读取到模型列表")
                                PopupOption("重新读取模型列表", null, false) {
                                    graph.agent.loadModels(thread.id, graph.shell::showToast)
                                }
                            }
                        } else {
                            val options = caps.models.distinctBy { it.id }.filter { option ->
                                query.isEmpty() || ModelLabels.extractModelId(option.id).contains(query, ignoreCase = true) ||
                                    option.label.contains(query, ignoreCase = true) || officialOptionDisplay(option).contains(query, ignoreCase = true)
                            }
                            if (options.isNotEmpty()) PopupHeading(if (source == ModelSource.OFFICIAL_LOGIN) "${thread.backend.label} · 官方登录" else thread.backend.label)
                            options.forEach { option ->
                                count++
                                val shown = officialOptionDisplay(option)
                                val selected = option.id == currentRequest || option.id == caps.model
                                PopupOption(shown, null, selected) {
                                    expanded = false
                                    graph.agent.setModel(thread.id, option.id, graph.shell::showToast)
                                }
                            }
                            if (count == 0) {
                                PopupHeading(if (source == ModelSource.OFFICIAL_LOGIN) "当前账号没有报告可用模型" else "没有匹配的模型")
                                if (!busy) PopupOption("重新读取模型列表", null, false) {
                                    graph.agent.loadModels(thread.id, graph.shell::showToast)
                                }
                            }
                        }
                    }
                }
                    }
                }
            }
        }
    }
    confirm?.let { (provider, model) ->
        com.mio.ui.components.GlassPrompt(
            onDismissRequest = { confirm = null },
            title = { Text("切换到 ${provider.name}？") },
            text = { Text("将把 ${thread.backend.label} 的模型来源切换为该服务商，并使用 ${model.displayName}。已有消息的对话会保留原来源和记录，并新建一个预备对话继续输入。") },
            confirmButton = { close ->
                TextButton(onClick = {
                    close()
                    val draft = ChatDraftMemory.get(thread.id)
                    graph.agent.switchProvider(thread, provider.id, model.requestModelId, { ChatDraftMemory.put(it, draft) }, graph.shell::showToast)
                }) { Text("切换") }
            },
            dismissButton = { close -> TextButton(onClick = close) { Text("取消") } },
        )
    }
}

private fun officialOptionDisplay(option: AgentOption): String =
    option.label.takeIf { it.isNotBlank() && it != option.id && !it.startsWith("[") } ?: ModelLabels.display(option.id)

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
