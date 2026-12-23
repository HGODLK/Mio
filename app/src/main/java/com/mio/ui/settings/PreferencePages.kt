package com.mio.ui.settings

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.dp
import com.mio.AppGraph
import com.mio.state.Preference
import com.mio.state.SettingsSection
import com.mio.state.WorkbenchPreferences
import com.mio.theme.DeskType
import com.mio.theme.LocalDeskPalette
import com.mio.tools.*
import com.mio.ui.chat.PopupCard
import com.mio.ui.chat.PopupOption
import com.mio.ui.components.*

internal val detailNames = mapOf(
    "manage" to "管理工作区", "access" to "文件权限与白名单",
    "library" to "提示词、规则与工作流", "memory" to "项目记忆",
    "servers" to "MCP 服务器", "skills" to "技能", "commands" to "自定义命令",
    "backup" to "备份与恢复", "output" to "任务产物", "context" to "当前会话上下文",
)

@Composable
internal fun DetailRow(id: String, open: (String) -> Unit) {
    SettingsRow(detailNames.getValue(id), onClick = { open(id) }) {
        Text("›", color = LocalDeskPalette.current.textMuted, fontSize = DeskType.reading)
    }
}

@Composable
private fun Toggle(title: String, checked: Boolean, note: String? = null, change: (Boolean) -> Unit) {
    SettingsRow(title, note, { change(!checked) }) {
        Switch(checked = checked, onCheckedChange = change)
    }
}

@Composable
internal fun OptionRow(option: Preference) {
    if (option.values.isEmpty()) {
        Toggle(option.title, option.enabled) { option.value = if (it) 1 else 0 }
        return
    }
    var anchor by remember { mutableStateOf(Rect.Zero) }
    var visible by remember { mutableStateOf(false) }
    SettingsRow(option.title, onClick = { visible = true }) {
        Text(option.label + "  ⌄", Modifier.then(BoundsReporter { anchor = it }),
            fontSize = DeskType.detail, color = LocalDeskPalette.current.textSecondary)
    }
    AnchoredPopup(visible, { visible = false }, anchor, Modifier.width(176.dp)) {
        PopupCard {
            option.values.forEachIndexed { index, label ->
                PopupOption(label, null, index == option.value) {
                    option.value = index
                    visible = false
                }
            }
        }
    }
}

@Composable
internal fun OptionGroup(vararg options: Preference) {
    SettingsCard {
        options.forEachIndexed { index, option ->
            if (index > 0) SettingsCardDivider()
            OptionRow(option)
        }
    }
}

@Composable
internal fun PreferencePage(graph: AppGraph, page: SettingsSection, open: (String) -> Unit) {
    SettingsBlock {
        when (page) {
            SettingsSection.INTERACTION -> {
                SettingsGroupTitle("启动", Modifier.searchTarget("startup"))
                OptionGroup(Preference.RestoreChat)
                LayoutOptions(graph)
                SettingsGroupTitle("通知", Modifier.searchTarget("notifications"))
                OptionGroup(Preference.TaskAlerts, Preference.ApprovalAlerts)
                val context = androidx.compose.ui.platform.LocalContext.current
                SettingsCard {
                    SettingsRow("系统通知权限", onClick = {
                        context.startActivity(android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName))
                    })
                }
                SettingsGroupTitle("键盘", Modifier.searchTarget("interaction"))
                SettingsCard {
                    OptionRow(Preference.Enter)
                    SettingsCardDivider()
                    var approval by remember { mutableStateOf(WorkbenchPreferences.enterApproval) }
                    Toggle("回车批准权限", approval, "输入框为空且仅有一项待审批时允许一次。") {
                        approval = it
                        WorkbenchPreferences.enterApproval = it
                    }
                }
                SettingsCaption("Shift + Enter 换行，Tab 补全指令，Ctrl + P 快速打开文件。")
            }
            SettingsSection.CHAT -> {
                SettingsGroupTitle("消息显示", Modifier.searchTarget("conversation"))
                OptionGroup(Preference.Reasoning, Preference.Tools, Preference.Combine, Preference.Captures, Preference.Wrap)
                SettingsGroupTitle("输入与阅读")
                OptionGroup(Preference.Send, Preference.Follow, Preference.AutoTitle)
                SettingsCaption("Agent 没有返回标题时，用当前会话的服务和模型补一次，可能产生少量费用。")
                SettingsGroupTitle("回复信息", Modifier.searchTarget("stats"))
                OptionGroup(Preference.Duration, Preference.Tokens)
                SettingsGroupTitle("上下文")
                SettingsCard { DetailRow("context", open) }
                PersonalizationSettingsSection(graph, open)
            }
            SettingsSection.WORKSPACES -> {
                SettingsGroupTitle("目录与访问", Modifier.searchTarget("workspaces"))
                SettingsCard {
                    DetailRow("manage", open)
                    SettingsCardDivider()
                    DetailRow("access", open)
                }
                SettingsGroupTitle("文件树", Modifier.searchTarget("tree"))
                OptionGroup(Preference.Hidden, Preference.Compact, Preference.IgnoreBuild)
                OfficeOptions(graph.office)
                DevicePreferences(graph)
                SettingsGroupTitle("工具与扩展", Modifier.searchTarget("extensions"))
                SettingsCard { DetailRow("servers", open) }
                SettingsCard {
                    DetailRow("skills", open)
                    SettingsCardDivider()
                    DetailRow("commands", open)
                }
            }
            else -> Unit
        }
    }
}

