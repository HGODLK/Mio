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
import com.deskone.AppGraph
import com.deskone.dsh.AgentBackendInfo
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import com.deskone.theme.MonoFamily

/**
 * 一个外部 Agent 的详情：安装、登录、API Key 与模型渠道。
 * [onlyBackend] 为 null 时列出全部（旧入口），否则只看这一个 Agent。
 */
@Composable
fun AgentSettingsSection(graph: AppGraph, onlyBackend: String? = null) {
    val palette = LocalDeskPalette.current
    val rawSnapshot by graph.agent.snapshot.collectAsState()
    val snapshot = rawSnapshot.copy(backends = rawSnapshot.backends.filter { onlyBackend == null || it.id == onlyBackend })
    val progress by graph.agent.installProgress.collectAsState()
    val busy by graph.agent.busy.collectAsState()
    val notice by graph.agent.notice.collectAsState()
    val authView by graph.agent.authView.collectAsState()
    val apiKeys by graph.agent.apiKeys.collectAsState()
    val channels by graph.agent.channels.collectAsState()
    val channelTest by graph.agent.channelTest.collectAsState()

    var selected by remember(onlyBackend) { mutableStateOf(onlyBackend) }
    var loginCode by remember { mutableStateOf("") }
    var keyName by remember { mutableStateOf("") }
    var keyValue by remember { mutableStateOf("") }
    var keyBaseUrl by remember { mutableStateOf("") }
    var keyModel by remember { mutableStateOf("") }
    var channelName by remember { mutableStateOf("") }
    var channelProtocol by remember { mutableStateOf("openai") }
    var channelEndpoint by remember { mutableStateOf("") }
    var channelModels by remember { mutableStateOf("") }
    var channelKey by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        graph.agent.refreshBackends()
        graph.agent.refreshChannels()
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        SettingsGroupTitle(if (onlyBackend == null) "外部 Agent" else "状态")
        SettingsCard {
            if (snapshot.backends.isEmpty()) {
                SettingsCardBody {
                    Text(
                        "DSH 引擎就绪后，这里列出 Host 上检测到的 Claude Code、Codex 与 Antigravity。",
                        color = palette.textMuted,
                        fontSize = DeskType.caption,
                    )
                }
            }
            snapshot.backends.forEachIndexed { index, info ->
                if (index > 0) SettingsCardDivider()
                SettingsCardBody {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(info.label, color = palette.textPrimary, fontSize = DeskType.body, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.weight(1f))
                        Text(backendStatus(info), color = if (info.installed && !info.authMissing) palette.accent else palette.textMuted, fontSize = DeskType.caption)
                    }
                    info.hint?.takeIf { it.isNotBlank() }?.let {
                        Text(it, color = palette.textMuted, fontSize = DeskType.caption)
                    }
                    progress[info.id]?.let { stage ->
                        Text(
                            "安装：${stage.stage}${stage.text?.let { " · $it" } ?: ""}",
                            color = palette.accent,
                            fontSize = DeskType.caption,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        if (!info.installed) {
                            SettingsChoice(
                                "安装",
                                false,
                                { graph.agent.installBackend(info.id) },
                                Modifier.weight(1f),
                            )
                        }
                        SettingsChoice(
                            "登录",
                            false,
                            {
                                selected = info.id
                                graph.agent.refreshAuth(info.id)
                                graph.agent.loginBackend(info.id)
                            },
                            Modifier.weight(1f),
                        )
                        SettingsChoice(
                            "密钥",
                            selected == info.id,
                            {
                                selected = info.id
                                graph.agent.refreshApiKeys(info.id)
                            },
                            Modifier.weight(1f),
                        )
                    }
                    if (busy.contains(info.id)) {
                        Text("处理中…", color = palette.textMuted, fontSize = DeskType.caption)
                    }
                }
            }
        }

        val view = authView
        if (view != null && (selected == null || selected == view.backend)) {
            SettingsGroupTitle("登录状态")
            SettingsCard {
                SettingsCardBody {
                    val summary = listOfNotNull(
                        view.state?.let { "状态 $it" },
                        view.method.takeIf { it.isNotBlank() }?.let { "方式 $it" },
                        view.auth?.let { "登录 $it" },
                        view.provider?.let { "服务 $it" },
                    ).joinToString(" · ")
                    Text(view.backend, color = palette.textPrimary, fontSize = DeskType.body, fontWeight = FontWeight.SemiBold)
                    if (summary.isNotBlank()) Text(summary, color = palette.textSecondary, fontSize = DeskType.caption)
                    view.message?.takeIf { it.isNotBlank() }?.let { Text(it, color = palette.textSecondary, fontSize = DeskType.caption) }
                    view.url?.takeIf { it.isNotBlank() }?.let {
                        Text(it, color = palette.accent, fontSize = DeskType.caption, fontFamily = MonoFamily)
                    }
                    view.code?.takeIf { it.isNotBlank() }?.let {
                        Text("验证码：$it", color = palette.accent, fontSize = DeskType.detail, fontFamily = MonoFamily)
                    }
                    view.error?.takeIf { it.isNotBlank() }?.let { Text(it, color = palette.high, fontSize = DeskType.caption) }
                    view.tail.lastOrNull()?.takeIf { it.isNotBlank() }?.let {
                        Text(it, color = palette.textMuted, fontSize = DeskType.caption, fontFamily = MonoFamily)
                    }
                    if (view.loginId != null && (view.input != null || view.prompt != null)) {
                        Spacer(Modifier.height(8.dp))
                        SettingsField(
                            label = view.prompt?.message?.takeIf { it.isNotBlank() } ?: "登录码",
                            value = loginCode,
                            onValueChange = { loginCode = it },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            SettingsChoice("提交登录码", true, {
                                view.loginId?.let { graph.agent.submitLoginCode(view.backend, it, loginCode) }
                            }, Modifier.weight(1f))
                            SettingsChoice("取消登录", false, {
                                view.loginId?.let { graph.agent.cancelLogin(view.backend, it) }
                            }, Modifier.weight(1f))
                        }
                    }
                }
            }
        }

        if (snapshot.backends.isNotEmpty()) {
            SettingsGroupTitle("API Key")
            SettingsCard {
                SettingsCardBody {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        snapshot.backends.forEach { info ->
                            SettingsChoice(info.label, selected == info.id, {
                                selected = info.id
                                graph.agent.refreshApiKeys(info.id)
                            }, Modifier.weight(1f))
                        }
                    }
                }
                val backend = selected ?: snapshot.backends.first().id
                val keys = apiKeys[backend]
                if (keys != null) {
                    SettingsCardDivider()
                    SettingsCardBody {
                        keys.keys.forEach { key ->
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        key.name + (if (key.id == keys.active) " · 使用中" else ""),
                                        color = palette.textPrimary,
                                        fontSize = DeskType.detail,
                                    )
                                    val detail = listOfNotNull(
                                        key.keyTail?.let { "…$it" },
                                        key.baseUrl,
                                        key.model,
                                    ).joinToString(" · ")
                                    if (detail.isNotBlank()) {
                                        Text(detail, color = palette.textMuted, fontSize = DeskType.caption, fontFamily = MonoFamily)
                                    }
                                }
                                SettingsChoice("使用", key.id == keys.active, { graph.agent.useApiKey(backend, key.id) })
                                Spacer(Modifier.width(6.dp))
                                SettingsChoice("移除", false, { graph.agent.removeApiKey(backend, key.id) })
                            }
                            Spacer(Modifier.height(6.dp))
                        }
                        if (keys.keys.isNotEmpty()) {
                            SettingsChoice("改回账号登录", keys.active == null, { graph.agent.useApiKey(backend, null) })
                            Spacer(Modifier.height(8.dp))
                        }
                        SettingsField(
                            label = "名称",
                            value = keyName,
                            onValueChange = { keyName = it },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(6.dp))
                        SettingsField(
                            label = "API Key",
                            value = keyValue,
                            onValueChange = { keyValue = it },
                            modifier = Modifier.fillMaxWidth(),
                            password = true,
                        )
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SettingsField(
                                label = "Base URL（可选）",
                                value = keyBaseUrl,
                                onValueChange = { keyBaseUrl = it },
                                modifier = Modifier.weight(1f),
                                mono = true,
                            )
                            SettingsField(
                                label = "模型（可选）",
                                value = keyModel,
                                onValueChange = { keyModel = it },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        SettingsChoice("保存到 Host", true, {
                            graph.agent.saveApiKey(
                                backend = backend,
                                name = keyName,
                                key = keyValue,
                                baseUrl = keyBaseUrl.takeIf { it.isNotBlank() },
                                model = keyModel.takeIf { it.isNotBlank() },
                            )
                            keyValue = ""
                        }, Modifier.fillMaxWidth())
                    }
                }
            }
        }

        SettingsGroupTitle("模型渠道")
        SettingsCard {
            SettingsCardBody {
                if (channels.channels.isEmpty()) {
                    Text("还没有模型渠道。填一条地址和 Key，可以交给 Claude Code、Codex 与 Antigravity 共用。", color = palette.textMuted, fontSize = DeskType.caption)
                }
                channels.channels.forEach { channel ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.weight(1f)) {
                            Text(channel.name, color = palette.textPrimary, fontSize = DeskType.detail)
                            val detail = listOfNotNull(
                                channel.endpoints.entries.joinToString(", ") { "${it.key}: ${it.value}" }.takeIf { it.isNotBlank() },
                                channel.models.takeIf { it.isNotEmpty() }?.joinToString(", "),
                                channel.keyTail?.let { "…$it" },
                                channel.uses.takeIf { it.isNotEmpty() }?.joinToString(",")?.let { "用于 $it" },
                            ).joinToString(" · ")
                            if (detail.isNotBlank()) {
                                Text(detail, color = palette.textMuted, fontSize = DeskType.caption, fontFamily = MonoFamily)
                            }
                        }
                        SettingsChoice("测试", false, { graph.agent.testChannel(channel.id) })
                        Spacer(Modifier.width(6.dp))
                        SettingsChoice("移除", false, { graph.agent.removeChannel(channel.id) })
                    }
                    Spacer(Modifier.height(6.dp))
                }
                channelTest?.let { result ->
                    val line = if (result.ok) {
                        "可用" + (result.modelCount?.let { " · $it 个模型" } ?: "") + (result.latencyMs?.let { " · ${it}ms" } ?: "")
                    } else {
                        "不可用：${result.error ?: result.hint ?: "未知原因"}"
                    }
                    Text(line, color = if (result.ok) palette.accent else palette.high, fontSize = DeskType.caption)
                    Spacer(Modifier.height(6.dp))
                }
                val backend = selected ?: snapshot.backends.firstOrNull { it.installed }?.id
                SettingsField(
                    label = "渠道名称",
                    value = channelName,
                    onValueChange = { channelName = it },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    listOf("openai", "anthropic", "responses", "gemini").forEach { protocol ->
                        SettingsChoice(protocol, channelProtocol == protocol, { channelProtocol = protocol }, Modifier.weight(1f))
                    }
                }
                Spacer(Modifier.height(6.dp))
                SettingsField(
                    label = "地址",
                    value = channelEndpoint,
                    onValueChange = { channelEndpoint = it },
                    modifier = Modifier.fillMaxWidth(),
                    mono = true,
                )
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SettingsField(
                        label = "模型（逗号分隔）",
                        value = channelModels,
                        onValueChange = { channelModels = it },
                        modifier = Modifier.weight(1f),
                    )
                    SettingsField(
                        label = "API Key（可选）",
                        value = channelKey,
                        onValueChange = { channelKey = it },
                        modifier = Modifier.weight(1f),
                        password = true,
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    SettingsChoice("保存渠道", true, {
                        graph.agent.saveChannel(null, channelName, channelProtocol, channelEndpoint, channelKey, channelModels)
                        channelKey = ""
                    }, Modifier.weight(1f))
                    SettingsChoice("交给当前后端", false, {
                        val latest = channels.channels.lastOrNull()
                        if (latest != null && backend != null) graph.agent.useChannel(latest.id, backend, true)
                    }, Modifier.weight(1f))
                }
            }
        }

        notice?.let { message ->
            Text(message, color = palette.textMuted, fontSize = DeskType.caption, modifier = Modifier.padding(start = 16.dp, top = 8.dp))
        }
        Spacer(Modifier.height(8.dp))
    }
}

private fun backendStatus(info: AgentBackendInfo): String = when {
    !info.installed -> "未安装" + (info.installVersion?.let { " · 可装 $it" } ?: "")
    info.authMissing -> "未登录"
    info.authOk -> "已就绪" + (info.version?.let { " · $it" } ?: "")
    else -> "已安装" + (info.version?.let { " · $it" } ?: "")
}
