package com.deskone.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.deskone.AppGraph
import com.deskone.BuildConfig
import com.deskone.core.model.RuntimeMode
import com.deskone.engine.runtime.ResetKeep
import com.deskone.state.SettingsSection
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import com.deskone.theme.MonoFamily
import com.deskone.ui.components.DeskIconButton
import java.util.Locale

@Composable
fun SettingsDialog(graph: AppGraph, onDismiss: () -> Unit) {
    val palette = LocalDeskPalette.current
    val shell by graph.shell.state.collectAsState()
    val section = shell.settingsSection

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val cardWidth = when {
                maxWidth < 700.dp -> maxWidth * 0.94f
                else -> minOf(920.dp, maxWidth * 0.86f)
            }
            val cardHeight = if (maxHeight < 600.dp) maxHeight * 0.94f else maxHeight * 0.88f
            Box(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.56f)).clickable(onClick = onDismiss))
                Surface(
                    modifier = Modifier.align(Alignment.Center).width(cardWidth).height(cardHeight),
                    shape = RoundedCornerShape(20.dp),
                    color = palette.base,
                    border = null,
                    shadowElevation = 26.dp,
                    tonalElevation = 0.dp,
                ) {
                    Column(Modifier.fillMaxSize()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().height(60.dp).padding(start = 24.dp, end = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("设置", color = palette.textPrimary, fontSize = DeskType.headline, fontWeight = FontWeight.SemiBold)
                            }
                            DeskIconButton(Icons.Rounded.Close, "关闭设置", onDismiss)
                        }
                        Box(Modifier.fillMaxWidth().height(1.dp).background(palette.subtle))
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 9.dp),
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            SettingsSection.entries.forEach { item ->
                                SettingsChoice(
                                    label = item.label,
                                    selected = item == section,
                                    onClick = { graph.shell.openSettings(item) },
                                )
                            }
                        }
                        Box(Modifier.fillMaxWidth().height(1.dp).background(palette.subtle))
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            when (section) {
                                SettingsSection.MODEL -> ModelSettingsSection(graph)
                                SettingsSection.RUNTIME -> RuntimeSettingsSection(graph)
                                SettingsSection.AGENTS -> AgentSettingsSection(graph)
                                SettingsSection.SECURITY -> SecuritySettingsSection(graph)
                                SettingsSection.ABOUT -> AboutSettingsSection()
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsPage(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        content = content,
    )
}

