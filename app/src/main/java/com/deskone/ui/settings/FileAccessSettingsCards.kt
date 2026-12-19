package com.deskone.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.deskone.AppGraph
import com.deskone.core.model.AgentFileAccessMode
import com.deskone.core.model.SelectedFileEntry
import com.deskone.theme.LocalDeskPalette
import com.deskone.theme.MonoFamily
import java.util.Locale

/** 全盘读取的边界说明：与档位无关，始终显示在读取范围卡片底部。 */
private const val FullAccessBoundaryNote =
    "全盘读取直接看共享存储原目录；不含 Android/data、Android/obb 和应用私有目录。写入仍受 Agent 权限模式约束。"

/**
 * “文件与权限”分类页：Agent 读取范围三档 + 全局文件白名单。
 * 授权状态、白名单、忙碌状态与操作提示都来自 FeatureSettingsController；本文件只负责展示和转发用户操作。
 */
@Composable
internal fun FileAccessSettingsSection(graph: AppGraph, scrollState: ScrollState) {
    // 进入页面时核对一次（应用可能在其他入口授权后回到前台，而设置页此时才组合出来）。
    LaunchedEffect(Unit) { graph.features.refreshFullAccess() }
    // 从系统“所有文件访问权限”页返回时重新核对授权；离开设置页时移除观察者，避免持有已销毁的页面。
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) graph.features.refreshFullAccess()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    SettingsPage(scrollState) {
        SettingsGroupTitle("文件读取", Modifier.searchTarget("file-access"))
        FileAccessModeCard(graph)
        SettingsGroupTitle("全局文件白名单")
        SelectedFilesCard(graph)
    }
}

/** 读取范围三档：整行可点、右侧勾选；选全盘但未授权时设置完模式直接带去系统授权页。 */
@Composable
private fun FileAccessModeCard(graph: AppGraph) {
    val palette = LocalDeskPalette.current
    val mode by graph.features.fileAccessMode.collectAsState()
    val fullAccessGranted by graph.features.fullAccessGranted.collectAsState()
    val fullAccessSupported = graph.features.fullAccessSupported
    var openSettingsFailed by remember { mutableStateOf(false) }

    // 授权成功后清掉上一次打开系统页失败的残留提示。
    LaunchedEffect(fullAccessGranted) {
        if (fullAccessGranted) openSettingsFailed = false
    }

    fun requestFullAccessSettings() {
        if (!fullAccessSupported) return
        // openFullAccessSettings() 返回 false 表示没有可打开的系统授权页（Android 10 及以下），不能当成已打开。
        openSettingsFailed = !graph.features.openFullAccessSettings()
    }

    fun selectMode(target: AgentFileAccessMode) {
        // Android 10 及以下旧存储模型会一并暴露 Android/data、Android/obb，不开放全盘读取；不写入该档，卡片内说明原因。
        if (target == AgentFileAccessMode.FULL_DEVICE && !fullAccessSupported) {
            openSettingsFailed = false
            return
        }
        graph.features.setFileAccessMode(target)
        if (target != AgentFileAccessMode.FULL_DEVICE) {
            openSettingsFailed = false
            return
        }
        // 设置模式后仍未授权：自动带去系统授权页；返回应用时由 ON_RESUME 重新核对授权状态。
        // 同一档位再次点击时 setFileAccessMode 会先刷新授权，所以这里读控制器的最新值。
        if (graph.features.fullAccessGranted.value) openSettingsFailed = false else requestFullAccessSettings()
    }

    SettingsCard {
        AgentFileAccessMode.entries.forEach { item ->
            SettingsRow(
                title = item.label,
                subtitle = item.detail,
                onClick = { selectMode(item) },
                trailing = { CheckMark(item == mode) },
            )
        }
        SettingsCardBody {
            if (!fullAccessSupported) {
                Text(
                    text = "当前 Android 版本不支持全盘读取（需 Android 11 及以上）；仅读取工作区与仅读取选择文件仍可使用",
                    color = palette.approval,
                    fontSize = SettingsType.secondary,
                    lineHeight = SettingsType.secondaryLine,
                )
            } else {
                SettingsReveal(visible = mode == AgentFileAccessMode.FULL_DEVICE, durationMillis = 220) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text("全盘读取权限", color = palette.textSecondary, fontSize = SettingsType.secondary, lineHeight = SettingsType.secondaryLine)
                                Text(
                                    text = if (fullAccessGranted) "已授权" else "未授权，全盘读取暂不生效",
                                    color = if (fullAccessGranted) palette.cdp else palette.approval,
                                    fontSize = SettingsType.body,
                                    lineHeight = SettingsType.bodyLine,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                            if (!fullAccessGranted) {
                                Spacer(Modifier.width(8.dp))
                                SettingsChoice("去授权", true, { requestFullAccessSettings() })
                            }
                        }
                        SettingsReveal(visible = !fullAccessGranted && openSettingsFailed, durationMillis = 190) {
                            Text(
                                text = "请在系统应用信息里授予“所有文件访问权限”后返回重试",
                                color = palette.approval,
                                fontSize = SettingsType.secondary,
                                lineHeight = SettingsType.secondaryLine,
                            )
                        }
                    }
                }
                Text(
                    text = FullAccessBoundaryNote,
                    color = palette.textSecondary,
                    fontSize = SettingsType.secondary,
                    lineHeight = SettingsType.secondaryLine,
                )
                // 全盘挂载只在主机启动时读取：已授权且控制器记有待重启改动时显示共用提示。
                SettingsReveal(visible = mode == AgentFileAccessMode.FULL_DEVICE && fullAccessGranted, durationMillis = 200) {
                    RuntimeRestartNotice(graph, Modifier.padding(top = 6.dp))
                }
            }
        }
    }
}

