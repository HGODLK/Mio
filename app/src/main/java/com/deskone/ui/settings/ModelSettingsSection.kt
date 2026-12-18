package com.deskone.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deskone.AppGraph
import com.deskone.core.model.effortTitle
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import com.deskone.theme.MonoFamily

@Composable
fun ModelSettingsSection(graph: AppGraph) {
    val palette = LocalDeskPalette.current
    val models by graph.settings.models.collectAsState()
    val selectedKey by graph.settings.selectedModelKey.collectAsState()
    val effort by graph.settings.selectedEffort.collectAsState()
    val status by graph.settings.statusMessage.collectAsState()
    val connectionStatus by graph.settings.connectionStatus.collectAsState()
    var apiKey by remember { mutableStateOf("") }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp),
    ) {
        SettingsGroupTitle("DSH 凭据")
        SettingsCard {
            SettingsCardBody {
                Text(
                    "模型密钥只写入 DSH 凭据库；旧版 DeskOne 保存的模型 Key 不再使用，请在这里重新填写。",
                    color = palette.textSecondary,
                    fontSize = DeskType.detail,
                    lineHeight = 20.sp,
                )
                Spacer(Modifier.height(10.dp))
                SettingsField(
                    label = "DeepSeek API Key",
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    placeholder = "sk-…",
                    password = true,
                    mono = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    SettingsChoice("保存到 DSH", false, {
                        graph.settings.saveProviderKey("DEEPSEEK_API_KEY", apiKey)
                        apiKey = ""
                    }, Modifier.weight(1f))
                    SettingsChoice("移除", false, {
                        graph.settings.clearProviderKey("DEEPSEEK_API_KEY")
                    }, Modifier.weight(1f))
                }
            }
        }

        SettingsGroupTitle("模型", Modifier.padding(top = 12.dp))
        SettingsCard {
            if (models.isEmpty()) {
                SettingsRow(
                    title = "暂无可用模型",
                    subtitle = connectionStatus ?: "填写 DeepSeek API Key 后刷新模型目录",
                )
            } else {
                models.forEachIndexed { index, model ->
                    if (index > 0) SettingsCardDivider()
                    val active = model.key == selectedKey
                    val subtitle = buildString {
                        append(model.providerName).append(" · ").append(model.modelId)
                        if (model.reasoningLevels.isNotEmpty()) {
                            append(" · 思考 ").append(effortTitle(effort))
                        }
                    }
                    SettingsRow(
                        title = model.displayName,
                        subtitle = subtitle,
                        onClick = { graph.settings.selectModel(model.key) },
                        trailing = {
                            SettingsChoice(
                                label = if (active) "当前" else "选择",
                                selected = active,
                                onClick = { graph.settings.selectModel(model.key) },
                            )
                        },
                    )
                }
            }
        }
        status?.let {
            Text(it, color = palette.textMuted, fontSize = DeskType.caption, modifier = Modifier.padding(start = 16.dp, top = 8.dp))
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
internal fun SettingsField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    mono: Boolean = false,
    password: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
    trailing: (@Composable () -> Unit)? = null,
) {
    val palette = LocalDeskPalette.current
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        singleLine = true,
        label = { Text(label, fontSize = DeskType.caption) },
        placeholder = if (placeholder.isNotBlank()) ({ Text(placeholder, fontSize = DeskType.caption, maxLines = 1, overflow = TextOverflow.Ellipsis) }) else null,
        textStyle = TextStyle(color = palette.textPrimary, fontSize = DeskType.detail, fontFamily = if (mono) MonoFamily else androidx.compose.ui.text.font.FontFamily.Default),
        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        trailingIcon = trailing,
        shape = RoundedCornerShape(12.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = palette.textPrimary,
            unfocusedTextColor = palette.textPrimary,
            focusedContainerColor = palette.low,
            unfocusedContainerColor = palette.low,
            focusedBorderColor = palette.accent,
            unfocusedBorderColor = palette.strong,
            cursorColor = palette.accent,
            focusedLabelColor = palette.accent,
            unfocusedLabelColor = palette.textMuted,
            focusedPlaceholderColor = palette.textMuted,
            unfocusedPlaceholderColor = palette.textMuted,
        ),
    )
}

@Composable
internal fun SettingsChoice(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalDeskPalette.current
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) palette.accentSoft else palette.high)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (selected) palette.accent else palette.textSecondary,
            fontSize = DeskType.body,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