@Composable
private fun RuntimeSettingsSection(graph: AppGraph) {
    val palette = LocalDeskPalette.current
    val status by graph.settings.engineStatus.collectAsState()
    val progress by graph.settings.installProgress.collectAsState()
    val connection by graph.settings.connectionStatus.collectAsState()
    val connectionError by graph.settings.connectionError.collectAsState()
    val memory by graph.settings.memoryStatus.collectAsState()
    val message by graph.settings.statusMessage.collectAsState()
    val logs = remember(status.phase, status.error, status.baseUrl) { graph.settings.recentLogs(80) }

    SettingsPage {
        SettingsGroupTitle("DSH 运行时")
        SettingsCard {
            SettingsRow(
                title = "状态",
                subtitle = phaseLabel(status.phase) + (status.error?.let { " · $it" } ?: ""),
                trailing = {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SettingsChoice(
                            label = if (status.running) "运行中" else "启动",
                            selected = status.running,
                            onClick = { if (status.running) graph.settings.stopRuntime() else graph.settings.startRuntime() },
                        )
                    }
                },
            )
            if (!status.runtimeBundled) {
                SettingsCardBody {
                    Text("运行时未打包", color = palette.textPrimary, fontSize = DeskType.body, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text("构建时运行 runtime/build-runtime.sh 生成产物后重新打包。", color = palette.textMuted, fontSize = DeskType.caption, lineHeight = 18.sp)
                }
            }
            progress?.let { value ->
                SettingsCardBody {
                    Text("正在安装运行环境", color = palette.textSecondary, fontSize = DeskType.detail)
                    Spacer(Modifier.height(8.dp))
                    Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(99.dp)).background(palette.high)) {
                        Box(Modifier.fillMaxWidth(value.coerceIn(0f, 1f)).height(6.dp).background(palette.accent))
                    }
                }
            }
            SettingsCardDivider()
            SettingsRow(
                title = "版本",
                subtitle = listOfNotNull(
                    status.bundledVersion?.let { "运行时 $it" },
                    status.dshVersion?.let { "DSH $it" },
                    status.nodeVersion?.let { "Node $it" },
                ).joinToString(" · ").ifBlank { "未知" },
            )
            SettingsCardDivider()
            SettingsRow(
                title = "连接",
                subtitle = connectionError ?: connection ?: if (status.baseUrl != null) status.baseUrl else "等待引擎启动",
            )
            SettingsCardDivider()
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SettingsChoice("安装", false, { graph.settings.installRuntime() }, Modifier.weight(1f))
                SettingsChoice("停止", false, { graph.settings.stopRuntime() }, Modifier.weight(1f))
                SettingsChoice("重置", false, { graph.settings.resetRuntime(setOf(ResetKeep.UI_AND_SKILLS)) }, Modifier.weight(1f))
            }
        }

        SettingsGroupTitle("启动方式", Modifier.padding(top = 12.dp))
        SettingsCard {
            SettingsCardBody {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    RuntimeMode.entries.forEach { mode ->
                        SettingsChoice(
                            label = mode.label,
                            selected = when (mode) {
                                RuntimeMode.TAWCROOT -> status.tawcEngineEnabled
                                RuntimeMode.DIRECT_LAUNCH -> status.directEngineEnabled
                                RuntimeMode.PROOT -> !status.tawcEngineEnabled && !status.directEngineEnabled
                            },
                            onClick = { graph.settings.selectRuntimeMode(mode) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }

        SettingsGroupTitle("设备内存", Modifier.padding(top = 12.dp))
        SettingsCard {
            SettingsCardBody {
                Text(
                    "已用 ${formatGb(memory.usedBytes)} / ${formatGb(memory.totalBytes)} GB，DeskOne 占用 ${formatMb(memory.appPidBytes)} MB",
                    color = palette.textSecondary,
                    fontSize = DeskType.detail,
                )
                Spacer(Modifier.height(8.dp))
                Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(99.dp)).background(palette.high)) {
                    Box(Modifier.fillMaxWidth(memory.usedFraction).height(6.dp).background(if (memory.usedFraction > 0.86f) palette.danger else palette.cdp))
                }
            }
        }

        SettingsGroupTitle("最近日志", Modifier.padding(top = 12.dp))
        SettingsCard {
            SettingsCardBody {
                if (logs.isEmpty()) {
                    Text("暂无日志", color = palette.textMuted, fontSize = DeskType.detail)
                } else {
                    Column(Modifier.fillMaxWidth().heightIn(max = 220.dp).verticalScroll(rememberScrollState())) {
                        logs.takeLast(40).forEach { line ->
                            Text(line, color = palette.textSecondary, fontSize = DeskType.caption, fontFamily = MonoFamily, lineHeight = 18.sp)
                        }
                    }
                }
            }
        }
        message?.let {
            Text(it, color = palette.textMuted, fontSize = DeskType.caption, modifier = Modifier.padding(start = 16.dp, top = 8.dp))
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun SecuritySettingsSection(graph: AppGraph) {
    val palette = LocalDeskPalette.current
    val safety by graph.settings.safetyGateEnabled.collectAsState()
    val theme by graph.settings.themeLight.collectAsState()

    SettingsPage {
        SettingsGroupTitle("写入确认")
        SettingsCard {
            SettingsRow(
                title = "改文件前先问我",
                subtitle = "DSH 的敏感工具调用会先显示审批卡，由你允许或拒绝。",
                onClick = { graph.settings.setSafetyGate(!safety) },
                trailing = { SettingsChoice(if (safety) "已开启" else "已关闭", safety, { graph.settings.setSafetyGate(!safety) }) },
            )
        }
        SettingsGroupTitle("外观", Modifier.padding(top = 12.dp))
        SettingsCard {
            SettingsCardBody {
                Text("主题", color = palette.textSecondary, fontSize = DeskType.body)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    listOf<Pair<String, Boolean?>>("跟随系统" to null, "深色" to false, "浅色" to true).forEach { (label, value) ->
                        SettingsChoice(label, theme == value, { graph.settings.setThemeLight(value) }, Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun AboutSettingsSection() {
    val palette = LocalDeskPalette.current
    val uriHandler = LocalUriHandler.current
    SettingsPage {
        SettingsGroupTitle("版本")
        SettingsCard {
            SettingsRow(title = "DeskOne", subtitle = "版本 ${BuildConfig.VERSION_NAME}")
            SettingsCardDivider()
            SettingsRow(title = "应用 ID", subtitle = BuildConfig.APPLICATION_ID)
        }
        SettingsGroupTitle("开源与许可", Modifier.padding(top = 12.dp))
        SettingsCard {
            SettingsCardBody {
                Text(
                    "DeskOne 基于 ccch1mneyyy/dsh-go 二次开发，不是 dsh-go 的官方应用，也不使用它的 Logo、吉祥物和美术资产。",
                    color = palette.textSecondary,
                    fontSize = DeskType.body,
                    lineHeight = 22.sp,
                )
            }
            SettingsCardDivider()
            SettingsRow(
                title = "上游仓库",
                subtitle = "github.com/ccch1mneyyy/dsh-go",
                onClick = { uriHandler.openUri("https://github.com/ccch1mneyyy/dsh-go") },
            )
            SettingsCardDivider()
            SettingsRow(title = "许可", subtitle = "GNU Affero General Public License v3.0（AGPL-3.0）")
        }
    }
}

private fun phaseLabel(phase: String): String = when (phase) {
    "notInstalled" -> "运行时未安装"
    "installing" -> "正在安装"
    "installed" -> "已安装"
    "starting" -> "正在启动"
    "running" -> "运行中"
    "stopping" -> "正在停止"
    "error" -> "错误"
    else -> phase
}

private fun formatGb(bytes: Long): String = String.format(Locale.US, "%.2f", bytes / 1024.0 / 1024.0 / 1024.0)
private fun formatMb(bytes: Long): String = String.format(Locale.US, "%.1f", bytes / 1024.0 / 1024.0)
