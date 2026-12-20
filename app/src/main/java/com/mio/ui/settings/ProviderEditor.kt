package com.mio.ui.settings

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mio.AppGraph
import com.mio.state.ModelConfig
import com.mio.state.ProviderCatalog
import com.mio.state.ProviderDraft
import com.mio.state.ProviderProtocol
import com.mio.state.ProviderValidator
import com.mio.theme.LocalDeskPalette
import com.mio.theme.MonoFamily

/**
 * 服务商编辑页（内嵌在“模型服务”分类里的二级页）。
 * 字段顺序：名称 → 绑定到哪些 Agent → 协议 → Base URL → API 密钥 → 模型 → 测试连接 → 保存/取消。
 * 模型发现结果在本页内嵌展开选择，不再叠加弹窗。
 */
@Composable
internal fun ProviderEditor(
    graph: AppGraph,
    initial: ProviderDraft,
    scrollState: ScrollState,
    onBack: () -> Unit,
) {
    val palette = LocalDeskPalette.current
    val allProviders by graph.providers.providers.collectAsState()
    val original = allProviders.firstOrNull { it.id == initial.id || (initial.replaceId != null && it.id == initial.replaceId) }
    val hadStoredKey = original?.hasKey == true
    val remembered = remember(initial.id, initial.replaceId) { ProviderEditorMemory.get(initial) }
    var name by remember(initial.id) { mutableStateOf(remembered?.draft?.name ?: initial.name) }
    var protocol by remember(initial.id) { mutableStateOf(remembered?.draft?.protocol ?: initial.protocol) }
    var baseUrl by remember(initial.id) { mutableStateOf(remembered?.draft?.baseUrl ?: initial.baseUrl) }
    var models by remember(initial.id) { mutableStateOf(remembered?.draft?.models ?: initial.models) }
    var expanded by remember(initial.id) { mutableStateOf(remembered?.expandedModel) }
    var discovered by remember(initial.id) { mutableStateOf<List<String>?>(null) }
    var bindings by remember(initial.id) { mutableStateOf(remembered?.draft?.bindings ?: initial.bindings) }
    var keyInput by remember(initial.id) { mutableStateOf(remembered?.draft?.newKey.orEmpty()) }
    var keyTouched by remember(initial.id) { mutableStateOf(remembered?.draft?.keyTouched ?: false) }
    var keyRemoved by remember(initial.id) { mutableStateOf(remembered?.draft?.keyRemoved ?: false) }
    var keyEditing by remember(initial.id) { mutableStateOf(remembered != null || !hadStoredKey) }
    var formError by remember(initial.id) { mutableStateOf<String?>(null) }
    var discoveryStatus by remember(initial.id) { mutableStateOf<String?>(null) }
    var discovering by remember(initial.id) { mutableStateOf(false) }
    var testing by remember(initial.id) { mutableStateOf(false) }
    var testResult by remember(initial.id) { mutableStateOf<String?>(null) }
    var testOk by remember(initial.id) { mutableStateOf<Boolean?>(null) }

    fun currentDraft() = ProviderDraft(
        id = initial.id, name = name, protocol = protocol, baseUrl = baseUrl,
        newKey = keyInput, keyTouched = keyTouched, keyRemoved = keyRemoved,
        models = models, bindings = bindings, replaceId = initial.replaceId,
    )

    LaunchedEffect(name, protocol, baseUrl, models, bindings, keyInput, keyTouched, keyRemoved, expanded) {
        ProviderEditorMemory.put(initial, currentDraft(), expanded)
    }
    DisposableEffect(initial.id, initial.replaceId) {
        onDispose { ProviderEditorMemory.clear(initial) }
    }

    fun updateModel(index: Int, transform: (ModelConfig) -> ModelConfig) {
        models = models.toMutableList().also { it[index] = transform(it[index]) }
        formError = null
    }

    Column(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(scrollState)
                .padding(start = 24.dp, end = 24.dp, top = 4.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SettingsDescription(
                text = "填写接入信息，并绑定要使用它的 Agent。密钥只加密保存，编辑页不回填明文。",
                modifier = Modifier.searchTarget("provider-add"),
            )

            SettingsField("名称", name, { name = it; formError = null }, Modifier.fillMaxWidth())

            // 名称与绑定紧扣在最上面：先确定身份与使用方，再填接入参数。
            SettingsGroupTitle("绑定到哪些 Agent")
            Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                ProviderCatalog.bindableTargets.forEach { (wire, label) ->
                    SettingsChoice(if (wire in bindings) "✓ $label" else label, wire in bindings, {
                        bindings = if (wire in bindings) bindings - wire else bindings + wire
                    }, Modifier.fillMaxWidth())
                }
            }
            Text(
                text = if (bindings.isEmpty()) "尚未绑定，请选择要使用这些模型的 Agent。"
                else "保存后对新会话生效，已有会话可能仍使用原服务商。",
                color = palette.textSecondary,
                fontSize = SettingsType.secondary,
                lineHeight = SettingsType.secondaryLine,
            )

            SettingsGroupTitle("协议与地址")
            Text("协议", color = palette.textSecondary, fontSize = SettingsType.secondary, modifier = Modifier.padding(start = 4.dp))
            ProviderProtocol.entries.chunked(2).forEach { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    pair.forEach { option ->
                        SettingsChoice(option.label, protocol == option, { protocol = option; formError = null }, Modifier.weight(1f))
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
            SettingsField(
                label = "Base URL",
                value = baseUrl,
                onValueChange = { baseUrl = it; formError = null; discoveryStatus = null; testResult = null },
                modifier = Modifier.fillMaxWidth(),
                mono = true,
                placeholder = "https://…",
            )

            SettingsGroupTitle("API 密钥")
            if (hadStoredKey && !keyEditing && !keyRemoved) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "••••••••${original.keyTail.orEmpty()}",
                        color = palette.textPrimary,
                        fontSize = SettingsType.body,
                        fontFamily = MonoFamily,
                        modifier = Modifier.weight(1f),
                    )
                    SettingsChoice("修改", false, { keyEditing = true; keyTouched = true; formError = null })
                    Spacer(Modifier.width(8.dp))
                    SettingsChoice("删除", false, { keyRemoved = true; keyEditing = false; keyInput = ""; keyTouched = false; formError = null }, destructive = true)
                }
            } else {
                if (keyRemoved) {
                    Text(
                        text = "保存后将删除原密钥。也可以直接输入新密钥替换。",
                        color = palette.approval,
                        fontSize = SettingsType.secondary,
                        lineHeight = SettingsType.secondaryLine,
                    )
                }
                SettingsField(
                    label = if (hadStoredKey) "新 API 密钥" else "API 密钥",
                    value = keyInput,
                    onValueChange = { keyInput = it; keyTouched = true; keyRemoved = false; formError = null },
                    modifier = Modifier.fillMaxWidth(),
                    password = true,
                    mono = true,
                    placeholder = if (hadStoredKey) "留空则保留原密钥" else "sk-…",
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (hadStoredKey && keyEditing && !keyRemoved) {
                        SettingsChoice("保留原密钥", false, { keyEditing = false; keyTouched = false; keyInput = ""; formError = null })
                    }
                    if (keyRemoved && hadStoredKey) {
                        SettingsChoice("撤销删除", false, { keyRemoved = false; keyEditing = false; keyTouched = false; formError = null })
                    }
                }
            }
            Text(
                text = "密钥只加密保存；编辑页不显示、不回填明文，也不会写进日志。",
                color = palette.textSecondary,
                fontSize = SettingsType.secondary,
                lineHeight = SettingsType.secondaryLine,
            )

            SettingsGroupTitle("模型 · ${models.size}")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                SettingsChoice(if (discovering) "正在获取…" else "获取可用模型", false, {
                    discovering = true; discoveryStatus = null; formError = null
                    val request = currentDraft()
                    graph.providers.discoverModels(request) { result ->
                        discovering = false
                        if (request != currentDraft()) {
                            discoveryStatus = "配置已变更，请重新获取模型"
                            return@discoverModels
                        }
                        result.onSuccess { ids ->
                            val choices = ids.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
                            if (choices.isEmpty()) discoveryStatus = "服务商没有返回模型"
                            else discovered = choices
                        }.onFailure { discoveryStatus = when {
                            it.message?.contains("HTTP 404") == true || it.message?.contains("HTTP 405") == true ->
                                "未找到模型列表接口，可手动添加模型 ID"
                            it.message?.contains("HTTP 401") == true -> "鉴权失败，请检查 API 密钥和服务地址"
                            it.message?.contains("HTTP 403") == true -> "没有读取模型列表的权限"
                            it.message?.contains("HTTP 429") == true -> "请求受限，请稍后重试或检查额度"
                            else -> "获取失败，请检查网络和服务地址"
                        } }
                    }
                }, Modifier.weight(1f), enabled = !discovering)
                SettingsChoice("+ 添加模型", false, {
                    expanded = models.size; models = models + ModelConfig(); formError = null
                }, Modifier.weight(1f))
            }
            discoveryStatus?.let { text ->
                Text(text, color = palette.textSecondary, fontSize = SettingsType.secondary, lineHeight = SettingsType.secondaryLine)
            }
            if (models.isEmpty()) {
                Text(
                    text = "还没有模型，点“+ 添加模型”或“获取可用模型”。",
                    color = palette.textSecondary,
                    fontSize = SettingsType.secondary,
                )
            }

            val discoveredIds = discovered
            var lastDiscoveredIds by remember { mutableStateOf<List<String>?>(null) }
            LaunchedEffect(discoveredIds) { if (discoveredIds != null) lastDiscoveredIds = discoveredIds }
            val shownDiscovery = discoveredIds ?: lastDiscoveredIds
            SettingsReveal(visible = discoveredIds != null, durationMillis = 230) {
                if (shownDiscovery != null) {
                    ModelSelectionPanel(
                        ids = shownDiscovery,
                        current = models,
                        onDismiss = { discovered = null },
                        onConfirm = { selected ->
                            models = ProviderValidator.selectedModels(models, selected)
                            expanded = null
                            discovered = null
                            formError = null
                        },
                    )
                }
            }
            models.forEachIndexed { index, model ->
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(palette.low).padding(14.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().clickable { expanded = if (expanded == index) null else index },
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = model.displayName.ifBlank { model.id.ifBlank { "新模型" } },
                                color = palette.textPrimary,
                                fontSize = SettingsType.body,
                                lineHeight = SettingsType.bodyLine,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = listOfNotNull(
                                    if (index == 0) "默认" else null,
                                    model.id.takeIf { it != model.displayName && it.isNotBlank() },
                                    "${model.contextWindow} / ${model.maxOutput}",
                                ).joinToString(" · "),
                                color = palette.textSecondary,
                                fontSize = SettingsType.secondary,
                                lineHeight = SettingsType.secondaryLine,
                            )
                        }
                        Text(if (expanded == index) "收起" else "编辑", color = palette.accent, fontSize = SettingsType.body)
                    }
                    SettingsReveal(visible = expanded == index, durationMillis = 220) {
                        Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            ProviderModelFields(model) { change -> updateModel(index, change) }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                            ) {
                                if (index > 0) {
                                    SettingsChoice("设为默认", false, {
                                        models = listOf(model) + models.filterIndexed { i, _ -> i != index }
                                        expanded = null
                                    })
                                }
                                SettingsChoice("删除模型", false, {
                                    val currentExpanded = expanded
                                    models = models.filterIndexed { i, _ -> i != index }
                                    expanded = when {
                                        currentExpanded == null -> null
                                        currentExpanded == index -> null
                                        currentExpanded > index -> currentExpanded - 1
                                        else -> currentExpanded
                                    }
                                    formError = null
                                }, destructive = true)
                            }
                        }
                    }
                }
            }

            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                SettingsChoice(if (testing) "正在测试…" else "测试连接", false, {
                    testing = true; testResult = null; testOk = null
                    graph.providers.testConnection(currentDraft()) { result ->
                        testing = false
                        result.onSuccess { outcome ->
                            testOk = outcome.ok
                            testResult = if (outcome.ok) {
                                "连接成功" + (outcome.status?.let { " · HTTP $it" } ?: "") + (outcome.latencyMs?.let { " · ${it}ms" } ?: "") + (outcome.modelCount?.let { " · $it 个模型" } ?: "")
                            } else "连接失败：${outcome.error ?: outcome.hint ?: "接口未返回原因"}（接口原文）"
                        }.onFailure { testOk = false; testResult = "测试失败：${it.message ?: it.javaClass.simpleName}" }
                    }
                }, enabled = !testing)
            }
            testResult?.let { text ->
                Text(
                    text = text,
                    color = if (testOk == true) palette.cdp else if (testOk == false) palette.danger else palette.textSecondary,
                    fontSize = SettingsType.secondary,
                    lineHeight = SettingsType.secondaryLine,
                )
            }
        }
        formError?.let { error ->
            Text(
                text = error,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
                color = palette.danger,
                fontSize = SettingsType.secondary,
                lineHeight = SettingsType.secondaryLine,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SettingsChoice("取消", false, onBack, Modifier.widthIn(min = 84.dp))
            SettingsChoice("保存", true, {
                formError = graph.providers.submit(currentDraft())
                if (formError == null) {
                    ProviderEditorMemory.clear(initial)
                    onBack()
                }
            }, Modifier.widthIn(min = 96.dp))
        }
    }
}