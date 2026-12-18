package com.deskone.ui.chat

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.HelpOutline
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deskone.core.model.ChatMessage
import com.deskone.core.model.GateStatus
import com.deskone.core.model.QuestionGateState
import com.deskone.core.model.SafetyGateState
import com.deskone.core.model.ToolCallState
import com.deskone.core.model.ToolCallStatus
import com.deskone.dsh.DshToolPresenter
import com.deskone.theme.DeskRadius
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import com.deskone.theme.MonoFamily
import com.deskone.ui.components.CompactDiffPreview
import com.deskone.ui.components.SpringReveal
import kotlinx.coroutines.delay
import java.util.Locale

/*
 * 对话里的过程记录，尺寸照 dsh 的 stream_row：左侧 24dp 图标列，间隔 8dp，每行至少 32dp，
 * 展开内容缩进 32dp，左侧一道细线表示同属这一轮。动词用 14sp 次级色，命令与路径用 13sp 更淡的颜色。
 */

private val LeadWidth = 24.dp
private val LeadGap = 8.dp
private val RowMinHeight = 32.dp
private val ThreadIndent = LeadWidth + LeadGap

/** 一行过程记录：图标 · 动词 · 摘要 …… 右侧状态 ⌄ */
@Composable
private fun ActivityLine(
    icon: ImageVector?,
    label: String,
    detail: String?,
    expanded: Boolean?,
    onClick: (() -> Unit)?,
    running: Boolean = false,
    detailMono: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
) {
    val palette = LocalDeskPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = RowMinHeight)
            .clip(RoundedCornerShape(8.dp))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(LeadWidth), contentAlignment = Alignment.Center) {
            if (running) {
                CircularProgressIndicator(
                    color = palette.textMuted,
                    strokeWidth = 1.5.dp,
                    modifier = Modifier.size(13.dp),
                )
            } else if (icon != null) {
                Icon(icon, contentDescription = null, tint = palette.textMuted, modifier = Modifier.size(16.dp))
            }
        }
        Spacer(Modifier.width(LeadGap))
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = label,
                color = palette.textSecondary,
                fontSize = DeskType.body,
                lineHeight = 18.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!detail.isNullOrBlank()) {
                Text(
                    text = " · ",
                    color = palette.textMuted,
                    fontSize = DeskType.detail,
                )
                Text(
                    text = detail,
                    color = palette.textMuted,
                    fontSize = DeskType.detail,
                    lineHeight = 18.sp,
                    fontFamily = if (detailMono) MonoFamily else null,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            trailing()
        }
        if (expanded != null) {
            Icon(
                Icons.Rounded.ExpandMore,
                contentDescription = if (expanded) "收起" else "展开",
                tint = palette.textMuted,
                modifier = Modifier
                    .padding(start = 4.dp, end = 4.dp)
                    .size(16.dp)
                    .graphicsLayer { rotationZ = if (expanded) 180f else 0f },
            )
        }
    }
}

/** 展开内容：缩进到文字起点，左边在图标列中线画一道细线。 */
@Composable
private fun ThreadBlock(content: @Composable () -> Unit) {
    val palette = LocalDeskPalette.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .drawBehind {
                val x = (LeadWidth / 2).toPx()
                drawLine(
                    color = palette.strong,
                    start = Offset(x, 2.dp.toPx()),
                    end = Offset(x, size.height - 2.dp.toPx()),
                    strokeWidth = 1.dp.toPx(),
                )
            }
            .padding(start = ThreadIndent, top = 2.dp, bottom = 6.dp),
    ) { content() }
}

/** 回复最上方的一行小字：用时 48 秒。 */
@Composable
fun TurnDurationLine(durationMs: Long) {
    if (durationMs <= 0L) return
    val palette = LocalDeskPalette.current
    Text(
        text = "用时 " + formatTurnDuration(durationMs),
        color = palette.textMuted,
        fontSize = DeskType.caption,
    )
}

