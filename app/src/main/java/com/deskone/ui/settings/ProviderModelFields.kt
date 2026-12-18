package com.deskone.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.deskone.core.model.effortTitle
import com.deskone.state.ModelConfig
import com.deskone.state.ModelReasoningTier
import com.deskone.state.ProviderCatalog
import com.deskone.state.ProviderValidator
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette

@Composable
internal fun ProviderModelFields(model: ModelConfig, updateModel: ((ModelConfig) -> ModelConfig) -> Unit) {
    val palette = LocalDeskPalette.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SettingsField("模型 ID", model.id, { value -> updateModel { it.copy(id = value) } }, Modifier.fillMaxWidth(), mono = true)
        SettingsField("显示名", model.displayName, { value -> updateModel { it.copy(displayName = value) } }, Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            SettingsField("上下文窗口", model.contextWindow, { value -> updateModel { it.copy(contextWindow = value.filter(Char::isDigit)) } }, Modifier.weight(1f), mono = true, keyboardType = KeyboardType.Number)
            SettingsField("最大输出", model.maxOutput, { value -> updateModel { it.copy(maxOutput = value.filter(Char::isDigit)) } }, Modifier.weight(1f), mono = true, keyboardType = KeyboardType.Number)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("输入类型", color = palette.textMuted, fontSize = DeskType.caption)
            SettingsChoice("文本", model.supportsText, { updateModel { it.copy(supportsText = !it.supportsText) } })
            SettingsChoice("图片", model.supportsImage, { updateModel { it.copy(supportsImage = !it.supportsImage) } })
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("推理等级", color = palette.textMuted, fontSize = DeskType.caption, modifier = Modifier.weight(1f))
            SettingsChoice(if (model.reasoningEnabled) "已开启" else "关闭", model.reasoningEnabled, { updateModel { it.copy(reasoningEnabled = !it.reasoningEnabled, tiers = it.tiers.ifEmpty { ProviderCatalog.standardTiers }) } })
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
            if (advanced) model.tiers.forEach { tier ->
                SettingsField(tier.level, tier.apiValue, { value ->
                    updateModel { current -> current.copy(tiers = current.tiers.map {
                        if (it.level == tier.level) it.copy(apiValue = value) else it
                    }) }
                }, Modifier.fillMaxWidth(), mono = true)
            }
        }
    }
}

@Composable
internal fun ModelSelectionDialog(ids: List<String>, current: List<ModelConfig>, dismiss: () -> Unit, confirm: (List<String>) -> Unit) {
    val palette = LocalDeskPalette.current
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf(ProviderValidator.modelIds(current).toSet()) }
    val choices = remember { (ProviderValidator.modelIds(current) + ids).distinct() }
    AlertDialog(
        onDismissRequest = dismiss, containerColor = palette.low,
        title = { Text("选择模型 · 已选 ${selected.size}", color = palette.textPrimary) },
        text = {
            Column {
                SettingsField("搜索模型 ID", query, { query = it }, Modifier.fillMaxWidth())
                val filtered = choices.filter { it.contains(query.trim(), ignoreCase = true) }
                if (filtered.isEmpty()) Text("没有匹配的模型", color = palette.textMuted)
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(filtered, key = { it }) { id ->
                        Row(Modifier.fillMaxWidth().clickable {
                            selected = if (id in selected) selected - id else selected + id
                        }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(id in selected, onCheckedChange = null)
                            Text(id, color = palette.textPrimary, modifier = Modifier.padding(start = 12.dp))
                        }
                    }
                }
            }
        },
        confirmButton = { SettingsChoice("确认选择", true, { confirm(choices.filter { it in selected }) }, enabled = selected.isNotEmpty()) },
        dismissButton = { SettingsChoice("取消", false, dismiss) },
    )
}
