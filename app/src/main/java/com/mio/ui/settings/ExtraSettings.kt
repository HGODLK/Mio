package com.mio.ui.settings

import com.mio.state.openDevices

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import com.mio.AppGraph
import com.mio.state.SettingsSection
import com.mio.state.WorkbenchPreferences
import com.mio.theme.LocalDeskPalette
import com.mio.ui.storage.DeviceWorkspaceFlow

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
    DevicePreferences(graph)
}

@Composable
internal fun DevicePreferences(graph: AppGraph) {
    val options = WorkbenchPreferences
    val palette = LocalDeskPalette.current
    SettingsGroupTitle("终端与设备", Modifier.searchTarget("devices"))
    SettingsCard {
        OptionRow(com.mio.state.Preference.TerminalSize)
        SettingsCardDivider()
        OptionRow(com.mio.state.Preference.Scrollback)
        SettingsCardDivider()
        var baud by remember { mutableIntStateOf(options.baud) }
        var choosing by remember { mutableStateOf(false) }
        SettingsRow("打开终端与设备", "终端、串口、USB、蓝牙与局域网", {
            graph.shell.closeSettings()
            graph.shell.openDevices(com.mio.state.WorkbenchTab.USB)
        })
        SettingsCardDivider()
        SettingsRow("默认波特率", onClick = { choosing = !choosing }) { Text("$baud ›", color = palette.accent) }
        SettingsReveal(choosing) {
            androidx.compose.foundation.layout.Column {
                listOf(9600, 19200, 38400, 57600, 115200, 230400, 460800, 921600).forEach { speed ->
                    SettingsRow("$speed", onClick = { baud = speed; options.baud = speed; choosing = false })
                }
            }
        }
    }
}