/** 思考：生成时只露最新三行并跟着往上滚，结束后收成一行“思考 · 首句”，点开看全文。 */
@Composable
fun ThinkingRow(message: ChatMessage) {
    val palette = LocalDeskPalette.current
    var expanded by remember(message.id) { mutableStateOf(false) }
    var liveMs by remember(message.id) { mutableLongStateOf(message.thinkingDurationMs) }

    LaunchedEffect(message.thinkingRunning, message.thinkingDurationMs) {
        if (message.thinkingRunning) {
            val base = message.thinkingDurationMs
            val started = SystemClock.elapsedRealtime()
            while (true) {
                liveMs = base + (SystemClock.elapsedRealtime() - started)
                delay(200)
            }
        } else {
            liveMs = message.thinkingDurationMs
        }
    }

    val running = message.thinkingRunning
    val preview = remember(message.thinking) {
        message.thinking.lineSequence().map { it.trim().trimStart('#', '*', '-', ' ') }.firstOrNull { it.isNotBlank() }.orEmpty()
    }
    Column(Modifier.fillMaxWidth()) {
        ActivityLine(
            icon = Icons.Rounded.Psychology,
            label = if (running) "思考中" else "思考",
            detail = if (running) null else preview,
            expanded = if (running || message.thinking.isBlank()) null else expanded,
            onClick = if (running || message.thinking.isBlank()) null else ({ expanded = !expanded }),
            running = running,
            trailing = {
                if (liveMs > 0L) Text(formatToolDuration(liveMs), color = palette.textMuted, fontSize = DeskType.caption)
            },
        )
        if (running && message.thinking.isNotBlank()) {
            // 只露最新的三行：内容贴着底部排，超出的旧内容被裁到上方。
            ThreadBlock {
                Box(Modifier.fillMaxWidth().heightIn(max = 60.dp).clipToBounds()) {
                    Text(
                        text = message.thinking.takeLast(600),
                        color = palette.textMuted,
                        fontSize = DeskType.detail,
                        lineHeight = 20.sp,
                        modifier = Modifier.wrapContentHeight(align = Alignment.Bottom, unbounded = true),
                    )
                }
            }
        }
        SpringReveal(visible = !running && expanded) {
            ThreadBlock {
                Text(
                    text = message.thinking,
                    color = palette.textSecondary,
                    fontSize = DeskType.detail,
                    lineHeight = 20.sp,
                )
            }
        }
    }
}

/** 一轮里的工具调用：一次时直接一行，多次时先收成一行汇总，展开后每条一行。 */
@Composable
fun ToolActivity(
    messageId: String,
    tools: List<ToolCallState>,
    projectName: String,
    onOpenCode: ((String) -> Unit)?,
) {
    if (tools.isEmpty()) return
    if (tools.size == 1) {
        ToolRow(tools.first(), projectName, onOpenCode)
        return
    }
    val palette = LocalDeskPalette.current
    val active = tools.any {
        it.status == ToolCallStatus.RUNNING || it.status == ToolCallStatus.WAITING_APPROVAL || it.status == ToolCallStatus.FAILED
    }
    val running = tools.any { it.status == ToolCallStatus.RUNNING }
    var userExpanded by remember(messageId) { mutableStateOf<Boolean?>(null) }
    val expanded = userExpanded ?: active
    val totalMs = tools.sumOf { it.durationMs }
    Column(Modifier.fillMaxWidth()) {
        ActivityLine(
            icon = Icons.Rounded.DoneAll,
            label = summarizeTools(tools),
            detail = null,
            expanded = expanded,
            onClick = { userExpanded = !expanded },
            running = running,
            trailing = {
                if (!running && totalMs > 0L) Text(formatToolDuration(totalMs), color = palette.textMuted, fontSize = DeskType.caption)
            },
        )
        SpringReveal(visible = expanded) {
            ThreadBlock {
                Column(Modifier.fillMaxWidth()) {
                    tools.forEach { tool -> ToolRow(tool, projectName, onOpenCode) }
                }
            }
        }
    }
}

