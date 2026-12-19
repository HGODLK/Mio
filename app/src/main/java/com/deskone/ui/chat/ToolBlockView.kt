package com.deskone.ui.chat

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Terminal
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deskone.core.model.FileDiff
import com.deskone.core.model.GateStatus
import com.deskone.core.model.SafetyGateState
import com.deskone.core.model.ToolCallState
import com.deskone.core.model.ToolCallStatus
import com.deskone.dsh.DshToolPresenter
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import com.deskone.theme.MonoFamily
import com.deskone.ui.components.CompactDiffPreview
import com.deskone.ui.components.SpringReveal
import kotlinx.coroutines.delay
import org.json.JSONObject

private enum class ToolKind { SHELL, READ, WRITE, EDIT, DELETE, SEARCH, WEB, LIST, IMAGE, GIT, PLAN, OTHER }

private fun toolKind(name: String): ToolKind = when (name.lowercase()) {
    "bash", "pwsh", "powershell", "terminal", "shell", "exec", "execute", "run", "command", "python", "python3" -> ToolKind.SHELL
    "read", "read_file", "view_image", "read_image" -> if (name.contains("image", true)) ToolKind.IMAGE else ToolKind.READ
    "write", "create", "write_file", "create_file" -> ToolKind.WRITE
    "edit", "str_replace_editor", "patch", "apply_patch", "edit_file" -> ToolKind.EDIT
    "delete", "delete_file", "remove", "remove_file" -> ToolKind.DELETE
    "grep", "glob", "search", "find", "find_files", "search_files" -> ToolKind.SEARCH
    "web_search", "web_fetch", "fetch", "open_url" -> ToolKind.WEB
    "list_dir", "list_directory", "ls" -> ToolKind.LIST
    "git", "git_status", "git_diff", "git_commit" -> ToolKind.GIT
    "todo_write", "update_plan" -> ToolKind.PLAN
    else -> ToolKind.OTHER
}

private fun toolLabel(kind: ToolKind): String = when (kind) {
    ToolKind.SHELL -> "运行命令"
    ToolKind.READ -> "读取文件"
    ToolKind.WRITE -> "创建/写入文件"
    ToolKind.EDIT -> "编辑文件"
    ToolKind.DELETE -> "删除文件"
    ToolKind.SEARCH -> "搜索"
    ToolKind.WEB -> "访问网页"
    ToolKind.LIST -> "查看目录"
    ToolKind.IMAGE -> "查看图片"
    ToolKind.GIT -> "Git 操作"
    ToolKind.PLAN -> "更新计划"
    ToolKind.OTHER -> "调用工具"
}

private fun toolIcon(kind: ToolKind): ImageVector = when (kind) {
    ToolKind.SHELL -> Icons.Rounded.Terminal
    ToolKind.READ -> Icons.Rounded.Description
    ToolKind.WRITE, ToolKind.EDIT -> Icons.Rounded.Edit
    ToolKind.DELETE -> Icons.Rounded.DeleteOutline
    ToolKind.SEARCH -> Icons.Rounded.Search
    ToolKind.WEB -> Icons.Rounded.Language
    ToolKind.LIST -> Icons.Rounded.FolderOpen
    ToolKind.IMAGE -> Icons.Rounded.Image
    ToolKind.GIT -> Icons.Rounded.DoneAll
    ToolKind.PLAN -> Icons.Rounded.DoneAll
    ToolKind.OTHER -> Icons.Rounded.Build
}

private fun toolCommand(tool: ToolCallState): String {
    val args = runCatching { JSONObject(tool.argumentsJson) }.getOrNull() ?: return ""
    return sequenceOf("command", "cmd", "script").mapNotNull { key ->
        args.opt(key)?.takeIf { it != JSONObject.NULL }?.let { value ->
            when (value) {
                is String -> value
                else -> value.toString()
            }
        }?.takeIf { it.isNotBlank() }
    }.firstOrNull().orEmpty()
}

private fun toolTargetPath(tool: ToolCallState): String? = tool.targetPath ?: run {
    val args = runCatching { JSONObject(tool.argumentsJson) }.getOrNull()
    args?.optString("file_path")?.takeIf { it.isNotBlank() } ?: args?.optString("path")?.takeIf { it.isNotBlank() }
}

