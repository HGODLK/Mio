package com.deskone.ui.settings

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import com.deskone.AppGraph
import com.deskone.state.SettingsSection
import com.deskone.state.WorkbenchPreferences
import com.deskone.theme.LocalDeskPalette
import com.deskone.ui.storage.DeviceWorkspaceFlow

@Composable
internal fun ExtraSettings(graph: AppGraph, section: SettingsSection, scroll: ScrollState) {
    val options = WorkbenchPreferences
    val palette = LocalDeskPalette.current
    if (section == SettingsSection.WORKSPACES) {
        var picking by remember { mutableStateOf(false) }
        var binding by remember { mutableStateOf(false) }
        val current by graph.threads.selectedThreadId.collectAsState()
        if (binding && current != null) {
            androidx.activity.compose.BackHandler { binding = false }
            androidx.compose.foundation.layout.Column {
                SettingsChoice("‹ 工作区", false, { binding = false })
                WorkspaceBindingPanel(graph, current!!, Modifier.weight(1f), onDone = { binding = false })
            }
            return
        }
        val system = rememberWorkspaceSystemFolderPicker(graph) { picking = false }
        if (picking) DeviceWorkspaceFlow(graph = graph, onClose = { picking = false },
            onBound = { picking = false }, embedded = false, onSystemPick = system, modifier = Modifier.fillMaxSize())
        WorkspaceManagerPanel(graph, Modifier.fillMaxSize(), onBind = if (current == null) null else ({ binding = true }), onOpenDevicePicker = { picking = true }, onSystemPick = system)
        return
    }
    SettingsPage(scroll) {
        SettingsCard(Modifier.searchTarget(section.name.lowercase())) {
            when (section) {
                SettingsSection.INTERACTION -> {
                    var enabled by remember { mutableStateOf(options.enterApproval) }
                    SettingsRow("回车批准权限", "输入框为空且只有一项待审批时，Enter 允许一次。",
                        { enabled = !enabled; options.enterApproval = enabled }) {
                        SettingsChoice(if (enabled) "已开启" else "已关闭", enabled, { enabled = !enabled; options.enterApproval = enabled })
                    }
                }
                SettingsSection.DEVICES -> {
                    var baud by remember { mutableIntStateOf(options.baud) }
                    var choosing by remember { mutableStateOf(false) }
                    SettingsRow("USB 设备", "查看设备与串口连接", {
                        graph.shell.closeSettings()
                        graph.agent.usb.visible.value = true
                    })
                    SettingsCardDivider()
                    SettingsRow("默认波特率", onClick = { choosing = !choosing }) { Text("$baud ›", color = palette.accent) }
                    androidx.compose.animation.AnimatedVisibility(choosing) {
                        androidx.compose.foundation.layout.Column {
                            listOf(9600, 19200, 38400, 57600, 115200, 230400, 460800, 921600).forEach { speed ->
                                SettingsRow("$speed", onClick = { baud = speed; options.baud = speed; choosing = false })
                            }
                        }
                    }
                }
                SettingsSection.STORAGE -> {
                    var auto by remember { mutableStateOf(options.autoClean) }
                    SettingsRow("自动清理", "退到后台或内存紧张时释放闲置缓存。", { auto = !auto; options.autoClean = auto }) {
                        SettingsChoice(if (auto) "已开启" else "已关闭", auto, { auto = !auto; options.autoClean = auto })
                    }
                    SettingsCardDivider()
                    SettingsRow("清理会话缓存", "保留历史、草稿、附件和运行中的任务。", {
                        com.deskone.ui.chat.trimConversationCaches(graph)
                        graph.shell.showToast("已清理闲置会话缓存")
                    })
                }
                else -> Unit
            }
        }
    }
}
