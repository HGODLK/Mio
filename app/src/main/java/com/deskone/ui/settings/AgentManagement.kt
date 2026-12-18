package com.deskone.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deskone.AppGraph
import com.deskone.core.model.AgentBackend
import com.deskone.dsh.AgentBackendInfo
import com.deskone.state.ToolchainCatalog
import com.deskone.state.ToolchainPhase
import com.deskone.state.ToolchainStatus
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import com.deskone.theme.MonoFamily
import java.util.Locale

/** 四个 Agent 的固定列表：状态、版本、登录与行内操作；进度来自 host 的 install-progress 推送。 */
@Composable
internal fun AgentRows(graph: AppGraph) {
    val palette = LocalDeskPalette.current
    val snapshot by graph.agent.snapshot.collectAsState()
    val installing by graph.agent.installProgress.collectAsState()
    val busy by graph.agent.busy.collectAsState()
    val engine by graph.engine.status.collectAsState()
    val current by graph.settings.agentBackend.collectAsState()
    // 首次进入就主动拉一次，之后由推送与 install 完成后的刷新驱动。
    androidx.compose.runtime.LaunchedEffect(engine.ready) { if (engine.ready) graph.agent.refreshBackends() }

    SettingsGroupTitle("Agent")
    SettingsCard {
        AgentBackend.entries.filter { it != AgentBackend.NONE }.forEachIndexed { index, backend ->
            if (index > 0) SettingsCardDivider()
            val info = snapshot.backends.firstOrNull { it.id == backend.wire }
            val progress = installing[backend.wire]
            val working = backend.wire in busy || progress != null
            SettingsCardBody {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(backend.label, color = palette.textPrimary, fontSize = DeskType.body, fontWeight = FontWeight.SemiBold)
                    if (current == backend) {
                        Spacer(Modifier.width(8.dp))
                        Text("上次使用", color = palette.accent, fontSize = DeskType.caption)
                    }
                    Spacer(Modifier.weight(1f))
                    Text(agentStatus(info, progress != null, engine.ready), color = if (info?.installed == true && !working) palette.cdp else palette.textMuted, fontSize = DeskType.caption, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (info?.installed == true && info.installVersion != null) {
                    Text("适配版本 ${info.installVersion}", color = palette.textMuted, fontSize = DeskType.caption)
                }
                info?.hint?.takeIf { it.isNotBlank() && info.installed != true }?.let {
                    Text(it, color = palette.textMuted, fontSize = DeskType.caption, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (progress != null) {
                    Spacer(Modifier.height(6.dp))
                    Text("下载：${progress.stage}${progress.text?.let { " · $it" } ?: ""}", color = palette.accent, fontSize = DeskType.caption, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(5.dp))
                    Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(99.dp)).background(palette.high)) {
                        val fraction = when (progress.stage) { "complete" -> 1f; "starting" -> 0.12f; "retrying" -> 0.45f; "output" -> 0.65f; else -> 0.25f }
                        Box(Modifier.fillMaxWidth(fraction).height(4.dp).background(if (progress.stage == "failed") palette.danger else palette.accent))
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    val installed = info?.installed == true
                    SettingsChoice(if (installed) "重装适配版" else "下载", false, { graph.agent.installBackend(backend.wire) }, Modifier.weight(1f), enabled = engine.ready && !working)
                    if (backend == AgentBackend.DSH) {
                        SettingsChoice("服务商", false, { graph.shell.openProviders() }, Modifier.weight(1f), enabled = engine.ready && !working)
                    } else {
                        SettingsChoice("登录", false, { graph.agent.loginBackend(backend.wire) }, Modifier.weight(1f), enabled = installed && !working)
                    }
                    // 上游只有 acp:pi 支持 auth/logout；这四个 Agent 显示为不可用以避免假装退出成功。
                    if (installed && info?.authOk == true) {
                        SettingsChoice("登出", false, {}, Modifier.weight(1f), enabled = false)
                    }
                }
            }
        }
    }
    Text("DSH 以 npm 的 @deepseek-ai/dsh 最新版下载，再以 dsh --profile acp 运行；主机不提供 DSH 账号登录，使用服务商绑定 API Key。", color = palette.textMuted, fontSize = DeskType.caption, lineHeight = 18.sp, modifier = Modifier.padding(start = 16.dp, top = 8.dp, end = 12.dp))
}

private fun agentStatus(info: AgentBackendInfo?, installing: Boolean, ready: Boolean): String = when {
    installing -> "安装中"
    info == null -> if (ready) "主机未报告" else "等待运行时"
    !info.installed -> "未安装" + (info.installVersion?.let { " · $it" } ?: "")
    info.authOk -> "已安装 ${info.version.orEmpty()} · 已登录".trim()
    info.authMissing -> "已安装 ${info.version.orEmpty()} · 未登录".trim()
    else -> "已安装 ${info.version.orEmpty()} · 登录 ${info.auth ?: info.oauth ?: "未知"}".trim()
}

/** 按需工具链：列表来自 ToolchainCatalog，占用空间由 guest 内 dpkg 的 Installed-Size 相加。 */
@Composable
internal fun ToolchainRows(graph: AppGraph) {
    val palette = LocalDeskPalette.current
    val statuses by graph.toolchains.statuses.collectAsState()
    androidx.compose.runtime.LaunchedEffect(Unit) { graph.toolchains.refresh() }
    SettingsGroupTitle("按需工具链", Modifier.padding(top = 12.dp))
    SettingsCard {
        ToolchainCatalog.all.forEachIndexed { index, spec ->
            if (index > 0) SettingsCardDivider()
            val status = statuses[spec.id] ?: ToolchainStatus()
            val working = status.phase == ToolchainPhase.INSTALLING || status.phase == ToolchainPhase.REMOVING
            SettingsCardBody {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(spec.title, color = palette.textPrimary, fontSize = DeskType.body, fontWeight = FontWeight.SemiBold)
                        Text(spec.description, color = palette.textMuted, fontSize = DeskType.caption)
                    }
                    Text(toolchainStatus(status), color = if (status.phase == ToolchainPhase.ERROR) palette.danger else palette.textSecondary, fontSize = DeskType.caption)
                }
                if (status.phase == ToolchainPhase.INSTALLING || status.phase == ToolchainPhase.REMOVING) {
                    status.progress?.let { progress ->
                        Spacer(Modifier.height(6.dp))
                        Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(99.dp)).background(palette.high)) {
                            Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).height(4.dp).background(palette.accent))
                        }
                    }
                    status.message?.let { Text(it, color = palette.textMuted, fontSize = DeskType.caption, fontFamily = MonoFamily, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
                status.message?.takeIf { status.phase == ToolchainPhase.ERROR }?.let {
                    Text(it, color = palette.danger, fontSize = DeskType.caption, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    if (status.phase == ToolchainPhase.INSTALLED) {
                        SettingsChoice("卸载", false, { graph.toolchains.uninstall(spec.id) }, Modifier.weight(1f), enabled = !working)
                    } else {
                        SettingsChoice(if (working) "安装中…" else "下载", false, { graph.toolchains.install(spec.id) }, Modifier.weight(1f), enabled = !working)
                    }
                    SettingsChoice("重新检测", false, { graph.toolchains.refresh() }, Modifier.weight(1f), enabled = !working)
                }
            }
        }
    }
    Text("工具链装在运行环境里，可从本页卸载；命令直接经 PRoot 进入 rootfs 执行 apt-get，不经过 agent-host，也不改终端超时。", color = palette.textMuted, fontSize = DeskType.caption, lineHeight = 18.sp, modifier = Modifier.padding(start = 16.dp, top = 8.dp, end = 12.dp))
}

private fun toolchainStatus(status: ToolchainStatus): String = when (status.phase) {
    ToolchainPhase.INSTALLED -> "已安装 · ${formatSize(status.usedBytes)}"
    ToolchainPhase.INSTALLING -> "安装中" + (status.progress?.let { " ${(it * 100).toInt()}%" } ?: "")
    ToolchainPhase.REMOVING -> "正在卸载"
    ToolchainPhase.NOT_INSTALLED -> "未安装"
    ToolchainPhase.ERROR -> "失败"
    ToolchainPhase.UNKNOWN -> "检测中"
}

private fun formatSize(bytes: Long): String = if (bytes <= 0) "占用未知" else String.format(Locale.US, "%.1f MB", bytes / 1024.0 / 1024.0)