/** 连续工具形成一组；只在组内展示相邻调用，不跨正文或思考阶段合并。 */
@Composable
fun ToolGroupRow(
    groupId: String,
    tools: List<ToolCallState>,
    gate: SafetyGateState?,
    projectName: String,
    onOpenFile: ((String) -> Unit)?,
    onApprove: (String) -> Unit,
    onDeny: (String) -> Unit,
) {
    if (tools.isEmpty()) return
    if (tools.size > 1 && tools.any { it.name == "subagent" }) {
        tools.forEachIndexed { index, tool ->
            ToolRow(tool, gate?.takeIf { it.toolCallId == tool.id || (index == 0 && it.toolCallId.isBlank()) },
                projectName, onOpenFile, onApprove, onDeny)
        }
        return
    }
    if (tools.size == 1) {
        val tool = tools.first()
        ToolRow(tool, gate?.takeIf { it.toolCallId == tool.id || it.toolCallId.isBlank() }, projectName, onOpenFile, onApprove, onDeny)
        return
    }
    val palette = LocalDeskPalette.current
    val running = tools.any { it.status == ToolCallStatus.RUNNING || it.status == ToolCallStatus.WAITING_APPROVAL }
    val failed = tools.any { it.status == ToolCallStatus.FAILED }
    var userExpanded by remember(groupId) { mutableStateOf<Boolean?>(null) }
    val expanded = userExpanded ?: (gate != null || failed)
    val totalMs = tools.sumOf { it.durationMs }
    Column(Modifier.fillMaxWidth()) {
        ActivityLine(
            icon = if (running) null else Icons.Rounded.DoneAll,
            label = summarizeToolGroup(tools),
            detail = null,
            expanded = expanded,
            onClick = { userExpanded = !expanded },
            running = running,
            trailing = {
                if (!running && totalMs >= 1000L) Text(formatToolDuration(totalMs), color = palette.textMuted, fontSize = DeskType.caption)
            },
        )
        SpringReveal(visible = expanded) {
            ThreadBlock {
                Column(Modifier.fillMaxWidth()) {
                    tools.forEach { tool ->
                        ToolRow(
                            tool,
                            gate?.takeIf { it.toolCallId == tool.id || it.toolCallId.isBlank() },
                            projectName,
                            onOpenFile,
                            onApprove,
                            onDeny,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolRow(
    tool: ToolCallState,
    gate: SafetyGateState?,
    projectName: String,
    onOpenFile: ((String) -> Unit)?,
    onApprove: (String) -> Unit,
    onDeny: (String) -> Unit,
) {
    val palette = LocalDeskPalette.current
    if (tool.name == "subagent") {
        DelegateCard(tool) { ToolTrailing(tool) }
        if (gate != null && gate.status == GateStatus.PENDING) {
            SafetyGateCard(gate, onApprove = { onApprove(gate.id) }, onDeny = { onDeny(gate.id) })
        }
        return
    }
    val kind = remember(tool.name) { toolKind(tool.name) }
    val presentation = remember(tool.name, tool.argumentsJson) { DshToolPresenter.describe(tool.name, tool.argumentsJson) }
    val command = remember(tool.argumentsJson, kind) { toolCommand(tool) }
    val targetPath = remember(tool.argumentsJson, tool.targetPath) { toolTargetPath(tool) }
    val running = tool.status == ToolCallStatus.RUNNING
    val defaultExpanded = tool.status == ToolCallStatus.WAITING_APPROVAL
    var userExpanded by remember(tool.id) { mutableStateOf<Boolean?>(null) }
    val expanded = userExpanded ?: defaultExpanded
    val hasDetail = tool.result.isNotBlank() || command.isNotBlank() || tool.diff != null || tool.summary.isNotBlank() || presentation.summary.isNotBlank()
    val headerDetail = when {
        targetPath != null -> targetPath
        command.isNotBlank() -> compactCommandSummary(presentation.summary.ifBlank { command })
        presentation.summary.isNotBlank() -> presentation.summary
        tool.summary.isNotBlank() -> tool.summary
        else -> null
    }
    Column(Modifier.fillMaxWidth()) {
        ActivityLine(
            icon = toolIcon(kind),
            label = if (presentation.verb.isNotBlank() && presentation.verb != "other") presentation.verb else toolLabel(kind),
            detail = headerDetail,
            detailMono = targetPath != null || kind == ToolKind.SHELL,
            expanded = if (hasDetail) expanded else null,
            onClick = if (hasDetail) ({ userExpanded = !expanded }) else null,
            detailClick = targetPath?.takeIf { onOpenFile != null }?.let { path -> { onOpenFile?.invoke(path) } },
            running = running,
            trailing = { ToolTrailing(tool) },
        )
        SpringReveal(visible = expanded && hasDetail) {
            ThreadBlock {
                ToolWell(
                    tool = tool,
                    kind = kind,
                    command = command,
                    targetPath = targetPath,
                    projectName = projectName,
                    onOpenFile = onOpenFile,
                )
            }
        }
        if (gate != null && gate.status == GateStatus.PENDING) {
            Box(Modifier.padding(start = ThreadIndent, top = 2.dp, bottom = 6.dp)) {
                SafetyGateCard(gate, onApprove = { onApprove(gate.id) }, onDeny = { onDeny(gate.id) })
            }
        }
    }
}

@Composable
private fun ToolTrailing(tool: ToolCallState) {
    val palette = LocalDeskPalette.current
    when (tool.status) {
        ToolCallStatus.WAITING_APPROVAL -> Text("等待确认", color = palette.approval, fontSize = DeskType.caption)
        ToolCallStatus.DENIED -> Text("已拒绝", color = palette.textMuted, fontSize = DeskType.caption)
        ToolCallStatus.FAILED -> Text("失败", color = palette.danger, fontSize = DeskType.caption)
        ToolCallStatus.INTERRUPTED -> Text("已中断", color = palette.textMuted, fontSize = DeskType.caption)
        ToolCallStatus.RUNNING -> {
            val liveMs by produceState(initialValue = if (tool.startedAtMs > 0L) (System.currentTimeMillis() - tool.startedAtMs).coerceAtLeast(0L) else 0L, tool.id, tool.startedAtMs) {
                if (tool.startedAtMs > 0L) {
                    while (true) {
                        value = (System.currentTimeMillis() - tool.startedAtMs).coerceAtLeast(0L)
                        delay(500)
                    }
                }
            }
            if (liveMs > 0L) Text(formatToolDuration(liveMs), color = palette.textMuted, fontSize = DeskType.caption)
        }
        ToolCallStatus.SUCCESS -> Row(verticalAlignment = Alignment.CenterVertically) {
            tool.diff?.takeIf { !it.isBinary }?.let { diff ->
                Text("+${diff.added}", color = palette.cdp, fontSize = DeskType.caption, fontFamily = MonoFamily)
                Spacer(Modifier.width(4.dp))
                Text("−${diff.deleted}", color = palette.danger, fontSize = DeskType.caption, fontFamily = MonoFamily)
                Spacer(Modifier.width(8.dp))
            }
            if (tool.durationMs >= 1000L) Text(formatToolDuration(tool.durationMs), color = palette.textMuted, fontSize = DeskType.caption)
        }
    }
}

/** 收起态命令行摘要：去掉常见 cd 前缀与 heredoc 尾巴，只保留一眼可读的命令主体。 */
private fun compactCommandSummary(raw: String): String {
    val firstLine = raw.lineSequence().map { it.trim() }.firstOrNull { it.isNotBlank() }.orEmpty()
    val stripped = firstLine.replace(Regex("""^cd\s+\S+\s*&&\s*"""), "")
    val withoutHeredoc = stripped.substringBefore("<<").trim()
    return withoutHeredoc.ifBlank { stripped }
}

@Composable
private fun ToolWell(
    tool: ToolCallState,
    kind: ToolKind,
    command: String,
    targetPath: String?,
    projectName: String,
    onOpenFile: ((String) -> Unit)?,
) {
    val palette = LocalDeskPalette.current
    val context = LocalContext.current
    val running = tool.status == ToolCallStatus.RUNNING
    val output = tool.result
    val outputMaxHeight = if (running) 156.dp else 264.dp
    Column(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(palette.low)
            .border(1.dp, palette.subtle, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(6.dp).background(if (running) palette.accent else palette.strong, CircleShape))
            Spacer(Modifier.width(6.dp))
            Text(projectName, color = palette.textSecondary, fontSize = DeskType.caption, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (targetPath != null && onOpenFile != null) WellAction("打开文件") { onOpenFile(targetPath) }
            if (command.isNotBlank()) WellAction("复制命令") { copyToClipboard(context, command) }
            if (tool.diff == null && output.isNotBlank()) WellAction("复制输出") { copyToClipboard(context, output) }
        }
        if (command.isNotBlank()) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("命令", color = palette.textMuted, fontSize = DeskType.micro)
                SelectionContainer {
                    Text(command, color = palette.textPrimary, fontFamily = MonoFamily, fontSize = DeskType.detail, lineHeight = 19.sp)
                }
            }
        }
        if (tool.diff != null) {
            CompactDiffPreview(tool.diff, maxLines = 80)
        } else if (output.isNotBlank()) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("输出", color = palette.textMuted, fontSize = DeskType.micro, modifier = Modifier.weight(1f))
                    if (tool.resultTruncated) Text("过长，仅保留最近 64,000 字符", color = palette.approval, fontSize = DeskType.micro)
                }
                Box(Modifier.fillMaxWidth().heightIn(max = outputMaxHeight).verticalScroll(rememberScrollState())) {
                    SelectionContainer {
                        Text(
                            text = output,
                            color = if (tool.status == ToolCallStatus.FAILED) palette.danger else palette.textPrimary,
                            fontFamily = MonoFamily,
                            fontSize = DeskType.detail,
                            lineHeight = 19.sp,
                        )
                    }
                }
            }
        } else if (running) {
            Text(
                if (kind == ToolKind.SHELL) "正在运行，等待命令的真实输出…" else "正在执行，等待工具返回结果…",
                color = palette.textMuted, fontSize = DeskType.caption,
            )
        } else if (command.isNotBlank()) {
            Text("工具没有返回输出", color = palette.textMuted, fontSize = DeskType.caption)
        }
        if (tool.summary.isNotBlank() && command.isNotBlank() && tool.summary != command) {
            SelectionContainer {
                Text(tool.summary, color = palette.textMuted, fontSize = DeskType.caption, lineHeight = 18.sp)
            }
        }
        val (statusText, statusColor) = when (tool.status) {
            ToolCallStatus.SUCCESS -> "成功" to palette.textMuted
            ToolCallStatus.FAILED -> "失败" to palette.danger
            ToolCallStatus.DENIED -> "已拒绝" to palette.textMuted
            ToolCallStatus.INTERRUPTED -> "已中断" to palette.textMuted
            ToolCallStatus.WAITING_APPROVAL -> "等待确认" to palette.approval
            ToolCallStatus.RUNNING -> "运行中" to palette.textMuted
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            Crossfade(targetState = tool.status == ToolCallStatus.SUCCESS, animationSpec = com.deskone.motion.deskTween(140), label = "工具完成状态") { success ->
                if (success) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Check, contentDescription = null, tint = statusColor, modifier = Modifier.size(13.dp))
                        Spacer(Modifier.width(3.dp))
                        Text(statusText, color = statusColor, fontSize = DeskType.caption)
                    }
                } else {
                    Text(statusText, color = statusColor, fontSize = DeskType.caption)
                }
            }
        }
    }
}

