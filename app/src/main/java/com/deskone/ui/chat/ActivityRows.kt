package com.deskone.ui.chat

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.HelpOutline
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deskone.core.model.DiffLineType
import com.deskone.core.model.GateStatus
import com.deskone.core.model.QuestionGateState
import com.deskone.core.model.SafetyGateState
import com.deskone.core.model.FileDiff
import com.deskone.theme.DeskRadius
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import com.deskone.theme.MonoFamily
import com.deskone.ui.components.CompactDiffPreview
import java.util.Locale

/*
 * 对话过程记录的基础行：左侧 24dp 图标列、间隔 8dp、展开内容沿同一列画引导线。
 * 思考与工具各自拆在独立文件里，本文件只保留共用原语和审批/提问卡片。
 */

internal val LeadWidth = 24.dp
internal val LeadGap = 8.dp
internal val RowMinHeight = 32.dp
internal val ThreadIndent = LeadWidth + LeadGap

/** 一行过程记录：图标 · 动词 · 摘要 …… 右侧状态 ⌄ */
@Composable
internal fun ActivityLine(
    icon: ImageVector?,
    label: String,
    detail: String?,
    expanded: Boolean?,
    onClick: (() -> Unit)?,
    running: Boolean = false,
    detailMono: Boolean = false,
    detailClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val palette = LocalDeskPalette.current
    val activityTint by androidx.compose.animation.animateColorAsState(
        if (running) palette.accentSoft else Color.Transparent,
        com.deskone.motion.deskTween(220), label = "过程高亮",
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = RowMinHeight)
            .clip(RoundedCornerShape(8.dp)).background(activityTint)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(LeadWidth), contentAlignment = Alignment.Center) {
            if (running) {
                CircularProgressIndicator(color = palette.accent, strokeWidth = 1.5.dp, modifier = Modifier.size(13.dp))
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
                Text(" · ", color = palette.textMuted, fontSize = DeskType.detail)
                Text(
                    text = detail,
                    color = if (detailClick != null) palette.textSecondary else palette.textMuted,
                    fontSize = DeskType.detail,
                    lineHeight = 18.sp,
                    fontFamily = if (detailMono) MonoFamily else null,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false).then(
                        if (detailClick != null) Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = detailClick) else Modifier,
                    ),
                )
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            trailing()
        }
        if (expanded != null) {
            val angle = androidx.compose.animation.core.animateFloatAsState(
                if (expanded) 180f else 0f, com.deskone.motion.deskTween(180), label = "过程展开",
            )
            Icon(
                Icons.Rounded.ExpandMore,
                contentDescription = if (expanded) "收起" else "展开",
                tint = palette.textMuted,
                modifier = Modifier
                    .padding(start = 4.dp, end = 4.dp)
                    .size(16.dp)
                    .graphicsLayer { rotationZ = angle.value },
            )
        }
    }
}

/** 展开内容：缩进到文字起点，左边在图标列中线画一道细线。 */
@Composable
internal fun ThreadBlock(content: @Composable () -> Unit) {
    val palette = LocalDeskPalette.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .drawBehind {
                val x = (LeadWidth / 2).toPx()
                drawLine(palette.strong, Offset(x, 2.dp.toPx()), Offset(x, size.height - 2.dp.toPx()), strokeWidth = 1.dp.toPx())
            }
            .padding(start = ThreadIndent, top = 2.dp, bottom = 6.dp),
    ) { content() }
}

/** 回复最上方的一行小字：用时 48 秒。 */
@Composable
fun TurnDurationLine(durationMs: Long) {
    if (durationMs <= 0L) return
    Text("用时 " + formatTurnDuration(durationMs), color = LocalDeskPalette.current.textMuted, fontSize = DeskType.caption)
}

