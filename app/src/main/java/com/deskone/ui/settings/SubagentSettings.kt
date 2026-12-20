package com.deskone.ui.settings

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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deskone.AppGraph
import com.deskone.core.model.SubagentRuntimeConfig
import com.deskone.core.model.SubagentFeatureSupport
import com.deskone.core.model.SubagentPermission
import com.deskone.core.model.SubagentSupport
import com.deskone.state.SubagentSettingsController
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette

/**
 * 设置页“子代理”整组卡片：默认模型、思考强度、最大并发、权限、嵌套创建开关与子代理追加指令。
 * 配置由 [SubagentSettingsController] 持久化并推送到 Agent 主机；主机按各后端真实支持的接口下发：
 * Claude Code 支持模型/强度/并发/嵌套/追加指令，Codex 支持并发/嵌套，其它后端不伪造支持。
 */
@Composable
fun SubagentSettings(graph: AppGraph) {
    val localContext = LocalContext.current
    val controller = remember(graph) { SubagentSettingsController.obtain(localContext.applicationContext ?: localContext, graph) }
    val stored by controller.config.collectAsState()
    val capabilities by controller.capabilities.collectAsState()
    val syncStatus by controller.syncStatus.collectAsState()
    var draft by remember { mutableStateOf(stored) }
    // 本地编辑态避免逐字异步收集跳动；控制器同步写入后以实际保存值为准。
    LaunchedEffect(stored) {
        if (draft != stored) draft = stored
    }
    fun update(next: SubagentRuntimeConfig) {
        controller.update(next)
        draft = controller.config.value
    }

    val palette = LocalDeskPalette.current
    val permissionSupported = capabilities.values.any { it.permission }
    val supportedBackends = capabilities.filterValues { it.any }

    SettingsGroupTitle("子代理", Modifier.padding(top = 12.dp))
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SettingsCard {
            SettingsCardBody {
                SubagentFieldTitle("默认模型")
                SubagentFieldHint("留空跟随主代理；Claude Code 支持为子代理单独指定模型。")
                SubagentTextField(
                    value = draft.model,
                    onValueChange = { update(draft.copy(model = it)) },
                    placeholder = "例如 claude-haiku-4-5，留空跟随主代理",
                )

                Spacer(Modifier.height(4.dp))
                SubagentFieldTitle("思考强度")
                SubagentFieldHint("留空跟随主代理；仅对声明支持该档位的后端与模型生效。")
                SubagentChoiceGrid(
                    options = listOf("" to "跟随主代理") + SubagentRuntimeConfig.EffortLevels.map { it to it },
                    selected = draft.effort,
                    columns = 3,
                    onSelect = { update(draft.copy(effort = it)) },
                )

                Spacer(Modifier.height(4.dp))
                SubagentFieldTitle("最大并发")
                SubagentFieldHint("设为 0 时使用后端默认值。Claude Code 的并发和思考强度取决于所用版本。")
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SettingsChoice(
                        label = "−",
                        selected = false,
                        onClick = { update(draft.copy(maxConcurrent = (draft.maxConcurrent - 1).coerceAtLeast(0))) },
                        enabled = draft.maxConcurrent > 0,
                    )
                    Text(
                        text = if (draft.maxConcurrent == 0) "后端默认" else "${draft.maxConcurrent} 个",
                        color = palette.textPrimary,
                        fontSize = DeskType.body,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                    )
                    SettingsChoice(
                        label = "+",
                        selected = false,
                        onClick = { update(draft.copy(maxConcurrent = (draft.maxConcurrent + 1).coerceAtMost(SubagentRuntimeConfig.MaxConcurrent))) },
                        enabled = draft.maxConcurrent < SubagentRuntimeConfig.MaxConcurrent,
                    )
                }

                Spacer(Modifier.height(4.dp))
                SubagentFieldTitle("权限")
                SubagentFieldHint(
                    if (permissionSupported) {
                        "Claude Code 通过工具钩子限制子代理只能读取和搜索文件。主代理权限保持不变。"
                    } else {
                        "当前主机仅支持沿用主代理权限。"
                    },
                )
                SubagentChoiceGrid(
                    // 只展示能真实生效的档位；workspace/full 枚举仅保留给旧数据和未来后端。
                    options = listOf(
                        SubagentPermission.INHERIT.id to SubagentPermission.INHERIT.label,
                        SubagentPermission.READ_ONLY.id to SubagentPermission.READ_ONLY.label,
                    ),
                    selected = draft.permission.id,
                    columns = 2,
                    onSelect = { id ->
                        val permission = SubagentPermission.entries.firstOrNull { it.id == id } ?: SubagentPermission.INHERIT
                        update(draft.copy(permission = permission))
                    },
                    enabled = { id -> id == SubagentPermission.INHERIT.id || permissionSupported },
                )
                Text(
                    text = draft.permission.detail,
                    color = palette.textMuted,
                    fontSize = DeskType.caption,
                    lineHeight = 18.sp,
                )

                Spacer(Modifier.height(4.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        SubagentFieldTitle("嵌套创建")
                        SubagentFieldHint("关闭后子代理不能再派生子代理（最大深度 1）；开启允许一层嵌套（最大深度 2）。")
                    }
                    Spacer(Modifier.width(8.dp))
                    SettingsChoice(
                        label = if (draft.allowNested) "已开启" else "已关闭",
                        selected = draft.allowNested,
                        onClick = { update(draft.copy(allowNested = !draft.allowNested)) },
                    )
                }

                Spacer(Modifier.height(4.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        SubagentFieldTitle("子代理追加指令")
                        SubagentFieldHint("开启并填写后追加到子代理的系统提示词；当前仅 Claude Code 真正支持。")
                    }
                    Spacer(Modifier.width(8.dp))
                    SettingsChoice(
                        label = if (draft.instructionsEnabled) "已开启" else "已关闭",
                        selected = draft.instructionsEnabled,
                        onClick = { update(draft.copy(instructionsEnabled = !draft.instructionsEnabled)) },
                    )
                }
                SubagentTextArea(
                    value = draft.instructions,
                    onValueChange = { update(draft.copy(instructions = it)) },
                    placeholder = "例如：只做只读审查，不要修改文件；先给结论再列依据。",
                )
            }
        }

        SettingsCard {
            SettingsCardBody {
                SubagentFieldTitle("实际支持范围")
                if (supportedBackends.isEmpty()) {
                    Text(
                        text = SubagentCapabilityLine(SubagentSupport.claude, "Claude Code") + "\n" +
                            SubagentCapabilityLine(SubagentSupport.codex, "Codex"),
                        color = palette.textSecondary,
                        fontSize = DeskType.caption,
                        lineHeight = 18.sp,
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        supportedBackends.entries.sortedBy { it.key }.forEach { (backendId, support) ->
                            Text(
                                text = SubagentCapabilityLine(support, SubagentSupport.backendLabel(backendId)),
                                color = palette.textSecondary,
                                fontSize = DeskType.caption,
                                lineHeight = 18.sp,
                            )
                        }
                    }
                }
                Text(
                    text = "其他 ACP 后端未暴露子代理配置接口，沿用主代理或后端默认值。改动保存在本机并同步到 Agent 主机，在新会话/新子代理创建时生效。",
                    color = palette.textMuted,
                    fontSize = DeskType.caption,
                    lineHeight = 18.sp,
                )
                syncStatus?.let { status ->
                    Text(
                        text = status,
                        color = palette.textMuted,
                        fontSize = DeskType.caption,
                        lineHeight = 18.sp,
                    )
                }
            }
        }
    }
}

