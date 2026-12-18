package com.deskone.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandMore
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deskone.core.model.GateStatus
import com.deskone.core.model.SafetyGateState
import com.deskone.core.model.ToolCallState
import com.deskone.core.model.ToolCallStatus
import com.deskone.theme.LocalDeskPalette
import com.deskone.theme.MonoFamily
import com.deskone.ui.components.CompactDiffPreview
import com.deskone.ui.components.SpringReveal
import com.deskone.theme.DeskType

@Composable
fun ToolCallCard(
    tool: ToolCallState,
    onOpenCode: ((String) -> Unit)? = null,
) {
    val palette = LocalDeskPalette.current
    var expanded by remember(tool.id) {
        mutableStateOf(tool.diff != null || tool.status == ToolCallStatus.FAILED || tool.status == ToolCallStatus.WAITING_APPROVAL)
    }
    val stateColor = when (tool.status) {
        ToolCallStatus.SUCCESS -> palette.cdp
        ToolCallStatus.FAILED -> palette.danger
        ToolCallStatus.DENIED -> palette.approval
        ToolCallStatus.WAITING_APPROVAL, ToolCallStatus.RUNNING -> palette.accent
    }
    val stateGlyph = when (tool.status) {
        ToolCallStatus.SUCCESS -> "✓"
        ToolCallStatus.FAILED -> "×"
        ToolCallStatus.DENIED -> "⊘"
        ToolCallStatus.WAITING_APPROVAL, ToolCallStatus.RUNNING -> "…"
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(palette.low)
            .border(
                1.dp,
                if (tool.status == ToolCallStatus.WAITING_APPROVAL) palette.approval.copy(alpha = 0.55f) else palette.subtle,
                RoundedCornerShape(12.dp),
            ),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stateGlyph, color = stateColor, fontSize = DeskType.detail, fontWeight = FontWeight.Bold, modifier = Modifier.width(16.dp))
            Box(
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(palette.high).padding(horizontal = 6.dp, vertical = 2.dp),
            ) {
                Text(
                    text = if (tool.diff != null) "DIFF" else tool.name.uppercase().take(8),
                    color = palette.textSecondary,
                    fontFamily = MonoFamily,
                    fontSize = DeskType.micro,
                    fontWeight = FontWeight.Bold,
                )
            }
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = buildString {
                        append(tool.name)
                        tool.targetPath?.let { append(" · `$it`") }
                    },
                    color = palette.textPrimary,
                    fontSize = DeskType.detail,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (tool.summary.isNotBlank()) {
                    Text(tool.summary, color = palette.textMuted, fontSize = DeskType.caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (tool.targetPath != null && onOpenCode != null) {
                Text(
                    text = "定位代码 →",
                    color = palette.accent,
                    fontSize = DeskType.caption,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onOpenCode(tool.targetPath) }
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                )
            }
            Icon(
                Icons.Rounded.ExpandMore,
                contentDescription = null,
                tint = palette.textMuted,
                modifier = Modifier.size(16.dp).graphicsLayer { rotationZ = if (expanded) 180f else 0f },
            )
        }
        SpringReveal(visible = expanded) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                if (tool.argumentsJson.isNotBlank()) {
                    Text(
                        text = "IN  ${tool.argumentsJson.take(900)}",
                        color = palette.textMuted,
                        fontFamily = MonoFamily,
                        fontSize = DeskType.caption,
                        lineHeight = 18.sp,
                    )
                }
                tool.diff?.let { CompactDiffPreview(it, maxLines = 60) }
                if (tool.result.isNotBlank()) {
                    Text(
                        text = "OUT ${tool.result.take(1800)}",
                        color = if (tool.status == ToolCallStatus.FAILED) palette.danger else palette.textSecondary,
                        fontFamily = MonoFamily,
                        fontSize = DeskType.caption,
                        lineHeight = 18.sp,
                    )
                }
            }
        }
    }
}

@Composable
fun SafetyGateCard(
    gate: SafetyGateState,
    onApprove: () -> Unit,
    onDeny: () -> Unit,
) {
    val palette = LocalDeskPalette.current
    val pending = gate.status == GateStatus.PENDING
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(palette.container)
            .border(1.dp, if (pending) palette.approval else palette.subtle, RoundedCornerShape(12.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Shield, contentDescription = null, tint = if (pending) palette.approval else palette.textMuted, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(7.dp))
            Box(Modifier.clip(RoundedCornerShape(8.dp)).background(palette.approval.copy(alpha = 0.16f)).padding(horizontal = 6.dp, vertical = 2.dp)) {
                Text("SafetyGate", color = palette.approval, fontSize = DeskType.micro, fontFamily = MonoFamily, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.width(8.dp))
            Text("写入权限审批", color = palette.textPrimary, fontSize = DeskType.detail, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            if (!pending) {
                Text(
                    if (gate.status == GateStatus.APPROVED) "已允许" else "已拒绝",
                    color = if (gate.status == GateStatus.APPROVED) palette.cdp else palette.danger,
                    fontSize = DeskType.caption,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        Text(gate.toolName + " · " + gate.targetPath, color = palette.textSecondary, fontFamily = MonoFamily, fontSize = DeskType.caption)
        Text(gate.reason, color = palette.textSecondary, fontSize = DeskType.detail, lineHeight = 20.sp)
        gate.diff?.let { CompactDiffPreview(it, maxLines = 70) }
        if (pending) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(palette.low)
                        .clickable(onClick = onDeny)
                        .padding(vertical = 9.dp),
                    contentAlignment = Alignment.Center,
                ) { Text("拒绝", color = palette.textPrimary, fontSize = DeskType.detail, fontWeight = FontWeight.Medium) }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(palette.accent)
                        .clickable(onClick = onApprove)
                        .padding(vertical = 9.dp),
                    contentAlignment = Alignment.Center,
                ) { Text("允许一次", color = palette.onAccent, fontSize = DeskType.detail, fontWeight = FontWeight.SemiBold) }
            }
        }
    }
}