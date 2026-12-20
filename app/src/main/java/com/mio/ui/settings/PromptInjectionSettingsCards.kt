package com.mio.ui.settings

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mio.AppGraph
import com.mio.core.model.PromptInjectionSettings
import com.mio.theme.LocalDeskPalette

/**
 * “个性化”分类页：逐轮前置注入（所有后端通用）与原生指令与全局规则。
 * 每次开关或文字变化都直接写入控制器，没有额外的保存按钮；原生系统提示词的防抖重启由控制器负责。
 */
@Composable
internal fun PersonalizationSettingsSection(graph: AppGraph, scrollState: ScrollState, open: (String) -> Unit) {
    val stored by graph.features.promptInjection.collectAsState()
    // 本地编辑态让逐字输入立即回显、光标不跟着异步收集跳动；控制器同步写入 StateFlow，外部变化时再回填。
    var draft by remember { mutableStateOf(stored) }
    LaunchedEffect(stored) {
        if (draft != stored) draft = stored
    }
    fun update(next: PromptInjectionSettings) {
        graph.features.setPromptInjection(next)
        // 以控制器同步写入后的值为准：超过 20000 字会被截断，本地编辑态跟着回到实际保存的内容。
        draft = graph.features.promptInjection.value
    }
    SettingsPage(scrollState) {
        SettingsGroupTitle("资料库")
        SettingsCard {
            DetailRow("library", open)
            SettingsCardDivider()
            DetailRow("memory", open)
        }
        SettingsGroupTitle("提示词注入", Modifier.searchTarget("prompt-injection"))
        SettingsDescription("提示词只影响发给模型的内容，聊天气泡、复制与本地历史仍只显示你的原话。")
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            PromptInjectionCard(
                title = "逐轮前置注入",
                description = "每轮发送前附在用户消息前交给模型，所有后端通用；只发给模型，聊天气泡/复制/历史仍只显示你的原话；修改后下一轮立即生效，内容为空时不注入。",
                enabled = draft.perTurnEnabled,
                text = draft.perTurnText,
                placeholder = "例如：请始终用简体中文回答，先给结论再给理由。",
                onEnabledChange = { enabled -> update(draft.copy(perTurnEnabled = enabled)) },
                onTextChange = { value -> update(draft.copy(perTurnText = value)) },
            )
            PromptInjectionCard(
                title = "原生系统提示词",
                description = "Claude Code 和 Codex 使用原生指令，Antigravity 使用全局规则。主机空闲时自动重启，新会话生效。",
                enabled = draft.nativeEnabled,
                text = draft.nativeText,
                placeholder = "例如：你是 Mio 的编程助手，修改代码前先了解现有实现。",
                onEnabledChange = { enabled -> update(draft.copy(nativeEnabled = enabled)) },
                onTextChange = { value -> update(draft.copy(nativeText = value)) },
                footer = { RuntimeRestartNotice(graph, Modifier.padding(top = 10.dp)) },
            )
        }
    }
}

/** 单条提示词注入卡片：标题行右侧是真实的状态开关按钮，下面依次是说明与多行文本框。 */
@Composable
private fun PromptInjectionCard(
    title: String,
    description: String,
    enabled: Boolean,
    text: String,
    placeholder: String,
    onEnabledChange: (Boolean) -> Unit,
    onTextChange: (String) -> Unit,
    footer: (@Composable () -> Unit)? = null,
) {
    val palette = LocalDeskPalette.current
    SettingsCard {
        SettingsCardBody {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = title,
                    color = palette.textPrimary,
                    fontSize = SettingsType.cardTitle,
                    lineHeight = SettingsType.cardTitleLine,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(12.dp))
                // 开关就是按钮本身：显示“已开启/已关闭”并切换状态，不用带箭头的可点行伪装。
                SettingsChoice(
                    label = if (enabled) "已开启" else "已关闭",
                    selected = enabled,
                    onClick = { onEnabledChange(!enabled) },
                )
            }
            Text(
                text = description,
                color = palette.textSecondary,
                fontSize = SettingsType.secondary,
                lineHeight = SettingsType.secondaryLine,
            )
            PromptTextArea(
                value = text,
                onValueChange = onTextChange,
                placeholder = placeholder,
                modifier = Modifier.fillMaxWidth(),
            )
            footer?.invoke()
        }
    }
}

/** 多行提示词输入框：至少 4 行、最多 8 行，内容更长时在框内滚动，不会截断已输入的多行文本。 */
@Composable
private fun PromptTextArea(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
) {
    val palette = LocalDeskPalette.current
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        label = { Text("提示词内容", fontSize = SettingsType.secondary) },
        placeholder = { Text(placeholder, color = palette.textMuted, fontSize = SettingsType.secondary) },
        textStyle = TextStyle(fontFamily = com.mio.theme.SarasaUi, color = palette.textPrimary, fontSize = SettingsType.body, lineHeight = SettingsType.bodyLine),
        minLines = 4,
        maxLines = 8,
        shape = RoundedCornerShape(12.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = palette.textPrimary,
            unfocusedTextColor = palette.textPrimary,
            focusedContainerColor = palette.low,
            unfocusedContainerColor = palette.low,
            focusedBorderColor = palette.accent,
            unfocusedBorderColor = Color.Transparent,
            cursorColor = palette.accent,
            focusedLabelColor = palette.accent,
            unfocusedLabelColor = palette.textSecondary,
            focusedPlaceholderColor = palette.textMuted,
            unfocusedPlaceholderColor = palette.textMuted,
        ),
    )
}