private fun SubagentCapabilityLine(support: SubagentFeatureSupport, label: String): String =
    "$label：${support.summary}" + if (!support.permission) "；权限跟随主代理" else ""

@Composable
private fun SubagentFieldTitle(text: String) {
    Text(
        text = text,
        color = LocalDeskPalette.current.textPrimary,
        fontSize = DeskType.body,
        fontWeight = FontWeight.SemiBold,
        lineHeight = 20.sp,
    )
}

@Composable
private fun SubagentFieldHint(text: String) {
    Text(
        text = text,
        color = LocalDeskPalette.current.textSecondary,
        fontSize = DeskType.caption,
        lineHeight = 18.sp,
    )
}

/** 两列/三列等宽选项网格；避免窄屏横向溢出，同时保持触控目标大小一致。 */
@Composable
private fun SubagentChoiceGrid(
    options: List<Pair<String, String>>,
    selected: String,
    columns: Int,
    onSelect: (String) -> Unit,
    enabled: (String) -> Boolean = { true },
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        options.chunked(columns).forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                row.forEach { (value, label) ->
                    SettingsChoice(
                        label = label,
                        selected = selected == value,
                        onClick = { onSelect(value) },
                        modifier = Modifier.weight(1f),
                        enabled = enabled(value),
                    )
                }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun SubagentTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
) {
    val palette = LocalDeskPalette.current
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        label = { Text("模型 ID", fontSize = DeskType.caption) },
        placeholder = { Text(placeholder, color = palette.textMuted, fontSize = DeskType.caption) },
        textStyle = TextStyle(fontFamily = com.deskone.theme.SarasaUi, color = palette.textPrimary, fontSize = DeskType.detail, lineHeight = 20.sp),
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
private fun SubagentTextArea(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
) {
    val palette = LocalDeskPalette.current
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        label = { Text("追加指令内容", fontSize = DeskType.caption) },
        placeholder = { Text(placeholder, color = palette.textMuted, fontSize = DeskType.caption) },
        textStyle = TextStyle(fontFamily = com.deskone.theme.SarasaUi, color = palette.textPrimary, fontSize = DeskType.detail, lineHeight = 20.sp),
        minLines = 3,
        maxLines = 6,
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