@Composable
private fun WellAction(text: String, onClick: () -> Unit) {
    val palette = LocalDeskPalette.current
    Text(
        text = text,
        color = palette.textSecondary,
        fontSize = DeskType.caption,
        modifier = Modifier.clip(RoundedCornerShape(7.dp)).clickable(onClick = onClick).padding(horizontal = 6.dp, vertical = 3.dp),
    )
}

internal fun summarizeToolGroup(tools: List<ToolCallState>): String {
    val kinds = tools.map { toolKind(it.name) }
    val commands = kinds.count { it == ToolKind.SHELL }
    val editedFiles = tools.filter { toolKind(it.name) in setOf(ToolKind.WRITE, ToolKind.EDIT, ToolKind.DELETE) }
        .map { toolTargetPath(it) ?: it.id }.distinct().size
    val reads = kinds.count { it == ToolKind.READ || it == ToolKind.LIST || it == ToolKind.IMAGE }
    val searches = kinds.count { it == ToolKind.SEARCH || it == ToolKind.WEB }
    val others = tools.size - commands - tools.count { toolKind(it.name) in setOf(ToolKind.WRITE, ToolKind.EDIT, ToolKind.DELETE) } - reads - searches
    val parts = mutableListOf<String>()
    if (commands > 0) parts += "执行了 $commands 条命令"
    if (editedFiles > 0) parts += "修改了 $editedFiles 个文件"
    if (reads > 0) parts += "读取了 $reads 项内容"
    if (searches > 0) parts += "搜索了 $searches 次"
    if (others > 0) parts += "调用了 $others 个工具"
    return parts.joinToString("，").ifBlank { "调用了 ${tools.size} 个工具" }
}
