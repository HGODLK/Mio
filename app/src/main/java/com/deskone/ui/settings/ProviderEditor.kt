package com.deskone.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deskone.AppGraph
import com.deskone.state.ModelConfig
import com.deskone.state.ProviderCatalog
import com.deskone.state.ProviderDraft
import com.deskone.state.ProviderProtocol
import com.deskone.state.ProviderValidator
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import com.deskone.theme.MonoFamily

/**
 * 服务商编辑页（列表点“编辑/添加”后的二级页）。
 * 字段顺序：名称 → 绑定到哪些 Agent → 协议 → Base URL → API 密钥 → 模型 → 测试连接 → 保存/取消。
 * 已删除“预置模板”；密钥掩码显示，不回填真实值。
 */
@Composable
internal fun ProviderEditor(graph: AppGraph, initial: ProviderDraft, onBack: () -> Unit) {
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

    fun updateModel(index: Int, transform: (ModelConfig) -> ModelConfig) {
        models = models.toMutableList().also { it[index] = transform(it[index]) }
        formError = null
    }

    Column(Modifier.fillMaxSize()) {
        // 二级页内的显式返回固定在上方（不随表单滚动消失）：只退回“全部服务商”列表，不改变设置顶栏返回模型总览的既有行为。
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, top = 4.dp, end = 24.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(onClick = onBack)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("‹ 返回服务商列表", color = palette.accent, fontSize = DeskType.detail, fontWeight = FontWeight.Medium)
            }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(if (initial.id == null) "添加服务商" else "编辑服务商", color = palette.textPrimary, fontSize = DeskType.title, fontWeight = FontWeight.SemiBold)
                Text("填写接入信息，并绑定要使用它的 Agent。", color = palette.textMuted, fontSize = DeskType.caption)
            }

            // 名称与绑定紧扣在最上面：先确定身份与使用方，再填接入参数。
            SettingsField("名称", name, { name = it; formError = null }, Modifier.fillMaxWidth())

            SettingsGroupTitle("绑定到哪些 Agent", Modifier.padding(start = 0.dp, top = 4.dp))
            Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
                ProviderCatalog.bindableTargets.forEach { (wire, label) ->
                    SettingsChoice(if (wire in bindings) "✓ $label" else label, wire in bindings, {
                        bindings = if (wire in bindings) bindings - wire else bindings + wire
                    }, Modifier.fillMaxWidth())
                }
            }
            Text(
                if (bindings.isEmpty()) "尚未绑定，请选择要使用这些模型的 Agent。" else "保存后对新会话生效，已有会话可能仍使用原服务商。",
                color = palette.textMuted, fontSize = DeskType.caption,
            )

            SettingsGroupTitle("协议与地址", Modifier.padding(start = 0.dp, top = 4.dp))
            Text("协议", color = palette.textMuted, fontSize = DeskType.caption, modifier = Modifier.padding(start = 4.dp, top = 2.dp))
            ProviderProtocol.entries.chunked(2).forEach { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    pair.forEach { option ->
                        SettingsChoice(option.label, protocol == option, { protocol = option; formError = null }, Modifier.weight(1f))
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
            SettingsField("Base URL", baseUrl, { baseUrl = it; formError = null; discoveryStatus = null; testResult = null }, Modifier.fillMaxWidth(), mono = true, placeholder = "https://…")

            SettingsGroupTitle("API 密钥", Modifier.padding(start = 0.dp, top = 4.dp))
            if (hadStoredKey && !keyEditing && !keyRemoved) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text("••••••••${original.keyTail.orEmpty()}", color = palette.textPrimary, fontSize = DeskType.body, fontFamily = MonoFamily, modifier = Modifier.weight(1f))
                    SettingsChoice("修改", false, { keyEditing = true; keyTouched = true; formError = null })
                    Spacer(Modifier.width(6.dp))
                    SettingsChoice("删除", false, { keyRemoved = true; keyEditing = false; keyInput = ""; keyTouched = false; formError = null })
                }
            } else {
                if (keyRemoved) Text("保存后将删除原密钥。也可以直接输入新密钥替换。", color = palette.approval, fontSize = DeskType.caption)
                SettingsField(
                    label = if (hadStoredKey) "新 API 密钥" else "API 密钥", value = keyInput,
                    onValueChange = { keyInput = it; keyTouched = true; keyRemoved = false; formError = null },
                    modifier = Modifier.fillMaxWidth(), password = true, mono = true, placeholder = if (hadStoredKey) "留空则保留原密钥" else "sk-…",
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (hadStoredKey && keyEditing && !keyRemoved) SettingsChoice("保留原密钥", false, { keyEditing = false; keyTouched = false; keyInput = ""; formError = null })
                    if (keyRemoved && hadStoredKey) SettingsChoice("撤销删除", false, { keyRemoved = false; keyEditing = false; keyTouched = false; formError = null })
                }
            }
            Text("密钥只加密保存；编辑页不显示、不回填明文，也不会写进日志。", color = palette.textMuted, fontSize = DeskType.caption, lineHeight = 18.sp)

            SettingsGroupTitle("模型 · ${models.size}", Modifier.padding(start = 0.dp, top = 4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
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
                        }.onFailure { discoveryStatus = "获取失败：${it.message ?: it.javaClass.simpleName}" }
                    }
                }, Modifier.weight(1f), enabled = !discovering)
                Spacer(Modifier.width(6.dp))
                SettingsChoice("+ 添加模型", false, {
                    expanded = models.size; models = models + ModelConfig(); formError = null
                }, Modifier.weight(1f))
            }
            discoveryStatus?.let { Text(it, color = palette.textSecondary, fontSize = DeskType.caption, lineHeight = 18.sp) }
            if (models.isEmpty()) Text("还没有模型，点“+ 添加模型”或“获取可用模型”。", color = palette.textMuted, fontSize = DeskType.caption)

            discovered?.let { ids ->
                ModelSelectionDialog(ids, models, { discovered = null }) { selected ->
                    models = ProviderValidator.selectedModels(models, selected)
                    expanded = null
                    discovered = null
                    formError = null
                }
            }
            models.forEachIndexed { index, model ->
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(palette.low).padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable {
                        expanded = if (expanded == index) null else index
                    }) {
                        Column(Modifier.weight(1f)) {
                            Text(model.displayName.ifBlank { model.id.ifBlank { "新模型" } }, color = palette.textPrimary, fontSize = DeskType.body, fontWeight = FontWeight.SemiBold)
                            Text(listOfNotNull(if (index == 0) "默认" else null, model.id.takeIf { it != model.displayName && it.isNotBlank() },
                                "${model.contextWindow} / ${model.maxOutput}").joinToString(" · "), color = palette.textMuted, fontSize = DeskType.caption)
                        }
                        Text(if (expanded == index) "收起" else "编辑", color = palette.accent)
                    }
                    androidx.compose.animation.AnimatedVisibility(visible = expanded == index,
                        enter = androidx.compose.animation.expandVertically(androidx.compose.animation.core.tween(210)),
                        exit = androidx.compose.animation.shrinkVertically(androidx.compose.animation.core.tween(160))) {
                        Column(Modifier.padding(top = 10.dp)) {
                            ProviderModelFields(model) { change -> updateModel(index, change) }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (index > 0) SettingsChoice("设为默认", false, {
                                    models = listOf(model) + models.filterIndexed { i, _ -> i != index }
                                    expanded = null
                                })
                                SettingsChoice("删除模型", false, {
                                    models = models.filterIndexed { i, _ -> i != index }
                                    expanded = null
                                    formError = null
                                })
                            }
                        }
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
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
                }, Modifier.weight(1f), enabled = !testing)
            }
            testResult?.let { Text(it, color = if (testOk == true) palette.cdp else if (testOk == false) palette.danger else palette.textSecondary, fontSize = DeskType.caption, lineHeight = 18.sp) }
        }
        formError?.let { Text(it, modifier = Modifier.padding(horizontal = 20.dp), color = palette.danger, fontSize = DeskType.caption, lineHeight = 18.sp) }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
            SettingsChoice("取消", false, onBack, Modifier.weight(1f))
            SettingsChoice("保存", true, {
                formError = graph.providers.submit(currentDraft())
                if (formError == null) {
                    ProviderEditorMemory.clear(initial)
                    onBack()
                }
            }, Modifier.weight(1f))
        }
    }
}