@Composable
internal fun StorageOptions(graph: AppGraph, open: (String) -> Unit) {
    val captures by graph.browserCaptures.captures.collectAsState()
    val bytes = captures.values.sumOf { list -> list.sumOf { it.sizeBytes.toLong() } }
    var auto by remember { mutableStateOf(WorkbenchPreferences.autoClean) }
    SettingsGroupTitle("闲置缓存", Modifier.searchTarget("storage"))
    SettingsCard {
        Toggle("自动清理", auto, "进入后台或内存紧张时释放。") {
            auto = it
            WorkbenchPreferences.autoClean = it
        }
        SettingsCardDivider()
        SettingsRow("清理会话缓存", "保留历史、草稿、附件和正在运行的任务。", {
            com.mio.ui.chat.trimConversationCaches(graph)
            graph.shell.showToast("已清理闲置会话缓存")
        }) { Text("清理", color = LocalDeskPalette.current.accent) }
        SettingsCardDivider()
        SettingsRow("浏览器截图缓存", android.text.format.Formatter.formatFileSize(androidx.compose.ui.platform.LocalContext.current, bytes)) {
            androidx.compose.material3.TextButton(enabled = bytes > 0, onClick = { graph.browserCaptures.clearAll() }) { Text("清理") }
        }
    }
    SettingsGroupTitle("数据管理")
    SettingsCard {
        DetailRow("output", open)
        SettingsCardDivider()
        DetailRow("backup", open)
    }
}

@Composable
internal fun ToolchainPreferences(graph: AppGraph) {
    var expanded by remember { mutableStateOf(false) }
    val target = LocalSettingsSearchTarget.current
    LaunchedEffect(target?.id) { if (target?.id == "toolchains") expanded = true }
    SettingsCard(Modifier.searchTarget("toolchains")) {
        SettingsRow("开发工具链", onClick = { expanded = !expanded }) {
            SettingsStateSwitch(expanded) { Text(if (it == true) "收起" else "展开") }
        }
    }
    SettingsReveal(expanded) { Column { ToolchainRows(graph) } }
}

@Composable
internal fun PreferenceDetail(graph: AppGraph, id: String, scroll: ScrollState, back: () -> Unit) {
    when (id) {
        "manage" -> ExtraSettings(graph, SettingsSection.WORKSPACES, scroll)
        "access" -> FileAccessSettingsSection(graph, scroll)
        else -> SettingsPage(scroll) {
            if (id == "backup") {
                Backup(graph, null, false)
                return@SettingsPage
            }
            val selected by graph.threads.selectedThreadId.collectAsState()
            val threads by graph.threads.threads.collectAsState()
            val thread = threads.find { it.id == selected }
            if (thread == null) {
                SettingsDescription("请先选择会话。")
                return@SettingsPage
            }
            key(thread.id, id) {
                when (id) {
                    "servers" -> Servers(graph, thread)
                    "output" -> Outputs(graph, thread)
                    "context" -> ContextPanel(graph, thread, back)
                    else -> {
                        val kinds = when (id) {
                            "skills" -> listOf(Kind.SKILL)
                            "commands" -> listOf(Kind.COMMAND)
                            "memory" -> listOf(Kind.MEMORY)
                            else -> listOf(Kind.PROMPT, Kind.RULE, Kind.TEMPLATE, Kind.WORKFLOW)
                        }
                        Editor(graph, thread, if (id == "memory") Page.MEMORY else Page.LIB, {}, back, kinds)
                    }
                }
            }
        }
    }
}