/** 一次工具调用：“编辑 · app/Main.kt  +12 −3”，点开是代码块。 */
@Composable
fun ToolRow(
    tool: ToolCallState,
    projectName: String,
    onOpenCode: ((String) -> Unit)?,
) {
    var expanded by remember(tool.id) { mutableStateOf(false) }
    val hasDetail = tool.diff != null || tool.result.isNotBlank() || tool.summary.isNotBlank()
    Column(Modifier.fillMaxWidth()) {
        val presentation = DshToolPresenter.describe(tool.name, tool.argumentsJson)
        ActivityLine(
            icon = toolIcon(tool.name),
            label = presentation.verb,
            detail = presentation.targetPath ?: presentation.summary.takeIf { it.isNotBlank() } ?: tool.summary.takeIf { it.isNotBlank() },
            detailMono = tool.targetPath != null,
            expanded = if (hasDetail) expanded else null,
            onClick = if (hasDetail) ({ expanded = !expanded }) else null,
            running = tool.status == ToolCallStatus.RUNNING,
            trailing = { ToolTrailing(tool) },
        )
        SpringReveal(visible = expanded && hasDetail) {
            Box(Modifier.fillMaxWidth().padding(start = ThreadIndent, top = 2.dp, bottom = 6.dp)) {
                ToolWell(tool, projectName, onOpenCode)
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
        ToolCallStatus.RUNNING -> Unit
        ToolCallStatus.SUCCESS -> Row(verticalAlignment = Alignment.CenterVertically) {
            tool.diff?.takeIf { !it.isBinary }?.let { diff ->
                Text("+${diff.added}", color = palette.cdp, fontSize = DeskType.caption, fontFamily = MonoFamily)
                Spacer(Modifier.width(4.dp))
                Text("−${diff.deleted}", color = palette.danger, fontSize = DeskType.caption, fontFamily = MonoFamily)
                Spacer(Modifier.width(8.dp))
            }
            if (tool.durationMs > 0L) {
                Text(formatToolDuration(tool.durationMs), color = palette.textMuted, fontSize = DeskType.caption)
            }
        }
    }
}

/** 浅灰圆角代码块：左上项目名，右上打开与复制，右下执行状态。 */
@Composable
private fun ToolWell(tool: ToolCallState, projectName: String, onOpenCode: ((String) -> Unit)?) {
    val palette = LocalDeskPalette.current
    val context = LocalContext.current
    val output = when {
        tool.result.isNotBlank() -> tool.result.take(4000)
        else -> tool.summary
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(palette.low)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(6.dp).background(palette.cdp, CircleShape))
            Spacer(Modifier.width(6.dp))
            Text(
                text = projectName,
                color = palette.textSecondary,
                fontSize = DeskType.caption,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            val path = tool.targetPath
            if (path != null && onOpenCode != null) {
                WellAction("打开") { onOpenCode(path) }
            }
            if (tool.diff == null && output.isNotBlank()) {
                WellAction("复制") { copyToClipboard(context, output) }
            }
        }
        if (tool.diff != null) {
            CompactDiffPreview(tool.diff, maxLines = 60)
        } else if (output.isNotBlank()) {
            Box(Modifier.fillMaxWidth().heightIn(max = 280.dp).verticalScroll(rememberScrollState())) {
                Text(
                    text = output,
                    color = if (tool.status == ToolCallStatus.FAILED) palette.danger else palette.textPrimary,
                    fontFamily = MonoFamily,
                    fontSize = DeskType.caption,
                    lineHeight = 18.sp,
                )
            }
        }
        val (statusText, statusColor) = when (tool.status) {
            ToolCallStatus.SUCCESS -> "成功" to palette.textMuted
            ToolCallStatus.FAILED -> "失败" to palette.danger
            ToolCallStatus.DENIED -> "已拒绝" to palette.textMuted
            ToolCallStatus.WAITING_APPROVAL -> "等待确认" to palette.approval
            ToolCallStatus.RUNNING -> "运行中" to palette.textMuted
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            if (tool.status == ToolCallStatus.SUCCESS) {
                Icon(Icons.Rounded.Check, contentDescription = null, tint = statusColor, modifier = Modifier.size(13.dp))
                Spacer(Modifier.width(3.dp))
            }
            Text(statusText, color = statusColor, fontSize = DeskType.caption)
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
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

/** 写入前的确认。等待时用审批色的浅底提醒，结束后只留一行结果。 */
@Composable
fun SafetyGateCard(
    gate: SafetyGateState,
    onApprove: () -> Unit,
    onDeny: () -> Unit,
) {
    val palette = LocalDeskPalette.current
    if (gate.status != GateStatus.PENDING) {
        ActivityLine(
            icon = Icons.Rounded.Shield,
            label = if (gate.status == GateStatus.APPROVED) "已允许写入" else "已拒绝写入",
            detail = gate.targetPath,
            detailMono = true,
            expanded = null,
            onClick = null,
        )
        return
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(palette.approval.copy(alpha = 0.08f))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Shield, contentDescription = null, tint = palette.approval, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
            Text("要写入这个文件吗？", color = palette.textPrimary, fontSize = DeskType.body, fontWeight = FontWeight.SemiBold)
        }
        Text(gate.targetPath, color = palette.textSecondary, fontFamily = MonoFamily, fontSize = DeskType.caption)
        if (gate.reason.isNotBlank()) {
            Text(gate.reason, color = palette.textSecondary, fontSize = DeskType.detail, lineHeight = 20.sp)
        }
        gate.diff?.let { CompactDiffPreview(it, maxLines = 70) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            GateButton("拒绝", background = palette.high, color = palette.textPrimary, onClick = onDeny, modifier = Modifier.weight(1f))
            GateButton("允许一次", background = palette.accent, color = palette.onAccent, onClick = onApprove, modifier = Modifier.weight(1f))
        }
    }
}

@Composable
fun QuestionGateCard(
    gate: QuestionGateState,
    onAnswer: (List<String>, String?) -> Unit,
    onReject: () -> Unit,
) {
    val palette = LocalDeskPalette.current
    if (gate.status != GateStatus.PENDING) {
        ActivityLine(
            icon = Icons.Rounded.HelpOutline,
            label = if (gate.status == GateStatus.APPROVED) "已回答" else "已拒绝回答",
            detail = gate.question,
            expanded = null,
            onClick = null,
        )
        return
    }
    var custom by remember(gate.eventId) { mutableStateOf("") }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(DeskRadius.card))
            .background(palette.approval.copy(alpha = 0.08f))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.HelpOutline, contentDescription = null, tint = palette.approval, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
            Text(gate.question, color = palette.textPrimary, fontSize = DeskType.body, fontWeight = FontWeight.SemiBold)
        }
        gate.detail?.takeIf { it.isNotBlank() }?.let { detail ->
            Text(detail, color = palette.textSecondary, fontSize = DeskType.detail, lineHeight = 20.sp)
        }
        if (gate.options.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                gate.options.forEach { option ->
                    GateButton(
                        text = option.label,
                        background = palette.high,
                        color = palette.textPrimary,
                        onClick = { onAnswer(listOf(option.label), null) },
                    )
                }
            }
        } else {
            BasicTextField(
                value = custom,
                onValueChange = { custom = it },
                singleLine = true,
                textStyle = TextStyle(color = palette.textPrimary, fontSize = DeskType.detail),
                cursorBrush = SolidColor(palette.accent),
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(DeskRadius.control)).background(palette.low).padding(horizontal = 10.dp, vertical = 9.dp),
                decorationBox = { inner ->
                    Box {
                        if (custom.isEmpty()) Text("输入回答", color = palette.textMuted, fontSize = DeskType.detail)
                        inner()
                    }
                },
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            GateButton("拒绝", background = palette.high, color = palette.textPrimary, onClick = onReject, modifier = Modifier.weight(1f))
            if (gate.options.isEmpty()) {
                GateButton("回答", background = palette.accent, color = palette.onAccent, onClick = {
                    if (custom.isNotBlank()) onAnswer(emptyList(), custom.trim())
                }, modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun GateButton(text: String, background: Color, color: Color, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .heightIn(min = 40.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(background)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = color, fontSize = DeskType.body, fontWeight = FontWeight.SemiBold) }
}

private fun toolVerb(name: String): String = when (name) {
    "bash", "pwsh", "terminal" -> "运行"
    "read" -> "读取"
    "write" -> "写入"
    "edit", "str_replace_editor" -> "编辑"
    "grep", "glob" -> "搜索"
    "web_search" -> "搜索网页"
    "web_fetch" -> "打开网页"
    "todo_write" -> "更新计划"
    else -> name.ifBlank { "调用工具" }
}

private fun toolIcon(name: String): ImageVector = when (name) {
    "bash", "pwsh", "terminal" -> Icons.Rounded.Terminal
    "read", "read_image" -> Icons.Rounded.Description
    "write", "edit", "str_replace_editor" -> Icons.Rounded.Edit
    "grep", "glob" -> Icons.Rounded.Search
    "web_search", "web_fetch" -> Icons.Rounded.Language
    "todo_write" -> Icons.Rounded.DoneAll
    else -> Icons.Rounded.Terminal
}

/** 汇总一轮里的工具调用；DSH 的命令工具显示成“执行了 N 条命令”。 */
private fun summarizeTools(tools: List<ToolCallState>): String {
    val verbs = tools.map { DshToolPresenter.describe(it.name, it.argumentsJson).verb }
    val commands = verbs.count { it == "运行" }
    val edits = verbs.count { it == "编辑" || it == "写入" }
    val searches = verbs.count { it == "搜索" || it == "搜索网页" || it == "打开网页" }
    val others = tools.size - commands - edits - searches
    val parts = mutableListOf<String>()
    if (commands > 0) parts += "执行了 $commands 条命令"
    if (edits > 0) parts += "修改了 $edits 个文件"
    if (searches > 0) parts += "搜索了 $searches 次"
    if (others > 0) parts += "调用了 $others 个工具"
    return parts.joinToString("，")
}

private fun formatToolDuration(ms: Long): String = when {
    ms < 100L -> "不到 0.1 秒"
    ms < 10_000L -> String.format(Locale.US, "%.1f 秒", ms / 1000f)
    else -> formatTurnDuration(ms)
}

private fun formatTurnDuration(ms: Long): String {
    val seconds = (ms / 1000L).coerceAtLeast(1L)
    return if (seconds < 60L) "$seconds 秒" else "${seconds / 60L} 分 ${seconds % 60L} 秒"
}

private fun copyToClipboard(context: Context, text: String) {
    val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    manager.setPrimaryClip(ClipData.newPlainText("DeskOne", text))
}