/** 写入前的确认。等待时用审批色的浅底提醒，结束后只留一行结果。 */
@Composable
fun SafetyGateCard(gate: SafetyGateState, onApprove: () -> Unit, onDeny: () -> Unit) {
    val palette = LocalDeskPalette.current
    if (gate.status != GateStatus.PENDING) {
        ActivityLine(
            icon = Icons.Rounded.Shield,
            label = if (gate.status == GateStatus.APPROVED) "已允许写入" else "已拒绝写入",
            detail = gate.targetPath, detailMono = true, expanded = null, onClick = null,
        )
        return
    }
    Column(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(palette.approval.copy(alpha = 0.08f)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Shield, contentDescription = null, tint = palette.approval, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
            Text("要执行这个操作吗？", color = palette.textPrimary, fontSize = DeskType.body, fontWeight = FontWeight.SemiBold)
        }
        gate.targetPath.takeIf { it.isNotBlank() }?.let { Text(it, color = palette.textSecondary, fontFamily = MonoFamily, fontSize = DeskType.caption) }
        if (gate.reason.isNotBlank()) Text(gate.reason, color = palette.textSecondary, fontSize = DeskType.detail, lineHeight = 20.sp)
        gate.diff?.let { CompactDiffPreview(it, maxLines = 70) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            GateButton("拒绝", palette.high, palette.textPrimary, onDeny, Modifier.weight(1f))
            GateButton("允许一次", palette.accent, palette.onAccent, onApprove, Modifier.weight(1f))
        }
    }
}

@Composable
fun QuestionGateCard(gate: QuestionGateState, onAnswer: (List<String>, String?) -> Unit, onReject: () -> Unit) {
    val palette = LocalDeskPalette.current
    if (gate.status != GateStatus.PENDING) {
        ActivityLine(
            icon = Icons.Rounded.HelpOutline,
            label = if (gate.status == GateStatus.APPROVED) "已回答" else "已拒绝回答",
            detail = gate.question, expanded = null, onClick = null,
        )
        return
    }
    var custom by remember(gate.eventId) { mutableStateOf("") }
    Column(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(DeskRadius.card)).background(palette.approval.copy(alpha = 0.08f)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.HelpOutline, contentDescription = null, tint = palette.approval, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
            Text(gate.question, color = palette.textPrimary, fontSize = DeskType.body, fontWeight = FontWeight.SemiBold)
        }
        gate.detail?.takeIf { it.isNotBlank() }?.let { Text(it, color = palette.textSecondary, fontSize = DeskType.detail, lineHeight = 20.sp) }
        if (gate.options.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                gate.options.forEach { option ->
                    GateButton(option.label, palette.high, palette.textPrimary, { onAnswer(listOf(option.label), null) })
                }
            }
        } else {
            BasicTextField(
                value = custom, onValueChange = { custom = it }, singleLine = true,
                textStyle = TextStyle(color = palette.textPrimary, fontSize = DeskType.detail), cursorBrush = SolidColor(palette.accent),
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(DeskRadius.control)).background(palette.low).padding(horizontal = 10.dp, vertical = 9.dp),
                decorationBox = { inner -> Box { if (custom.isEmpty()) Text("输入回答", color = palette.textMuted, fontSize = DeskType.detail); inner() } },
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            GateButton("拒绝", palette.high, palette.textPrimary, onReject, Modifier.weight(1f))
            if (gate.options.isEmpty()) {
                GateButton("回答", palette.accent, palette.onAccent, {
                    if (custom.isNotBlank()) onAnswer(emptyList(), custom.trim())
                }, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun GateButton(text: String, background: Color, color: Color, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.heightIn(min = 40.dp).clip(RoundedCornerShape(12.dp)).background(background).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = color, fontSize = DeskType.body, fontWeight = FontWeight.SemiBold) }
}

internal fun formatToolDuration(ms: Long): String = when {
    ms < 100L -> "不到 0.1 秒"
    ms < 10_000L -> String.format(Locale.US, "%.1f 秒", ms / 1000f)
    else -> formatTurnDuration(ms)
}

internal fun formatTurnDuration(ms: Long): String {
    val seconds = (ms / 1000L).coerceAtLeast(1L)
    return if (seconds < 60L) "$seconds 秒" else "${seconds / 60L} 分 ${seconds % 60L} 秒"
}

internal fun copyToClipboard(context: Context, text: String) {
    val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    manager.setPrimaryClip(ClipData.newPlainText("DeskOne", text))
}
