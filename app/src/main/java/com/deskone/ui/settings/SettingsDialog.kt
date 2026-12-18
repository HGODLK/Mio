package com.deskone.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.deskone.AppGraph
import com.deskone.BuildConfig
import com.deskone.core.model.AgentBackend
import com.deskone.engine.runtime.ResetKeep
import com.deskone.state.SettingsSection
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import com.deskone.theme.MonoFamily
import com.deskone.ui.components.DeskIconButton
import kotlinx.coroutines.launch
import java.util.Locale

private sealed interface SettingsDetail {
    data class Agent(val backend: AgentBackend) : SettingsDetail
    data object Runtime : SettingsDetail
    data object Providers : SettingsDetail
}

/** 设置仍是三分区（通用 / 模型与 Agent / 关于），宽屏左侧导航、窄屏顶部标签。 */
@Composable
fun SettingsDialog(graph: AppGraph, onDismiss: () -> Unit) {
    val palette = LocalDeskPalette.current
    val shell by graph.shell.state.collectAsState()
    val section = shell.settingsSection
    val progress = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    var closing by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { progress.animateTo(1f, com.deskone.motion.deskTween(240)) }
    fun requestClose() {
        if (closing) return
        closing = true
        scope.launch {
            progress.animateTo(0f, com.deskone.motion.deskTween(160))
            onDismiss()
        }
    }
    var detail by remember(section) { mutableStateOf<SettingsDetail?>(null) }
    LaunchedEffect(shell.detailRequest) {
        when (shell.detailRequest) {
            "runtime" -> { detail = SettingsDetail.Runtime; graph.shell.consumeDetailRequest() }
            "providers" -> { detail = SettingsDetail.Providers; graph.shell.consumeDetailRequest() }
        }
    }

    Dialog(onDismissRequest = { requestClose() }, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = maxWidth >= 700.dp
            val cardWidth = if (wide) minOf(960.dp, maxWidth * 0.86f) else maxWidth * 0.94f
            val cardHeight = if (maxHeight < 600.dp) maxHeight * 0.94f else maxHeight * 0.88f
            Box(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.42f)).clickable(interactionSource = null, indication = null, onClick = { requestClose() }))
                val p = progress.value.coerceIn(0f, 1f)
                Surface(
                    modifier = Modifier.align(Alignment.Center).width(cardWidth).height(cardHeight).graphicsLayer {
                        alpha = p; scaleX = 0.975f + 0.025f * p; scaleY = scaleX
                    }.clickable { },
                    shape = RoundedCornerShape(20.dp), color = palette.container,
                    border = BorderStroke(1.dp, palette.strong.copy(alpha = 0.55f)), shadowElevation = 18.dp,
                ) {
                    if (wide) {
                        Row(Modifier.fillMaxSize()) {
                            SettingsNav(section, { graph.shell.openSettings(it) }, Modifier.width(220.dp).fillMaxHeight().background(palette.low))
                            SettingsContent(graph, section, detail, { detail = it }, { requestClose() }, Modifier.weight(1f).fillMaxHeight())
                        }
                    } else {
                        Column(Modifier.fillMaxSize()) {
                            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 10.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("设置", color = palette.textPrimary, fontSize = DeskType.display, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                DeskIconButton(Icons.Rounded.Close, "关闭设置", { requestClose() })
                            }
                            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                SettingsSection.entries.forEach { item -> SettingsChoice(item.label, item == section, { graph.shell.openSettings(item) }) }
                            }
                            SettingsContent(graph, section, detail, { detail = it }, null, Modifier.weight(1f).fillMaxWidth())
                        }
                    }
                }
            }
        }
    }
    LoginDialog(graph)
}

@Composable
private fun SettingsNav(section: SettingsSection, onSelect: (SettingsSection) -> Unit, modifier: Modifier) {
    val palette = LocalDeskPalette.current
    Column(modifier.padding(horizontal = 12.dp, vertical = 20.dp)) {
        Text("设置", color = palette.textPrimary, fontSize = DeskType.display, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 12.dp, bottom = 18.dp))
        SettingsSection.entries.forEach { item ->
            val selected = item == section
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp).heightIn(min = 44.dp).clip(RoundedCornerShape(14.dp))
                    .background(androidx.compose.animation.animateColorAsState(if (selected) palette.high else Color.Transparent, com.deskone.motion.deskTween(220)).value).clickable { onSelect(item) }.padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = when (item) { SettingsSection.GENERAL -> Icons.Rounded.Tune; SettingsSection.MODELS -> Icons.Rounded.AutoAwesome; SettingsSection.ABOUT -> Icons.Rounded.Info },
                    contentDescription = null, tint = if (selected) palette.textPrimary else palette.textMuted, modifier = Modifier.size(18.dp),
                )
                Text(item.label, color = if (selected) palette.textPrimary else palette.textSecondary, fontSize = DeskType.body, fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal)
            }
        }
    }
}

