package com.deskone.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import com.deskone.core.model.effortTitle
import com.deskone.state.ModelConfig
import com.deskone.state.ModelReasoningTier
import com.deskone.state.ProviderCatalog
import com.deskone.state.ProviderValidator
import com.deskone.theme.LocalDeskPalette

@Composable
internal fun ProviderModelFields(model: ModelConfig, updateModel: ((ModelConfig) -> ModelConfig) -> Unit) {
    val palette = LocalDeskPalette.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SettingsField("模型 ID", model.id, { value ->
            // 显示名未单独填写（或仍等于旧 ID）时跟随模型 ID 更新，避免面板里只剩空名。
            updateModel { current ->
                val followDisplayName = current.displayName.isBlank() || current.displayName == current.id
                current.copy(id = value, displayName = if (followDisplayName) value else current.displayName)
            }
        }, Modifier.fillMaxWidth(), mono = true)
        SettingsField("显示名", model.displayName, { value -> updateModel { it.copy(displayName = value) } }, Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            SettingsField("上下文窗口", model.contextWindow, { value ->
                val digits = value.filter(Char::isDigit)
                updateModel { current ->
                    val next = current.copy(contextWindow = digits)
                    // 上下文调低到小于最大输出时，最大输出同步收拢，避免保存时才报错。
                    val context = digits.toLongOrNull()
                    val output = current.maxOutput.toLongOrNull()
                    if (context != null && output != null && output > context) next.copy(maxOutput = digits) else next
                }
            }, Modifier.weight(1f), mono = true, keyboardType = KeyboardType.Number)
            SettingsField("最大输出", model.maxOutput, { value ->
                val digits = value.filter(Char::isDigit)
                updateModel { current ->
                    val context = current.contextWindow.toLongOrNull()
                    val output = digits.toLongOrNull()
                    val linked = if (context != null && context > 0 && output != null && output > context) context.toString() else digits
                    current.copy(maxOutput = linked)
                }
            }, Modifier.weight(1f), mono = true, keyboardType = KeyboardType.Number)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("输入类型", color = palette.textSecondary, fontSize = SettingsType.secondary)
            // 文本和图片至少保留一项，最后一项不能被取消。
            SettingsChoice(
                label = "文本",
                selected = model.supportsText,
                onClick = { updateModel { current -> current.copy(supportsText = !current.supportsText) } },
                enabled = !(model.supportsText && !model.supportsImage),
            )
            SettingsChoice(
                label = "图片",
                selected = model.supportsImage,
                onClick = { updateModel { current -> current.copy(supportsImage = !current.supportsImage) } },
                enabled = !(model.supportsImage && !model.supportsText),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("推理等级", color = palette.textSecondary, fontSize = SettingsType.secondary, modifier = Modifier.weight(1f))
            SettingsChoice(
                if (model.reasoningEnabled) "已开启" else "关闭",
                model.reasoningEnabled,
                { updateModel { it.copy(reasoningEnabled = !it.reasoningEnabled, tiers = it.tiers.ifEmpty { ProviderCatalog.standardTiers }) } },
            )
        }
        SettingsReveal(visible = model.reasoningEnabled) {
            var advanced by remember { mutableStateOf(false) }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ProviderCatalog.reasoningLevels.chunked(3).forEach { levels ->
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        levels.forEach { level ->
                            val selected = model.tiers.any { it.level == level }
                            SettingsChoice(effortTitle(level), selected, {
                                updateModel { current ->
                                    val tiers = if (selected) current.tiers.filterNot { it.level == level }
                                    else current.tiers + ModelReasoningTier(level, level)
                                    current.copy(tiers = tiers.sortedBy { ProviderCatalog.reasoningLevels.indexOf(it.level) })
                                }
                            }, Modifier.weight(1f))
                        }
                    }
                }
                SettingsChoice("自定义 API 参数", advanced, { advanced = !advanced })
                SettingsReveal(visible = advanced) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        model.tiers.forEach { tier ->
                            SettingsField(tier.level, tier.apiValue, { value ->
                                updateModel { current ->
                                    current.copy(tiers = current.tiers.map {
                                        if (it.level == tier.level) it.copy(apiValue = value) else it
                                    })
                                }
                            }, Modifier.fillMaxWidth(), mono = true)
                        }
                    }
                }
            }
        }
    }
}

/**
 * 内嵌在服务商编辑页里的模型选择面板：不再额外弹 Dialog，避免在设置窗口上再叠一层弹窗。
 * 选择结果保留当前已配置模型的参数，新勾选模型用默认参数补齐。
 */
@Composable
internal fun ModelSelectionPanel(
    ids: List<String>,
    current: List<ModelConfig>,
    onDismiss: () -> Unit,
    onConfirm: (List<String>) -> Unit,
) {
    val palette = LocalDeskPalette.current
    var query by remember(ids) { mutableStateOf("") }
    var selected by remember(ids) { mutableStateOf(ProviderValidator.modelIds(current).toSet()) }
    val choices = remember(ids, current) { (ProviderValidator.modelIds(current) + ids).distinct() }
    val configById = remember(current) { current.associateBy { it.id.trim() } }
    val filtered = remember(choices, query) {
        val needle = query.trim()
        if (needle.isEmpty()) choices else choices.filter { it.contains(needle, ignoreCase = true) }
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(palette.container)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = "选择模型 · 已选 ${selected.size} / ${choices.size}",
            color = palette.textPrimary,
            fontSize = SettingsType.cardTitle,
            lineHeight = SettingsType.cardTitleLine,
            fontWeight = FontWeight.SemiBold,
        )
        SettingsField("搜索模型 ID", query, { query = it }, Modifier.fillMaxWidth())
        if (filtered.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SettingsChoice("全选当前", false, { selected = selected + filtered })
                SettingsChoice("清空", false, { selected = emptySet() }, enabled = selected.isNotEmpty())
            }
        }
        if (filtered.isEmpty()) {
            Text("没有匹配的模型", color = palette.textSecondary, fontSize = SettingsType.secondary)
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 240.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                filtered.forEach { id ->
                    val config = configById[id]
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { selected = if (id in selected) selected - id else selected + id }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = id in selected, onCheckedChange = null)
                        Column(Modifier.weight(1f).padding(start = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = id,
                                color = palette.textPrimary,
                                fontSize = SettingsType.body,
                            )
                            config?.let { model ->
                                val summary = listOfNotNull(
                                    "${model.contextWindow} / ${model.maxOutput}",
                                    if (model.reasoningEnabled) "推理 ${model.tiers.size} 档" else "未开推理",
                                    if (model.supportsImage) "图片" else "文本",
                                ).joinToString(" · ")
                                Text(
                                    text = summary,
                                    color = palette.textSecondary,
                                    fontSize = SettingsType.secondary,
                                )
                            }
                        }
                    }
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SettingsChoice("取消", false, onDismiss)
            SettingsChoice("确认选择", true, { onConfirm(choices.filter { it in selected }) }, enabled = selected.isNotEmpty())
        }
    }
}