/** 全局文件白名单：系统文件选择器多选导入，列表展示名称/大小/运行环境路径，可逐项移除。 */
@Composable
private fun SelectedFilesCard(graph: AppGraph) {
    val palette = LocalDeskPalette.current
    val files by graph.features.selectedFiles.collectAsState()
    val busy by graph.features.selectedFilesBusy.collectAsState()
    val message by graph.features.selectedFilesMessage.collectAsState()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        graph.features.addSelectedFiles(uris)
    }

    SettingsCard {
        SettingsCardBody {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "白名单文件",
                    color = palette.textPrimary,
                    fontSize = SettingsType.cardTitle,
                    lineHeight = SettingsType.cardTitleLine,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(12.dp))
                SettingsChoice(
                    label = if (busy) "添加中…" else "添加文件",
                    selected = true,
                    onClick = { picker.launch(arrayOf("*/*")) },
                    enabled = !busy,
                )
            }
            Text(
                text = "仅“仅读取选择文件”档使用；切到该档时文件复制进运行环境，离开该档清理副本，设备原文件不改；在输入框 @ 或 +→引用文件可选",
                color = palette.textSecondary,
                fontSize = SettingsType.secondary,
                lineHeight = SettingsType.secondaryLine,
            )
            if (files.isEmpty()) {
                Text("还没有白名单文件", color = palette.textSecondary, fontSize = SettingsType.body, lineHeight = SettingsType.bodyLine)
            } else {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    files.forEach { entry ->
                        SelectedFileRow(entry = entry, onRemove = { graph.features.removeSelectedFile(entry.id) })
                    }
                }
            }
            // 结果提示保留到下一次操作，不自动消失，避免用户看不到导入失败原因。
            message?.takeIf { it.isNotBlank() }?.let { text ->
                Text(
                    text = text,
                    color = if ("失败" in text) palette.danger else palette.textSecondary,
                    fontSize = SettingsType.secondary,
                    lineHeight = SettingsType.secondaryLine,
                )
            }
        }
    }
}

@Composable
private fun SelectedFileRow(entry: SelectedFileEntry, onRemove: () -> Unit) {
    val palette = LocalDeskPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(palette.low)
            .padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = entry.name,
                color = palette.textPrimary,
                fontSize = SettingsType.body,
                lineHeight = SettingsType.bodyLine,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = formatSelectedFileSize(entry.sizeBytes),
                color = palette.textSecondary,
                fontSize = SettingsType.secondary,
                lineHeight = SettingsType.secondaryLine,
                maxLines = 1,
            )
            Text(
                text = entry.guestPath,
                color = palette.textMuted,
                fontSize = SettingsType.secondary,
                lineHeight = SettingsType.secondaryLine,
                fontFamily = MonoFamily,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        SettingsChoice("移除", false, onRemove)
    }
}

/** 白名单文件大小：B / KB / MB，保留一位小数。 */
private fun formatSelectedFileSize(bytes: Long): String {
    val safe = bytes.coerceAtLeast(0L)
    return when {
        safe < 1024L -> "$safe B"
        safe < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", safe / 1024.0)
        else -> String.format(Locale.US, "%.1f MB", safe / 1024.0 / 1024.0)
    }
}