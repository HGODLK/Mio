package com.deskone.ui.settings

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import com.deskone.ui.components.DeskIconButton
import java.util.Locale
import com.deskone.theme.DeskType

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

    SettingsPage {
        SettingsGroupTitle("内存")
        SettingsCard {
            SettingsRow(
                title = "设备内存",
                subtitle = "已用 ${formatGb(memory.usedBytes)} / ${formatGb(memory.totalBytes)} GB，DeskOne 占用 ${formatMb(memory.appPidBytes)} MB",
                trailing = { SettingsChoice("刷新", false, { graph.settings.refreshMemory() }) },
            )
            SettingsCardBody {
                Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(99.dp)).background(palette.high)) {
                    Box(Modifier.fillMaxWidth(memory.usedFraction.coerceIn(0f, 1f)).fillMaxHeight().background(if (memory.usedFraction > 0.86f) palette.danger else palette.cdp))
                }
                Spacer(Modifier.height(8.dp))
                Text("8GB 的设备建议把占用控制在 2.5 到 3.5 GB。", color = palette.textMuted, fontSize = DeskType.caption, lineHeight = 18.sp)
            }
        }

        SettingsGroupTitle("运行后端", Modifier.padding(top = 12.dp))
        SettingsCard {
            SettingsCardBody {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    AgentBackend.entries.forEach { item ->
                        SettingsChoice(item.label, backend == item, { graph.settings.selectAgentBackend(item) }, Modifier.weight(1f))
                    }
                }
            }
        }

        SettingsGroupTitle("Linux 环境", Modifier.padding(top = 12.dp))
        SettingsCard {
            SettingsCardBody {
                Text("启动方式", color = palette.textSecondary, fontSize = DeskType.body)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    RuntimeMode.entries.forEach { mode ->
                        SettingsChoice(mode.label, runtime.selectedMode == mode, { graph.settings.selectRuntimeMode(mode) }, Modifier.weight(1f))
                    }
                }
            }
            SettingsCardDivider()
            SettingsRow(
                title = "导入 rootfs",
                subtitle = runtime.importedArchive?.let { archive ->
                    "$archive · ${runtime.importedArchiveBytes / 1024} KB · sha256 ${runtime.importedSha256?.take(12).orEmpty()}…"
                } ?: if (runtime.manifestPresent) "已找到运行环境清单" else "还没有可用的运行环境，需要先导入 rootfs 归档",
                trailing = { SettingsChoice("选择文件", false, { picker.launch(arrayOf("*/*")) }) },
            )
            SettingsCardDivider()
            SettingsCardBody {
                SettingsField(
                    label = "已解包的 rootfs 目录",
                    value = rootfsDirectory,
                    onValueChange = { rootfsDirectory = it },
                    placeholder = "/data/user/0/.../files/runtime/rootfs",
                    mono = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SettingsChoice("保存目录", false, { graph.settings.setRootfsDirectory(rootfsDirectory) }, Modifier.weight(1f))
                    SettingsChoice("校验并启动", false, { graph.settings.startRuntime() }, Modifier.weight(1f))
                }
                if (runtime.lastStartMessage.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(runtime.lastStartMessage, color = palette.textSecondary, fontSize = DeskType.caption, lineHeight = 18.sp)
                }
            }
        }
        statusMessage?.let {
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
                subtitle = "模型写入文件前会先给你看改动，由你允许或拒绝。",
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

private fun queryDisplayName(context: Context, uri: Uri): String? {
    return runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()
}

private fun formatGb(bytes: Long): String = String.format(Locale.US, "%.2f", bytes / 1024.0 / 1024.0 / 1024.0)
private fun formatMb(bytes: Long): String = String.format(Locale.US, "%.1f", bytes / 1024.0 / 1024.0)