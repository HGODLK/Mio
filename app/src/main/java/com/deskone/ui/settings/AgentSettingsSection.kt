package com.deskone.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deskone.AppGraph
import com.deskone.core.model.AgentBackend
import com.deskone.dsh.AgentBackendInfo
import com.deskone.state.ModelSourceCatalog
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import com.deskone.theme.MonoFamily

/** 单个 Agent 的详情：主机检测到的状态、下载/重装适配版、手动登录与登录状态。 */
@Composable
fun AgentSettingsSection(graph: AppGraph, onlyBackend: String? = null) {
    val palette = LocalDeskPalette.current
    val rawSnapshot by graph.agent.snapshot.collectAsState()
    val snapshot = rawSnapshot.backends.filter { onlyBackend == null || it.id == onlyBackend }
    val progress by graph.agent.installProgress.collectAsState()
    val busy by graph.agent.busy.collectAsState()
    val notice by graph.agent.notice.collectAsState()
    val authView by graph.agent.authView.collectAsState()
    val engine by graph.engine.status.collectAsState()
    LaunchedEffect(onlyBackend) { graph.agent.refreshBackends() }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SettingsGroupTitle("安装与登录")
        SettingsCard {
            if (snapshot.isEmpty()) {
                SettingsCardBody {
                    Text(if (engine.ready) "主机未报告这一项" else "Agent 主机就绪后，这里显示检测到的安装、版本和登录状态。", color = palette.textMuted, fontSize = DeskType.caption)
                }
            }
            snapshot.forEachIndexed { index, info ->
                if (index > 0) SettingsCardDivider()
                SettingsCardBody {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(info.label, color = palette.textPrimary, fontSize = DeskType.body, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.weight(1f))
                        Text(backendStatus(info), color = if (info.installed && !info.authMissing) palette.accent else palette.textMuted, fontSize = DeskType.caption)
                    }
                    info.hint?.takeIf { it.isNotBlank() }?.let { Text(it, color = palette.textMuted, fontSize = DeskType.caption) }
                    progress[info.id]?.let { stage ->
                        Text("下载：${stage.stage}${stage.text?.let { " · $it" } ?: ""}", color = palette.accent, fontSize = DeskType.caption)
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        if (!info.installed) {
                            SettingsChoice("下载", false, { graph.agent.installBackend(info.id) }, Modifier.weight(1f), enabled = !busy.contains(info.id))
                        } else {
                            SettingsChoice("重装适配版", false, { graph.agent.installBackend(info.id) }, Modifier.weight(1f), enabled = !busy.contains(info.id))
                        }
                        if (info.id == AgentBackend.DSH.wire) {
                            SettingsChoice("服务商", false, {
                                graph.settings.selectAgentBackend(AgentBackend.DSH)
                            }, Modifier.weight(1f), enabled = info.installed)
                        } else {
                            SettingsChoice("登录", false, {
                                graph.agent.loginBackend(info.id)
                            }, Modifier.weight(1f), enabled = info.installed && !busy.contains(info.id))
                        }
                    }
                    if (busy.contains(info.id)) Text("处理中…", color = palette.textMuted, fontSize = DeskType.caption)
                }
            }
        }
        val backend = AgentBackend.entries.firstOrNull { it.wire == onlyBackend }
        if (backend != null && ModelSourceCatalog.supportsSource(backend)) {
            SettingsGroupTitle("模型来源", Modifier.padding(top = 12.dp))
            SettingsCard {
                SettingsCardBody { ModelSourceSection(graph, backend) }
            }
        }
        if (onlyBackend == AgentBackend.DSH.wire) {
            Text("DSH 以普通 ACP Agent（dsh --profile acp）运行，没有内置账号登录；在编辑页的“服务商管理”里添加并绑定 API Key。", color = palette.textMuted, fontSize = DeskType.caption, lineHeight = 18.sp, modifier = Modifier.padding(start = 16.dp, top = 8.dp))
        }
        notice?.let { message -> Text(message, color = palette.textMuted, fontSize = DeskType.caption, modifier = Modifier.padding(start = 16.dp, top = 8.dp)) }
    }
}

private fun backendStatus(info: AgentBackendInfo): String = when {
    !info.installed -> "未安装" + (info.installVersion?.let { " · 可装 $it" } ?: "")
    info.authMissing -> "已安装" + (info.version?.let { " $it" } ?: "") + " · 未登录"
    info.authOk -> "已安装 ${info.version.orEmpty()} · 已登录"
    else -> "已安装 ${info.version.orEmpty()} · ${info.auth ?: info.oauth ?: "登录状态未知"}"
}