@Composable
private fun SettingsContent(graph: AppGraph, section: SettingsSection, detail: SettingsDetail?, onDetail: (SettingsDetail?) -> Unit, onDismiss: (() -> Unit)?, modifier: Modifier) {
    Box(modifier) { SettingsPages(graph, section, detail, onDetail, onDismiss) }
}

@Composable
private fun SettingsPages(graph: AppGraph, section: SettingsSection, detail: SettingsDetail?, onDetail: (SettingsDetail?) -> Unit, onDismiss: (() -> Unit)?) {
    val palette = LocalDeskPalette.current
    com.deskone.motion.DeskPage(section to detail, { it.first.ordinal * 2 + if (it.second == null) 0 else 1 }) { (section, detail) ->
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().height(56.dp).padding(start = 12.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                if (detail != null) { DeskIconButton(Icons.Rounded.KeyboardArrowLeft, "返回", { onDetail(null) }); Spacer(Modifier.width(4.dp)) } else Spacer(Modifier.width(12.dp))
                Text(
                    text = when (detail) { null -> section.label; is SettingsDetail.Agent -> detail.backend.label; SettingsDetail.Runtime -> "运行引擎"; SettingsDetail.Providers -> "服务商" },
                    color = palette.textPrimary, fontSize = DeskType.title, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f),
                )
                if (onDismiss != null) DeskIconButton(Icons.Rounded.Close, "关闭设置", onDismiss)
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (detail) {
                    is SettingsDetail.Agent -> AgentSettingsSection(graph, onlyBackend = detail.backend.wire)
                    SettingsDetail.Runtime -> RuntimeSettingsSection(graph)
                    SettingsDetail.Providers -> ProviderSettingsSection(graph)
                    null -> when (section) {
                        SettingsSection.GENERAL -> GeneralSettingsSection(graph)
                        SettingsSection.MODELS -> ModelsOverviewSection(graph, onDetail)
                        SettingsSection.ABOUT -> AboutSettingsSection(onDiagnostics = { onDetail(SettingsDetail.Runtime) })
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsPage(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, top = 4.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(4.dp), content = content)
}

@Composable
private fun CheckMark(selected: Boolean) {
    Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
        if (selected) Icon(Icons.Rounded.Check, contentDescription = "已选", tint = LocalDeskPalette.current.accent, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun ChevronMark() { Icon(Icons.Rounded.KeyboardArrowRight, contentDescription = null, tint = LocalDeskPalette.current.textMuted, modifier = Modifier.size(18.dp)) }

@Composable
private fun GeneralSettingsSection(graph: AppGraph) {
    val theme by graph.settings.themeLight.collectAsState()
    SettingsPage {
        SettingsGroupTitle("外观")
        SettingsCard {
            listOf<Pair<String, Boolean?>>("跟随系统" to null, "深色" to false, "浅色" to true).forEachIndexed { index, (label, value) ->
                if (index > 0) SettingsCardDivider()
                SettingsRow(title = label, onClick = { graph.settings.setThemeLight(value) }, trailing = { CheckMark(theme == value) })
            }
        }
        Text("权限模式跟着当前 Agent 走，在输入框左下角切换。", color = LocalDeskPalette.current.textMuted, fontSize = DeskType.caption, modifier = Modifier.padding(start = 16.dp, top = 8.dp))
    }
}

@Composable
private fun ModelsOverviewSection(graph: AppGraph, onDetail: (SettingsDetail?) -> Unit) {
    SettingsPage {
        SettingsGroupTitle("服务商", Modifier.padding(top = 12.dp))
        SettingsCard {
            SettingsRow(
                title = "服务商管理",
                subtitle = "添加、编辑 API 服务商并绑定到 Agent",
                onClick = { graph.shell.openProviders() },
                trailing = { ChevronMark() },
            )
        }
        AgentRows(graph)
        ToolchainRows(graph)
    }
}

@Composable
private fun RuntimeSettingsSection(graph: AppGraph) {
    val palette = LocalDeskPalette.current
    val status by graph.settings.engineStatus.collectAsState()
    val progress by graph.settings.installProgress.collectAsState()
    val memory by graph.settings.memoryStatus.collectAsState()
    val message by graph.settings.statusMessage.collectAsState()
    val logs = remember(status.phase, status.error, status.recentLogs) { graph.settings.recentLogs(200).ifEmpty { status.recentLogs } }
    SettingsPage {
        SettingsGroupTitle("Agent 主机")
        SettingsCard {
            SettingsRow(
                title = if (status.failureTitle != null) status.failureTitle!! else "状态",
                subtitle = phaseLabel(status.phase) + (status.failureReason?.let { " · $it" } ?: ""),
                trailing = {
                    SettingsChoice(if (status.running) "运行中" else "重试", status.running, { if (status.running) graph.settings.stopRuntime() else graph.settings.startRuntime() })
                },
            )
            if (!status.runtimeBundled) {
                SettingsCardBody {
                    Text("运行时没起来：构建缺资源", color = palette.textPrimary, fontSize = DeskType.body, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text("在 x86_64 Linux 上运行 runtime/build-runtime.sh arm64-v8a，生成 runtime/out/arm64-v8a 后重新打包。", color = palette.textMuted, fontSize = DeskType.caption, lineHeight = 18.sp)
                }
            }
            progress?.let { value ->
                SettingsCardBody {
                    Text("正在解包运行环境", color = palette.textSecondary, fontSize = DeskType.detail)
                    Spacer(Modifier.height(8.dp))
                    Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(99.dp)).background(palette.high)) {
                        Box(Modifier.fillMaxWidth(value.coerceIn(0f, 1f)).height(6.dp).background(palette.accent))
                    }
                }
            }
            SettingsCardDivider()
            SettingsRow(title = "版本", subtitle = listOfNotNull(
                status.bundledVersion?.let { "运行时 $it" }, status.agentHostVersion?.let { "agent-host $it" }, status.nodeVersion?.let { "Node $it" },
            ).joinToString(" · ").ifBlank { "未知" })
            SettingsCardDivider()
            SettingsRow(title = "连接", subtitle = if (status.ready) status.baseUrl ?: "已连接" else "等待 Agent 主机")
            SettingsCardDivider()
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SettingsChoice("安装", false, { graph.settings.installRuntime() }, Modifier.weight(1f))
                SettingsChoice("停止", false, { graph.settings.stopRuntime() }, Modifier.weight(1f))
                SettingsChoice("重置", false, { graph.settings.resetRuntime(emptySet()) }, Modifier.weight(1f))
            }
        }
        SettingsGroupTitle("设备内存", Modifier.padding(top = 12.dp))
        SettingsCard {
            SettingsCardBody {
                Text("已用 ${formatGb(memory.usedBytes)} / ${formatGb(memory.totalBytes)} GB，DeskOne 占用 ${formatMb(memory.appPidBytes)} MB", color = palette.textSecondary, fontSize = DeskType.detail)
                Spacer(Modifier.height(8.dp))
                Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(99.dp)).background(palette.high)) {
                    Box(Modifier.fillMaxWidth(memory.usedFraction).height(6.dp).background(if (memory.usedFraction > 0.86f) palette.danger else palette.cdp))
                }
            }
        }
        SettingsGroupTitle("最后 20 行日志", Modifier.padding(top = 12.dp))
        SettingsCard {
            SettingsCardBody {
                if (logs.isEmpty()) Text("暂无日志", color = palette.textMuted, fontSize = DeskType.detail)
                else Column(Modifier.fillMaxWidth().heightIn(max = 260.dp).verticalScroll(rememberScrollState())) {
                    logs.takeLast(20).forEach { line -> Text(line, color = palette.textSecondary, fontSize = DeskType.caption, fontFamily = MonoFamily, lineHeight = 18.sp) }
                }
            }
        }
        message?.let { Text(it, color = palette.textMuted, fontSize = DeskType.caption, modifier = Modifier.padding(start = 16.dp, top = 8.dp)) }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun AboutSettingsSection(onDiagnostics: () -> Unit) {
    val palette = LocalDeskPalette.current
    val uriHandler = LocalUriHandler.current
    SettingsPage {
        SettingsGroupTitle("DeskOne")
        SettingsCard {
            SettingsRow(title = "版本", trailing = { Text(BuildConfig.VERSION_NAME, color = palette.textMuted, fontSize = DeskType.detail) })
            SettingsCardDivider()
            SettingsRow(title = "诊断", subtitle = "Agent 主机状态、版本、日志与大小统计", onClick = onDiagnostics, trailing = { ChevronMark() })
        }
        SettingsGroupTitle("开源与许可", Modifier.padding(top = 12.dp))
        SettingsCard {
            SettingsCardBody { Text("DeskOne 基于 ccch1mneyyy/dsh-go 二次开发，不是官方应用，也不使用它的 Logo、吉祥物和美术资产。", color = palette.textSecondary, fontSize = DeskType.body, lineHeight = 22.sp) }
            SettingsCardDivider()
            SettingsRow(title = "上游仓库", subtitle = "github.com/ccch1mneyyy/dsh-go", onClick = { uriHandler.openUri("https://github.com/ccch1mneyyy/dsh-go") }, trailing = { ChevronMark() })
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
