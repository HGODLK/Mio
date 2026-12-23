package com.mio.ui.settings

import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import com.mio.AppGraph
import com.mio.state.Preference
import com.mio.theme.LocalDeskPalette

/** 工作区布局记忆与重置。 */
@Composable
internal fun LayoutOptions(graph: AppGraph) {
    val palette = LocalDeskPalette.current
    val on = Preference.RestoreLayout.enabled
    // 布局变化后重新判断是否还有可恢复的旧布局。
    val state by graph.shell.state.collectAsState()
    val old = remember(on, state.panes, state.floats) { graph.shell.oldLayout() }
    SettingsCard(Modifier.searchTarget("layout-memory")) {
        SettingsRow(Preference.RestoreLayout.title, "关闭时，切换项目或重启都使用默认布局。",
            onClick = { graph.shell.rememberLayouts(!on) }) {
            Switch(on, graph.shell::rememberLayouts)
        }
        SettingsReveal(on && old != null) {
            SettingsRow("恢复此项目的旧布局", "使用关闭记忆前保存的排布", graph.shell::restoreOldLayout) { Text("恢复", color = palette.accent) }
        }
        SettingsCardDivider()
        SettingsRow("重置当前项目布局", "只重置窗口排布，编辑页签、草稿和文档不受影响。", graph.shell::resetLayout) { Text("重置", color = palette.accent) }
    }
    SettingsCaption("关闭后旧记录会保留但停用。重新开启时以当前布局为起点，其他项目的旧布局需手动恢复。")
}
