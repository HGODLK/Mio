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
        SettingsField("模型 ID", model.id, { value -> updateModel { it.copy(id = value) } }, Modifier.fillMaxWidth(), mono = true)
        SettingsField("显示名", model.displayName, { value -> updateModel { it.copy(displayName = value) } }, Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            SettingsField("上下文窗口", model.contextWindow, { value -> updateModel { it.copy(contextWindow = value.filter(Char::isDigit)) } }, Modifier.weight(1f), mono = true, keyboardType = KeyboardType.Number)
            SettingsField("最大输出", model.maxOutput, { value -> updateModel { it.copy(maxOutput = value.filter(Char::isDigit)) } }, Modifier.weight(1f), mono = true, keyboardType = KeyboardType.Number)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("输入类型", color = palette.textSecondary, fontSize = SettingsType.secondary)
            SettingsChoice("文本", model.supportsText, { updateModel { it.copy(supportsText = !it.supportsText) } })
            SettingsChoice("图片", model.supportsImage, { updateModel { it.copy(supportsImage = !it.supportsImage) } })
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("推理等级", color = palette.textSecondary, fontSize = SettingsType.secondary, modifier = Modifier.weight(1f))
            SettingsChoice(
                if (model.reasoningEnabled) "已开启" else "关闭",
                model.reasoningEnabled,
                { updateModel { it.copy(reasoningEnabled = !it.reasoningEnabled, tiers = it.tiers.ifEmpty { ProviderCatalog.standardTiers }) } },
            )
        }
        if (model.reasoningEnabled) {
            var advanced by remember { mutableStateOf(false) }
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
            if (advanced) {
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

/**
 * 内嵌在服务商编辑页里的模型选择面板：不再额外弹 Dialog，避免在设置窗口上再叠一层弹窗。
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
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(palette.container)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = "选择模型 · 已选 ${selected.size}",
            color = palette.textPrimary,
            fontSize = SettingsType.cardTitle,
            lineHeight = SettingsType.cardTitleLine,
            fontWeight = FontWeight.SemiBold,
        )
        SettingsField("搜索模型 ID", query, { query = it }, Modifier.fillMaxWidth())
        val filtered = choices.filter { it.contains(query.trim(), ignoreCase = true) }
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
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { selected = if (id in selected) selected - id else selected + id }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = id in selected, onCheckedChange = null)
                        Text(
                            text = id,
                            color = palette.textPrimary,
                            fontSize = SettingsType.body,
                            modifier = Modifier.padding(start = 10.dp),
                        )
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