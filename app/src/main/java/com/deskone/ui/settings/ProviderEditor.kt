package com.deskone.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deskone.AppGraph
import com.deskone.state.ModelConfig
import com.deskone.state.ModelReasoningTier
import com.deskone.state.ProviderCatalog
import com.deskone.state.ProviderDraft
import com.deskone.state.ProviderProtocol
import com.deskone.state.ProviderValidator
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import com.deskone.theme.MonoFamily

/** 服务商编辑页：字段齐全，模板可改；密钥掩码显示，不回填真实值。 */
@Composable
internal fun ProviderEditor(graph: AppGraph, initial: ProviderDraft, onBack: () -> Unit) {
    val palette = LocalDeskPalette.current
    val allProviders by graph.providers.providers.collectAsState()
    val original = allProviders.firstOrNull { it.id == initial.id || (initial.replaceId != null && it.id == initial.replaceId) }
    val hadStoredKey = original?.hasKey == true
    var name by remember(initial.id) { mutableStateOf(initial.name) }
    var protocol by remember(initial.id) { mutableStateOf(initial.protocol) }
    var baseUrl by remember(initial.id) { mutableStateOf(initial.baseUrl) }
    var models by remember(initial.id) { mutableStateOf(initial.models) }
    val templateModels = remember(initial.id) {
        ProviderCatalog.template(initial.name.trim())?.models ?: ProviderCatalog.templates.values.firstOrNull { it.protocol == initial.protocol }?.models
    }
    var modelsCustomized by remember(initial.id) { mutableStateOf(initial.models != templateModels) }
    var bindings by remember(initial.id) { mutableStateOf(initial.bindings) }
    var keyInput by remember(initial.id) { mutableStateOf("") }
    var keyTouched by remember(initial.id) { mutableStateOf(false) }
    var keyRemoved by remember(initial.id) { mutableStateOf(false) }
    var keyEditing by remember(initial.id) { mutableStateOf(!hadStoredKey) }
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

    fun updateModel(index: Int, transform: (ModelConfig) -> ModelConfig) {
        models = models.toMutableList().also { it[index] = transform(it[index]) }
        modelsCustomized = true
        formError = null
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (initial.id == null) "添加服务商" else "编辑服务商", color = palette.textPrimary, fontSize = DeskType.title, fontWeight = FontWeight.SemiBold)
                Text("模板只是预填，所有字段都能改。", color = palette.textMuted, fontSize = DeskType.caption)
            }
        }
        SettingsGroupTitle("预置模板", Modifier.padding(start = 0.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            ProviderCatalog.templates.keys.forEach { key ->
                SettingsChoice(key, name.trim() == key, {
                    ProviderCatalog.template(key)?.let { template ->
                        name = template.name; protocol = template.protocol; baseUrl = template.baseUrl
                        models = template.models; modelsCustomized = false; formError = null; discoveryStatus = null
                    }
                }, Modifier.weight(1f))
            }
        }

        SettingsGroupTitle("基础信息", Modifier.padding(start = 0.dp, top = 4.dp))
        SettingsField("名称", name, { name = it; formError = null }, Modifier.fillMaxWidth())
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
                Text("••••••••${original?.keyTail.orEmpty()}", color = palette.textPrimary, fontSize = DeskType.body, fontFamily = MonoFamily, modifier = Modifier.weight(1f))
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

        SettingsGroupTitle("模型", Modifier.padding(start = 0.dp, top = 4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            SettingsChoice(if (discovering) "正在获取…" else "获取可用模型", false, {
                discovering = true; discoveryStatus = null; formError = null
                graph.providers.discoverModels(currentDraft()) { result ->
                    discovering = false
                    result.onSuccess { ids ->
                        models = ProviderValidator.mergeDiscoveredModels(models, ids, protocol)
                        modelsCustomized = true
                        discoveryStatus = "已合并 ${ids.size} 个模型；已有模型的自定义设置保留"
                    }.onFailure { discoveryStatus = "获取失败：${it.message ?: it.javaClass.simpleName}" }
                }
            }, Modifier.weight(1f), enabled = !discovering)
            Spacer(Modifier.width(6.dp))
            SettingsChoice(if (modelsCustomized) "已自定义 · 恢复默认" else "来自模板 · 恢复默认", false, {
                val template = ProviderCatalog.template(name.trim())?.models ?: ProviderCatalog.templates.values.firstOrNull { it.protocol == protocol }?.models
                if (template != null) { models = template; modelsCustomized = false; formError = null }
            }, Modifier.weight(1.4f))
        }
        discoveryStatus?.let { Text(it, color = palette.textSecondary, fontSize = DeskType.caption, lineHeight = 18.sp) }
        if (models.isEmpty()) Text("还没有模型，点“+ 添加模型”或“获取可用模型”。", color = palette.textMuted, fontSize = DeskType.caption)

        models.forEachIndexed { index, model ->
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(palette.low).padding(12.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("模型 ${index + 1}", color = palette.textPrimary, fontSize = DeskType.body, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    SettingsChoice("删除模型", false, { models = models.filterIndexed { i, _ -> i != index }; modelsCustomized = true; formError = null }, enabled = models.size > 1)
                }
                SettingsField("模型 ID", model.id, { value -> updateModel(index) { it.copy(id = value) } }, Modifier.fillMaxWidth(), mono = true)
                SettingsField("显示名", model.displayName, { value -> updateModel(index) { it.copy(displayName = value) } }, Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    SettingsField("上下文窗口（token）", model.contextWindow, { value -> updateModel(index) { it.copy(contextWindow = value.filter(Char::isDigit)) } }, Modifier.weight(1f), mono = true, keyboardType = KeyboardType.Number)
                    SettingsField("最大输出 token", model.maxOutput, { value -> updateModel(index) { it.copy(maxOutput = value.filter(Char::isDigit)) } }, Modifier.weight(1f), mono = true, keyboardType = KeyboardType.Number)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("输入类型", color = palette.textMuted, fontSize = DeskType.caption)
                    SettingsChoice("文本", model.supportsText, { updateModel(index) { it.copy(supportsText = !it.supportsText) } })
                    SettingsChoice("图片", model.supportsImage, { updateModel(index) { it.copy(supportsImage = !it.supportsImage) } })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("推理等级", color = palette.textMuted, fontSize = DeskType.caption, modifier = Modifier.weight(1f))
                    SettingsChoice(if (model.reasoningEnabled) "已开启" else "关闭", model.reasoningEnabled, { updateModel(index) { it.copy(reasoningEnabled = !it.reasoningEnabled) } })
                }
                if (model.reasoningEnabled) {
                    model.tiers.forEachIndexed { tierIndex, tier ->
                        var levelMenu by remember(index, tierIndex, model.tiers.size) { mutableStateOf(false) }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                            Box(Modifier.width(104.dp)) {
                                SettingsChoice(tier.level.ifBlank { "档位" }, true, { levelMenu = true }, Modifier.fillMaxWidth())
                                DropdownMenu(expanded = levelMenu, onDismissRequest = { levelMenu = false }) {
                                    ProviderCatalog.reasoningLevels.forEach { level ->
                                        DropdownMenuItem(text = { Text(level, color = palette.textPrimary) }, onClick = {
                                            levelMenu = false
                                            updateModel(index) { current -> current.copy(tiers = current.tiers.toMutableList().also { it[tierIndex] = tier.copy(level = level) }) }
                                        })
                                    }
                                }
                            }
                            SettingsField("API 参数值", tier.apiValue, { value ->
                                updateModel(index) { current -> current.copy(tiers = current.tiers.toMutableList().also { it[tierIndex] = tier.copy(apiValue = value) }) }
                            }, Modifier.weight(1f), mono = true, placeholder = "传给接口的值")
                            SettingsChoice("删", false, {
                                updateModel(index) { current -> current.copy(tiers = current.tiers.filterIndexed { i, _ -> i != tierIndex }) }
                            })
                        }
                    }
                    SettingsChoice("+ 添加档位", false, {
                        val used = model.tiers.map { it.level }.toSet()
                        val next = ProviderCatalog.reasoningLevels.firstOrNull { it !in used } ?: ProviderCatalog.reasoningLevels.last()
                        updateModel(index) { it.copy(tiers = it.tiers + ModelReasoningTier(next, "")) }
                    }, enabled = model.tiers.size < ProviderCatalog.reasoningLevels.size)
                }
            }
        }
        SettingsChoice("+ 添加模型", false, {
            models = models + ModelConfig(); modelsCustomized = true; formError = null
        }, Modifier.fillMaxWidth())

        SettingsGroupTitle("绑定到哪些 Agent", Modifier.padding(start = 0.dp, top = 4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            ProviderCatalog.bindableTargets.forEach { (wire, label) ->
                SettingsChoice(label, wire in bindings, {
                    bindings = if (wire in bindings) bindings - wire else bindings + wire
                }, Modifier.weight(1f))
            }
        }
        Text("Antigravity（agy）只支持登录，不提供外接服务商。", color = palette.textMuted, fontSize = DeskType.caption)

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
        formError?.let { Text(it, color = palette.danger, fontSize = DeskType.caption, lineHeight = 18.sp) }

        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            SettingsChoice("取消", false, onBack, Modifier.weight(1f))
            SettingsChoice("保存", true, {
                formError = graph.providers.submit(currentDraft())
                if (formError == null) onBack()
            }, Modifier.weight(1f))
        }
        Spacer(Modifier.height(20.dp))
    }
}