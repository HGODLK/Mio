package com.deskone.ui.chat

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Slideshow
import androidx.compose.material.icons.rounded.TableChart
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deskone.AppGraph
import com.deskone.core.model.ChatMessage
import com.deskone.core.model.ChatThread
import com.deskone.state.WorkspaceController
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import java.util.Locale

/** 只展示经工作区核验确实存在的交付文件；不存在时明确提示，不画成功卡片。 */
@Composable
fun FileDeliverySection(
    graph: AppGraph,
    thread: ChatThread,
    message: ChatMessage,
    onOpenFile: (String) -> Unit,
    onRevealFile: (String) -> Unit,
) {
    val project = graph.threads.project(thread.projectId)
    val candidates = remember(message.blocks, message.toolCalls, message.content, project?.id) {
        DeliveryFiles.candidates(message, project)
    }
    if (candidates.isEmpty()) return
    val resolved by produceState<List<Pair<String, WorkspaceController.FileInfo?>>?>(null, candidates, project?.id) {
        value = candidates.map { path -> path to graph.workspace.fileInfo(path) }
    }
    val items = resolved ?: return
    val existing = items.filter { it.second != null }
    val missing = items.filter { it.second == null }
    var exportPath by remember { mutableStateOf<String?>(null) }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val path = exportPath
        exportPath = null
        if (uri != null && path != null) graph.office.exportFile(path, uri)
    }
    Column(Modifier.fillMaxWidth().padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (existing.isNotEmpty()) {
            Text("交付文件", color = LocalDeskPalette.current.textMuted, fontSize = DeskType.caption, fontWeight = FontWeight.Medium)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                existing.forEach { (path, info) ->
                    if (info != null) {
                        DeliveryFileCard(
                            path = path, info = info,
                            onOpen = { onOpenFile(path) },
                            onReveal = { onRevealFile(path) },
                            onShare = { graph.office.shareFile(path) },
                            onExport = {
                                exportPath = path
                                exportLauncher.launch(path.substringAfterLast('/'))
                            },
                        )
                    }
                }
            }
        }
        missing.forEach { (path, _) ->
            val palette = LocalDeskPalette.current
            Text(
                "引用的文件当前不可用（可能已移动、删除或外接存储离线）：$path",
                color = palette.textMuted, fontSize = DeskType.caption, lineHeight = 18.sp,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(palette.low).padding(horizontal = 9.dp, vertical = 6.dp),
            )
        }
    }
}

private fun fileIcon(ext: String): ImageVector = when (ext) {
    "pptx", "ppt" -> Icons.Rounded.Slideshow
    "xlsx", "xls", "csv", "tsv" -> Icons.Rounded.TableChart
    "pdf" -> Icons.Rounded.PictureAsPdf
    "png", "jpg", "jpeg", "webp", "gif", "bmp", "svg" -> Icons.Rounded.Image
    "kt", "kts", "java", "py", "js", "ts", "tsx", "jsx", "html", "css", "sh", "c", "cpp", "h", "hpp", "go", "rs", "json", "yaml", "yml", "xml" -> Icons.Rounded.Code
    else -> Icons.Rounded.Description
}

@Composable
private fun DeliveryFileCard(
    path: String,
    info: WorkspaceController.FileInfo,
    onOpen: () -> Unit,
    onReveal: () -> Unit,
    onShare: () -> Unit,
    onExport: () -> Unit,
) {
    val palette = LocalDeskPalette.current
    val ext = path.substringAfterLast('.', "").lowercase()
    val name = path.substringAfterLast('/')
    var menuOpen by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .width(268.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(palette.low)
            .border(BorderStroke(1.dp, palette.subtle), RoundedCornerShape(14.dp))
            .clickable(onClick = onOpen)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(palette.high),
            contentAlignment = Alignment.Center,
        ) {
            Icon(fileIcon(ext), contentDescription = null, tint = palette.textSecondary, modifier = Modifier.size(19.dp))
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(name, color = palette.textPrimary, fontSize = DeskType.body, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val meta = listOf(
                ext.uppercase().ifBlank { "文件" },
                formatSize(info.sizeBytes),
            ).joinToString(" · ")
            Text(meta, color = palette.textMuted, fontSize = DeskType.caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { menuOpen = true },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.MoreHoriz, contentDescription = "更多操作", tint = palette.textMuted, modifier = Modifier.size(18.dp))
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(text = { Text("打开预览", fontSize = DeskType.body) }, onClick = { menuOpen = false; onOpen() })
                DropdownMenuItem(text = { Text("在文件中定位", fontSize = DeskType.body) }, onClick = { menuOpen = false; onReveal() })
                DropdownMenuItem(text = { Text("分享", fontSize = DeskType.body) }, onClick = { menuOpen = false; onShare() })
                DropdownMenuItem(text = { Text("另存为", fontSize = DeskType.body) }, onClick = { menuOpen = false; onExport() })
            }
        }
    }
}

private fun formatSize(bytes: Long): String = when {
    bytes < 1024L -> "$bytes B"
    bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024f)
    else -> String.format(Locale.US, "%.1f MB", bytes / 1024f / 1024f)
}
