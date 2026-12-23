package com.mio.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.dp
import com.mio.AppGraph
import com.mio.state.permission.PermissionChoice
import com.mio.state.permission.PermissionKind
import com.mio.theme.DeskType
import com.mio.theme.LocalDeskPalette
import com.mio.ui.chat.PopupCard
import com.mio.ui.chat.PopupOption
import com.mio.ui.components.AnchoredPopup
import com.mio.ui.components.BoundsReporter

/** 权限管理：默认策略、当前会话授权、已信任设备。文件范围只在工作区页配置，这里跳转过去。 */
@Composable
internal fun PermissionSettings(graph: AppGraph, openFileAccess: () -> Unit) {
    val center = graph.permissions
    val state by center.state.collectAsState()
    val threads by graph.threads.threads.collectAsState()
    val fileMode by graph.features.fileAccessMode.collectAsState()
    val palette = LocalDeskPalette.current
    LaunchedEffect(state.global, state.kinds) { graph.agent.usb.approvals.clearDenied() }

    SettingsGroupTitle("默认策略", Modifier.searchTarget("permissions"))
    SettingsCard {
        PolicyRow("全局默认", "分项选择“跟随全局”时使用", state.global.label,
            listOf(PermissionChoice.ASK, PermissionChoice.ALWAYS), state.global, center::setGlobal)
        PermissionKind.entries.forEach { kind ->
            SettingsCardDivider()
            val choice = state.choice(kind)
            val shown = if (choice == PermissionChoice.FOLLOW) "跟随 · ${state.effective(kind).label}" else choice.label
            PolicyRow(kind.title, kind.note, shown, PermissionChoice.entries, choice) { center.setChoice(kind, it) }
        }
    }
    SettingsStateSwitch(PermissionKind.entries.any { state.effective(it) == PermissionChoice.ALWAYS }) { always ->
        SettingsCaption(if (always == true) "选择“从不询问”的能力会直接执行，不再逐项确认。提问、计划确认和清除数据仍会询问；系统权限、工作区边界和已禁用的工具不受影响。"
            else "拒绝或接管后，本会话的同类授权会立即撤销。")
    }

    SettingsGroupTitle("当前会话授权", Modifier.searchTarget("permission-grants"))
    SettingsStateSwitch(state.grants.isEmpty(), label = "会话授权") { empty ->
        SettingsCard {
            if (empty == true) SettingsRow("没有会话授权", "在授权面板选择“本会话无需询问”后显示在这里")
            else state.grants.sortedBy { it.kind }.forEach { grant ->
                key(grant) {
                    val title = threads.find { it.id == grant.thread }?.title?.takeIf { it.isNotBlank() } ?: "未命名会话"
                    SettingsRow(grant.kind.title, listOf(title, grant.target).filter { it.isNotBlank() }.joinToString(" · ")) {
                        TextButton({ center.revoke(grant) }) { Text("撤销") }
                    }
                }
            }
        }
    }

    SettingsGroupTitle("已信任设备", Modifier.searchTarget("trusted-devices"))
    SettingsStateSwitch(state.trusted.isEmpty(), label = "信任设备") { empty ->
        SettingsCard {
            if (empty == true) SettingsRow("没有信任的设备", "在设备授权面板勾选“记住并信任”后显示在这里")
            else state.trusted.forEach { (device, label) ->
                key(device) {
                    SettingsRow(label, device.kind.title + " · " + device.identity) {
                        TextButton({ center.distrust(device) }) { Text("撤销") }
                    }
                }
            }
        }
    }
    val lasting = state.trusted.keys.count { state.effective(it.kind) == PermissionChoice.ASK }
    SettingsReveal(lasting > 0) {
        SettingsCaption("有 $lasting 项设备信任仍在生效，即使对应能力设为“每次询问”也会直接放行。")
    }

    SettingsGroupTitle("其他权限")
    SettingsCard {
        SettingsRow("文件读取范围", fileMode.label, openFileAccess) {
            Text("›", color = palette.textMuted, fontSize = DeskType.reading)
        }
        SettingsCardDivider()
        SettingsRow("恢复默认", "全部改回每次询问，并撤销所有授权与信任", center::reset) {
            Text("重置", color = palette.danger)
        }
    }
}

@Composable
private fun PolicyRow(
    title: String, note: String, shown: String,
    options: List<PermissionChoice>, selected: PermissionChoice, choose: (PermissionChoice) -> Unit,
) {
    var anchor by remember { mutableStateOf(Rect.Zero) }
    var visible by remember { mutableStateOf(false) }
    SettingsRow(title, note, { visible = true }) {
        Text("$shown  ⌄", BoundsReporter { anchor = it }, fontSize = DeskType.detail,
            color = LocalDeskPalette.current.textSecondary)
    }
    AnchoredPopup(visible, { visible = false }, anchor, Modifier.width(176.dp)) {
        PopupCard {
            options.forEach { option ->
                PopupOption(option.label, null, option == selected) { choose(option); visible = false }
            }
        }
    }
}

/** 合并页里的一段内容，沿用整页的行间距，不自带滚动。 */
@Composable
internal fun SettingsBlock(content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { content() }
}
