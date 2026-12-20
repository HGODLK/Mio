package com.mio.ui.settings

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mio.AppGraph
import com.mio.theme.LocalDeskPalette
import com.mio.theme.MonoFamily
import java.util.Locale

/**
 * “运行环境”分类：Agent 主机状态与操作、设备内存、按需工具链、默认折叠的技术日志。
 * 技术日志只在用户点开或从“查看日志 / 搜索技术日志”直达时展开。
 */
@Composable
internal fun RuntimeSettingsSection(
    graph: AppGraph,
    scrollState: ScrollState,
    logsExpanded: Boolean,
    onLogsExpandedChange: (Boolean) -> Unit,
) {
    val palette = LocalDeskPalette.current
    val status by graph.settings.engineStatus.collectAsState()
    val progress by graph.settings.installProgress.collectAsState()
    val memory by graph.settings.memoryStatus.collectAsState()
    val message by graph.settings.statusMessage.collectAsState()
    // 主机状态每轮会带上最新日志；用结构化相等避免相同内容重复刷新，日志增长时增量追加。
    val sourceLogs = remember(status.phase, status.error, status.recentLogs) {
        graph.settings.recentLogs(200).ifEmpty { status.recentLogs }
    }
    var logs by remember { mutableStateOf(sourceLogs) }
    LaunchedEffect(sourceLogs) {
        if (logs != sourceLogs) logs = sourceLogs
    }
    val logScroll = rememberScrollState()
    var stickLogBottom by remember { mutableStateOf(true) }
    LaunchedEffect(logScroll) {
        snapshotFlow { logScroll.value to logScroll.maxValue }.collect { (value, max) ->
            stickLogBottom = max <= 0 || value >= max - 24
        }
    }
    LaunchedEffect(logs.size, logsExpanded) {
        if (!logsExpanded) return@LaunchedEffect
        withFrameNanos { }
        if (stickLogBottom && logScroll.maxValue > 0) logScroll.animateScrollTo(logScroll.maxValue)
    }
    LaunchedEffect(Unit) { graph.settings.refreshMemory() }
    SettingsPage(scrollState) {
        SettingsGroupTitle("Agent 主机", Modifier.searchTarget("runtime-host"))
        SettingsCard {
            SettingsRow(
                title = status.failureTitle ?: "运行状态",
                subtitle = phaseLabel(status.phase) + (status.failureReason?.let { " · $it" } ?: ""),
                trailing = {
                    SettingsChoice(
                        label = if (status.running) "运行中" else "重试",
                        selected = status.running,
                        onClick = { if (status.running) graph.settings.stopRuntime() else graph.settings.startRuntime() },
                    )
                },
            )
            if (!status.runtimeBundled) {
                SettingsCardBody {
                    Text(
                        text = "运行时没起来：构建缺资源",
                        color = palette.textPrimary,
                        fontSize = SettingsType.cardTitle,
                        lineHeight = SettingsType.cardTitleLine,
                        fontWeight = FontWeight.SemiBold,
                    )
                    SettingsCaption("在 x86_64 Linux 上运行 runtime/build-runtime.sh arm64-v8a，生成 runtime/out/arm64-v8a 后重新打包。")
                }
            }
            progress?.let { value ->
                SettingsCardBody {
                    SettingsDescription("正在解包运行环境")
                    Spacer(Modifier.height(2.dp))
                    Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(99.dp)).background(palette.high)) {
                        Box(Modifier.fillMaxWidth(value.coerceIn(0f, 1f)).height(6.dp).background(palette.accent))
                    }
                }
            }
            SettingsRow(
                title = "版本",
                subtitle = listOfNotNull(
                    status.bundledVersion?.let { "运行时 $it" },
                    status.agentHostVersion?.let { "agent-host $it" },
                    status.nodeVersion?.let { "Node $it" },
                ).joinToString(" · ").ifBlank { "未知" },
            )
            SettingsRow(
                title = "连接",
                subtitle = if (status.ready) status.baseUrl ?: "已连接" else "等待 Agent 主机",
            )
            SettingsCardBody {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SettingsChoice("安装", false, { graph.settings.installRuntime() }, Modifier.widthIn(min = 64.dp))
                    SettingsChoice("停止", false, { graph.settings.stopRuntime() }, Modifier.widthIn(min = 64.dp))
                    SettingsChoice("重置", false, { graph.settings.resetRuntime(emptySet()) }, Modifier.widthIn(min = 64.dp))
                }
            }
        }
        message?.takeIf { it.isNotBlank() }?.let { text ->
            SettingsCaption(text, Modifier.padding(horizontal = 4.dp))
        }
        DevicePreferences(graph)
        ToolchainPreferences(graph)
        SettingsGroupTitle("设备内存", Modifier.searchTarget("runtime-memory"))
        SettingsCard {
            SettingsCardBody {
                SettingsDescription("已用 ${formatGb(memory.usedBytes)} / ${formatGb(memory.totalBytes)} GB，Mio 占用 ${formatMb(memory.appPidBytes)} MB")
                Spacer(Modifier.height(2.dp))
                Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(99.dp)).background(palette.high)) {
                    Box(
                        Modifier
                            .fillMaxWidth(memory.usedFraction)
                            .height(6.dp)
                            .background(if (memory.usedFraction > 0.86f) palette.danger else palette.cdp),
                    )
                }
            }
        }
        SettingsGroupTitle("日志与诊断", Modifier.searchTarget("runtime-logs"))
        SettingsCard {
            SettingsRow(
                title = "技术日志",
                subtitle = if (logsExpanded) "实时更新 · 共 ${logs.size} 行 · 点按收起" else "默认折叠 · 点按展开查看最近日志",
                onClick = { onLogsExpandedChange(!logsExpanded) },
                trailing = {
                    Icon(
                        imageVector = if (logsExpanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                        contentDescription = if (logsExpanded) "收起技术日志" else "展开技术日志",
                        tint = palette.textSecondary,
                        modifier = Modifier.size(20.dp),
                    )
                },
            )
            SettingsReveal(visible = logsExpanded) {
                SettingsCardBody {
                    if (logs.isEmpty()) {
                        SettingsDescription("暂无日志")
                    } else {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 260.dp)
                                .verticalScroll(logScroll),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            logs.takeLast(20).forEach { line ->
                                Text(
                                    text = line,
                                    color = palette.textSecondary,
                                    fontSize = SettingsType.secondary,
                                    lineHeight = 19.sp,
                                    fontFamily = MonoFamily,
                                )
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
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