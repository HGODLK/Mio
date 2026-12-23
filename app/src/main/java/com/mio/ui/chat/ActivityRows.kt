package com.mio.ui.chat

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.HelpOutline
import androidx.compose.material.icons.rounded.Shield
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mio.core.model.GateStatus
import com.mio.core.model.QuestionGateState
import com.mio.core.model.SafetyGateState
import com.mio.theme.DeskRadius
import com.mio.theme.DeskType
import com.mio.theme.LocalDeskPalette
import com.mio.theme.MonoFamily
import com.mio.ui.components.CompactDiffPreview

/*
 * 对话过程记录的共用原语：用时行、审批/提问卡片与剪贴板工具。
 * 过程行本体（思考、工具、汇总、子 Agent、图片查看）统一由 ProcessHeaderRow 排版并拆在各自文件里。
 */

/** 回复最上方的一行小字：用时 48 秒。 */
@Composable
fun TurnDurationLine(durationMs: Long) {
    if (durationMs <= 0L) return
    Text("用时 " + formatTurnDuration(durationMs), color = LocalDeskPalette.current.textMuted, fontSize = DeskType.caption)
}

/** 写入前的确认。等待时用审批色的浅底提醒，结束后只留一行与过程头同规格的结果行。 */
@Composable
fun SafetyGateCard(gate: SafetyGateState, onApprove: () -> Unit, onDeny: () -> Unit) {
    val palette = LocalDeskPalette.current
    // 等待处理 → 已处理：旧卡片淡出并收回高度，结果行淡入，避免硬切顶动列表。
    ChatStateSwap(showPrimary = gate.status == GateStatus.PENDING, label = "审批卡片收起") { pending ->
        if (!pending) {
            ProcessHeaderRow(
                title = if (gate.status == GateStatus.APPROVED) "已允许写入" else "已拒绝写入",
                leading = { Icon(Icons.Rounded.Shield, contentDescription = null, tint = palette.textMuted, modifier = Modifier.size(ProcessMetrics.IconSize)) },
                summary = gate.targetPath,
                summaryMono = true,
                expandable = false,
            )
        } else {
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
                com.mio.ui.permission.GateSessionRow(gate.id)
            }
        }
    }
}

@Composable
fun QuestionGateCard(gate: QuestionGateState, onAnswer: (List<String>, String?) -> Unit, onReject: () -> Unit) {
    val palette = LocalDeskPalette.current
    // 回答 / 拒绝后同样收起为一行结果，和审批卡片保持一致的退让节奏。
    ChatStateSwap(showPrimary = gate.status == GateStatus.PENDING, label = "提问卡片收起") { pending ->
        if (!pending) {
            ProcessHeaderRow(
                title = if (gate.status == GateStatus.APPROVED) "已回答" else "已拒绝回答",
                leading = { Icon(Icons.Rounded.HelpOutline, contentDescription = null, tint = palette.textMuted, modifier = Modifier.size(ProcessMetrics.IconSize)) },
                summary = gate.question,
                expandable = false,
            )
        } else {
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
                        textStyle = TextStyle(fontFamily = com.mio.theme.SarasaUi, color = palette.textPrimary, fontSize = DeskType.detail), cursorBrush = SolidColor(palette.accent),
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
    }
}

@Composable
private fun GateButton(text: String, background: Color, color: Color, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.heightIn(min = 40.dp).clip(RoundedCornerShape(12.dp)).background(background).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = color, fontSize = DeskType.body, fontWeight = FontWeight.SemiBold) }
}

internal fun copyToClipboard(context: Context, text: String) {
    val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    manager.setPrimaryClip(ClipData.newPlainText("Mio", text))
}
