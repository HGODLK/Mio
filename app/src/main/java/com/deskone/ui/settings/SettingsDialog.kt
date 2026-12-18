package com.deskone.ui.settings

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.deskone.AppGraph
import com.deskone.BuildConfig
import com.deskone.core.model.AgentBackend
import com.deskone.core.model.RuntimeMode
import com.deskone.state.SettingsSection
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
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.56f))
                        .clickable(onClick = onDismiss),
                )
                Surface(
                    modifier = Modifier.align(Alignment.Center).width(cardWidth).height(cardHeight),
                    shape = RoundedCornerShape(20.dp),
                    color = palette.base,
                    border = BorderStroke(1.dp, palette.strong),
                    shadowElevation = 26.dp,
                    tonalElevation = 0.dp,
                ) {
                    Column(Modifier.fillMaxSize()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().height(54.dp).padding(horizontal = 18.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("DeskOne 设置", color = palette.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                Text("v${BuildConfig.VERSION_NAME} · 实验版", color = palette.textMuted, fontSize = 10.sp, fontFamily = MonoFamily)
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
private fun RuntimeSettingsSection(graph: AppGraph) {
    val palette = LocalDeskPalette.current
    val context = LocalContext.current
    val runtime by graph.settings.runtimeStatus.collectAsState()
    val memory by graph.settings.memoryStatus.collectAsState()
    val backend by graph.settings.agentBackend.collectAsState()
    val statusMessage by graph.settings.statusMessage.collectAsState()
    var rootfsDirectory by remember(runtime.rootfsDirectory) { mutableStateOf(runtime.rootfsDirectory.orEmpty()) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val name = queryDisplayName(context, uri) ?: "rootfs.tar.xz"
            graph.settings.importRootfs(uri, name)
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(13.dp),
    ) {
        Text("运行引擎与内存水位", color = palette.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(palette.low).border(1.dp, palette.subtle, RoundedCornerShape(12.dp)).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("设备内存", color = palette.textSecondary, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                    Text(
                        "${formatGb(memory.usedBytes)} / ${formatGb(memory.totalBytes)} GB · DeskOne 进程 ${formatMb(memory.appPidBytes)} MB",
                        color = palette.textMuted,
                        fontSize = 10.5.sp,
                    )
                }
                Text("刷新", color = palette.blue, fontSize = 10.5.sp, modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { graph.settings.refreshMemory() }.padding(horizontal = 7.dp, vertical = 4.dp))
            }
            Box(Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(99.dp)).background(palette.high)) {
                Box(Modifier.fillMaxWidth(memory.usedFraction.coerceIn(0f, 1f)).fillMaxHeight().background(if (memory.usedFraction > 0.86f) palette.danger else palette.cdp))
            }
            Text("建议安全水位：8GB 设备控制在 2.5~3.5 GB；本页显示的是设备真实内存与进程 PSS。", color = palette.textMuted, fontSize = 10.sp)
        }

        Text("Agent 运行后端", color = palette.textSecondary, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
        Row(horizontalArrangement = Arrangement.spacedBy(7.dp), modifier = Modifier.fillMaxWidth()) {
            AgentBackend.entries.forEach { item ->
                SettingsChoice(item.label, backend == item, { graph.settings.selectAgentBackend(item) }, Modifier.weight(1f))
            }
        }

        Text("Linux 引擎启动模式", color = palette.textSecondary, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
        Row(horizontalArrangement = Arrangement.spacedBy(7.dp), modifier = Modifier.fillMaxWidth()) {
            RuntimeMode.entries.forEach { mode ->
                SettingsChoice(mode.label, runtime.selectedMode == mode, { graph.settings.selectRuntimeMode(mode) }, Modifier.weight(1f))
            }
        }

        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(palette.low).border(1.dp, palette.subtle, RoundedCornerShape(12.dp)).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Text("rootfs 导入与启动入口", color = palette.textSecondary, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
            Text(
                if (runtime.manifestPresent) "已发现 runtime/manifest.json" else "实验版未捆绑 rootfs 与 manifest；不执行 Linux 专用的 runtime/build-runtime.sh。",
                color = palette.textMuted,
                fontSize = 10.5.sp,
                lineHeight = 16.sp,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                SettingsChoice("导入 rootfs 归档", false, { picker.launch(arrayOf("*/*")) })
                runtime.importedArchive?.let { archive ->
                    Column(Modifier.weight(1f)) {
                        Text(archive, color = palette.textPrimary, fontSize = 11.sp, maxLines = 1)
                        Text("${runtime.importedArchiveBytes / 1024} KB · sha256 ${runtime.importedSha256?.take(12).orEmpty()}…", color = palette.textMuted, fontSize = 9.5.sp, fontFamily = MonoFamily)
                    }
                }
            }
            SettingsField(
                label = "已解包 rootfs 目录（绝对路径）",
                value = rootfsDirectory,
                onValueChange = { rootfsDirectory = it },
                placeholder = "/data/user/0/.../files/runtime/rootfs",
                mono = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SettingsChoice("记录目录", false, { graph.settings.setRootfsDirectory(rootfsDirectory) }, Modifier.weight(1f))
                SettingsChoice("校验 / 启动入口", false, { graph.settings.startRuntime() }, Modifier.weight(1f))
            }
            Text(runtime.lastStartMessage, color = palette.textSecondary, fontSize = 10.5.sp, lineHeight = 16.sp)
        }
        statusMessage?.let { Text(it, color = palette.textMuted, fontSize = 10.5.sp) }
        Text(
            "上游来源：ccch1mneyyy/dsh-go · DirectLaunch / tawcroot / PRoot 的 rootfs 约定保持独立，不把引擎状态塞进界面根状态。",
            color = palette.textMuted,
            fontSize = 10.sp,
            lineHeight = 15.sp,
        )
        Spacer(Modifier.height(6.dp))
    }
}

@Composable
private fun SecuritySettingsSection(graph: AppGraph) {
    val palette = LocalDeskPalette.current
    val safety by graph.settings.safetyGateEnabled.collectAsState()
    val theme by graph.settings.themeLight.collectAsState()

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(13.dp),
    ) {
        Text("安全与外观", color = palette.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(palette.low).border(1.dp, palette.subtle, RoundedCornerShape(12.dp)).padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("SafetyGate 写入审批", color = palette.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                Text("模型调用 write_file 前必须由用户允许一次或拒绝，并展示真实 Diff。", color = palette.textMuted, fontSize = 10.5.sp, lineHeight = 16.sp)
            }
            SettingsChoice(if (safety) "已开启" else "已关闭", safety, { graph.settings.setSafetyGate(!safety) })
        }
        Text("主题（保留 MusicOne 石墨灰与极简浅色体系）", color = palette.textSecondary, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
        Row(horizontalArrangement = Arrangement.spacedBy(7.dp), modifier = Modifier.fillMaxWidth()) {
            listOf<Pair<String, Boolean?>>("跟随系统" to null, "深色" to false, "浅色" to true).forEach { (label, value) ->
                SettingsChoice(label, theme == value, { graph.settings.setThemeLight(value) }, Modifier.weight(1f))
            }
        }
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(palette.low).border(1.dp, palette.subtle, RoundedCornerShape(12.dp)).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text("动效标准", color = palette.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Text("常规转场：CubicBezier(0.2, 0, 0, 1)；拖拽吸附、侧栏收展、思考折叠与列表追底：dampingRatio = 1 的临界阻尼弹簧，可随时打断并继承当前位置和速度。", color = palette.textMuted, fontSize = 10.5.sp, lineHeight = 16.sp)
        }
    }
}

@Composable
private fun AboutSettingsSection() {
    val palette = LocalDeskPalette.current
    val uriHandler = LocalUriHandler.current
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(13.dp),
    ) {
        Text("关于 DeskOne", color = palette.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(palette.low).border(1.dp, palette.subtle, RoundedCornerShape(12.dp)).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Text("DeskOne", color = palette.textPrimary, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Text("版本 ${BuildConfig.VERSION_NAME}（versionCode 1）", color = palette.textSecondary, fontSize = 11.5.sp)
            Text("应用 ID：${BuildConfig.APPLICATION_ID}", color = palette.textMuted, fontSize = 10.5.sp, fontFamily = MonoFamily)
            Text("源码包名：com.deskone · 原生 Kotlin + Jetpack Compose", color = palette.textMuted, fontSize = 10.5.sp)
        }
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(palette.low).border(1.dp, palette.subtle, RoundedCornerShape(12.dp)).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("开源归属与许可", color = palette.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Text("本应用（DeskOne）为独立命名的原生 Android 平板桌面工作台，基于 ccch1mneyyy/dsh-go 二次开发（AGPL-3.0），不属于 dsh-go 官方应用，也不使用其 Logo、吉祥物或美术资产。", color = palette.textSecondary, fontSize = 11.5.sp, lineHeight = 18.sp)
            Text(
                "查看上游仓库：https://github.com/ccch1mneyyy/dsh-go",
                color = palette.blue,
                fontSize = 11.5.sp,
                modifier = Modifier.clip(RoundedCornerShape(7.dp)).clickable { uriHandler.openUri("https://github.com/ccch1mneyyy/dsh-go") }.padding(vertical = 4.dp),
            )
            Text("许可：GNU Affero General Public License v3.0（AGPL-3.0）", color = palette.textMuted, fontSize = 10.5.sp)
        }
        Text(
            "架构要点：单一 System WebView + LocalSocket CDP 转发；Compose 声明式 UI；独立状态控制器；本机 Git 工作区、Office 端内解析与真实 SSE 模型通道。",
            color = palette.textMuted,
            fontSize = 10.5.sp,
            lineHeight = 16.sp,
        )
    }
}

private fun queryDisplayName(context: Context, uri: Uri): String? {
    return runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()
}

private fun formatGb(bytes: Long): String = String.format(Locale.US, "%.2f", bytes / 1024.0 / 1024.0 / 1024.0)
private fun formatMb(bytes: Long): String = String.format(Locale.US, "%.1f", bytes / 1024.0 / 1024.0)