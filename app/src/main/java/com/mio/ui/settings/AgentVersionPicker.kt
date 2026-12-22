package com.mio.ui.settings

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.dp
import com.mio.AppGraph
import com.mio.core.model.AgentBackend
import com.mio.dsh.AgentBackendInfo
import com.mio.ui.chat.*
import com.mio.ui.components.*
import kotlinx.coroutines.launch

internal fun cliVersion(value: String?) = value?.let { Regex("""\d+\.\d+\.\d+(?:-[\w.-]+)?""").find(it)?.value }

@Composable
internal fun AgentVersionPicker(graph: AppGraph, backend: AgentBackend, info: AgentBackendInfo?, label: String, enabled: Boolean) {
    val current = cliVersion(info?.version)
    val recommended = cliVersion(info?.installVersion)
    var anchor by remember { mutableStateOf(Rect.Zero) }
    var visible by remember { mutableStateOf(false) }
    var versions by remember(backend) { mutableStateOf(emptyList<String>()) }
    var pending by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    val active by graph.settings.agentBackend.collectAsState()
    val scope = rememberCoroutineScope()
    fun check() {
        if (checking) return
        checking = true
        scope.launch {
            try {
                versions = graph.agent.availableVersions(backend.wire)
                error = false
            } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
            catch (_: Exception) { error = true }
            finally { checking = false }
        }
    }
    SettingsChoice(label = label, selected = false, onClick = {
        visible = true
        if (versions.isEmpty()) check()
    }, modifier = Modifier.fillMaxWidth().then(BoundsReporter { anchor = it }), enabled = enabled)
    AnchoredPopup(visible, { visible = false }, anchor, Modifier.width(250.dp)) {
        PopupCard(animateSize = false) {
            PopupHeading(backend.label + if (backend.wire == "claude") " SDK" else "")
            AnimatedContent(versions, transitionSpec = {
                menuTransition(if (targetState.size >= initialState.size) 1 else -1)
            }, label = "版本列表") { shown ->
                Column {
                    val choices = (listOfNotNull(current, recommended) + shown).distinct()
                    if (choices.isEmpty()) PopupOption("安装推荐版", null, false) {
                        visible = false
                        graph.agent.installBackend(backend.wire)
                    }
                    choices.forEach { version ->
                        val hints = listOfNotNull(
                            "当前".takeIf { version == current },
                            "推荐".takeIf { version == recommended },
                            "最新".takeIf { version == shown.firstOrNull() },
                            "未验证".takeIf { version != recommended },
                        )
                        PopupOption(version, hints.joinToString(" · "), version == (current ?: recommended), enabled = shown == versions) {
                            visible = false
                            if (version == recommended) graph.agent.installBackend(backend.wire, version)
                            else pending = version
                        }
                    }
                }
            }
            PopupOption(if (checking) "正在检查更新…" else if (error) "检查失败，点击重试" else "检查更新",
                null, false, enabled = !checking) { check() }
            if (info?.installed == true) PopupOption("卸载", if (backend == active) "正在使用，请先切换到其他 Agent" else null,
                false, enabled = backend != active) {
                visible = false
                removing = true
            }
        }
    }
    if (removing) GlassPrompt(onDismissRequest = { removing = false },
        title = { Text("卸载 ${backend.label}？") },
        text = { Text("只删除程序，登录信息和对话记录会保留，之后可以重新下载。") },
        dismissButton = { close -> androidx.compose.material3.TextButton(close) { Text("取消") } },
        confirmButton = { close -> androidx.compose.material3.TextButton({
            close()
            graph.agent.uninstallBackend(backend.wire)
        }) { Text("卸载") } })
    pending?.let { version ->
        GlassPrompt(onDismissRequest = { pending = null },
            title = { Text("安装 ${backend.label} $version？") },
            text = { Text("此版本未经 Mio 验证，部分功能可能不可用。可在版本菜单中切回推荐版。") },
            dismissButton = { close -> androidx.compose.material3.TextButton(close) { Text("取消") } },
            confirmButton = { close -> androidx.compose.material3.TextButton({
                close()
                graph.agent.installBackend(backend.wire, version)
            }) { Text("继续安装") } })
    }
}
