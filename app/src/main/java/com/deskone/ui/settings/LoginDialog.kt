package com.deskone.ui.settings

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.deskone.AppGraph
import com.deskone.core.model.AgentBackend
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import com.deskone.theme.MonoFamily
import kotlinx.coroutines.launch

/**
 * 手动登录弹窗。网页一律交给系统浏览器（Intent.ACTION_VIEW）；Codex 显示设备码并自动轮询，
 * Claude Code / Antigravity 打开链接后把网页上的授权码粘贴回来提交。
 */
@Composable
internal fun LoginDialog(graph: AppGraph) {
    val view by graph.agent.authView.collectAsState()
    val current = view ?: return
    val palette = LocalDeskPalette.current
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val busyBackends by graph.agent.busy.collectAsState()
    val busy = current.backend in busyBackends
    val backend = AgentBackend.fromWire(current.backend).takeIf { it != AgentBackend.NONE }?.label ?: current.backend
    var code by remember(current.loginId, current.backend) { mutableStateOf("") }
    var localStatus by remember(current.loginId) { mutableStateOf<String?>(null) }
    val state = current.state
    val terminal = state in setOf("completed", "failed", "timed-out", "cancelled", "error") || !current.error.isNullOrBlank()
    val isCodex = current.backend == "codex"
    val progress = remember(current.backend) { Animatable(0f) }
    val scope = rememberCoroutineScope()
    var closing by remember { mutableStateOf(false) }
    LaunchedEffect(progress) { progress.animateTo(1f, com.deskone.motion.deskTween(220)) }
    val requestClose: () -> Unit = {
        if (!closing && !busy) {
            closing = true
            scope.launch {
                progress.animateTo(0f, com.deskone.motion.deskTween(150))
                graph.agent.dismissAuth()
            }
        }
    }
    val canSubmitCode = !isCodex && current.loginId != null && (current.input == "code" || state == "waiting") && current.url != null
    fun openBrowser() {
        val url = current.url?.takeIf { it.isNotBlank() } ?: return
        val uri = Uri.parse(url.trim())
        if (uri.scheme != "https" || uri.host.isNullOrBlank() || uri.userInfo != null) {
            localStatus = "登录链接无效，请取消后重试"
            return
        }
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { localStatus = "无法打开系统浏览器，请复制链接后手动打开" }
    }
    LaunchedEffect(current.backend, current.loginId, current.url, terminal) {
        if (!terminal && graph.agent.claimLoginLink(current)) openBrowser()
    }

    Dialog(onDismissRequest = requestClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.38f)).clickable(interactionSource = null, indication = null, onClick = requestClose), contentAlignment = Alignment.Center) {
        val p = progress.value.coerceIn(0f, 1f)
        Surface(
            shape = RoundedCornerShape(18.dp), color = palette.container,
            border = BorderStroke(1.dp, palette.strong.copy(alpha = 0.55f)), shadowElevation = 18.dp,
            modifier = Modifier.widthIn(max = 480.dp).padding(20.dp).graphicsLayer { alpha = p; scaleX = 0.97f + 0.03f * p; scaleY = scaleX }.clickable { },
        ) {
            Column(Modifier.fillMaxWidth().padding(22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("登录 $backend", color = palette.textPrimary, fontSize = DeskType.title, fontWeight = FontWeight.SemiBold)
                when {
                    state == "completed" -> Text("登录成功，可以关闭了。", color = palette.cdp, fontSize = DeskType.body)
                    !current.error.isNullOrBlank() -> {
                        Text("登录失败：${current.error}", color = palette.danger, fontSize = DeskType.body)
                        current.tail.lastOrNull()?.takeIf { it.isNotBlank() }?.let { Text(it, color = palette.textMuted, fontSize = DeskType.caption, fontFamily = MonoFamily) }
                    }
                    isCodex && current.code != null -> {
                        Text("在网页里输入下面的设备码，主机检测到授权后会自动完成。", color = palette.textSecondary, fontSize = DeskType.body, lineHeight = 22.sp)
                        SelectionContainer {
                            Text(current.code, color = palette.textPrimary, fontSize = 28.sp, fontWeight = FontWeight.SemiBold, fontFamily = MonoFamily, letterSpacing = 3.sp, modifier = Modifier.clip(RoundedCornerShape(14.dp)).background(palette.high).padding(horizontal = 18.dp, vertical = 12.dp))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SettingsChoice("复制设备码", true, { clipboard.setText(AnnotatedString(current.code)); localStatus = "已复制设备码" }, Modifier.weight(1f))
                            SettingsChoice("打开网页", false, { openBrowser() }, Modifier.weight(1f))
                        }
                        Text(if (state == "waiting") "等待授权…" else "状态：$state", color = palette.textMuted, fontSize = DeskType.caption)
                    }
                    canSubmitCode -> {
                        Text("用系统浏览器打开登录页，完成授权后把页面上的登录码粘贴到这里。", color = palette.textSecondary, fontSize = DeskType.body, lineHeight = 22.sp)
                        SettingsChoice("打开网页", true, { openBrowser() }, Modifier.fillMaxWidth())
                        SettingsField(label = current.prompt?.message ?: "粘贴登录码", value = code, onValueChange = { code = it }, modifier = Modifier.fillMaxWidth(), mono = true)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SettingsChoice("提交登录码", true, { graph.agent.submitLoginCode(current.backend, current.loginId.orEmpty(), code); code = "" }, Modifier.weight(1f), enabled = code.isNotBlank() && !busy)
                            SettingsChoice("取消登录", false, { graph.agent.cancelLogin(current.backend, current.loginId.orEmpty()) }, Modifier.weight(1f))
                        }
                    }
                    else -> {
                        Text(if (state == "starting") "正在启动登录流程，请稍候…" else "登录状态：${state ?: "准备中"}", color = palette.textSecondary, fontSize = DeskType.body)
                        if (current.url != null) SettingsChoice("打开网页", true, { openBrowser() }, Modifier.fillMaxWidth())
                    }
                }
                current.url?.takeIf { !terminal && it.startsWith("https://") }?.let { link ->
                    SettingsChoice("复制登录链接", false, {
                        clipboard.setText(AnnotatedString(link))
                        localStatus = "已复制登录链接"
                    })
                }
                current.message?.takeIf { it.isNotBlank() && terminal }?.let { Text(it, color = palette.textMuted, fontSize = DeskType.caption) }
                localStatus?.let { Text(it, color = palette.textMuted, fontSize = DeskType.caption) }
                Spacer(Modifier.height(2.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    if (!terminal && current.loginId != null) {
                        SettingsChoice("取消登录", false, { graph.agent.cancelLogin(current.backend, current.loginId.orEmpty()) }, Modifier.weight(1f), enabled = !busy)
                    }
                    SettingsChoice(if (terminal) "关闭" else "关闭弹窗", terminal, requestClose, Modifier.weight(1f))
                }
            }
        }
        }
    }
}
