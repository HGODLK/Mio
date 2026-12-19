package com.deskone.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.deskone.core.model.ToolCallState
import com.deskone.core.model.ToolCallStatus
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import org.json.JSONObject

@Composable
internal fun DelegateCard(tool: ToolCallState, trailing: @Composable () -> Unit) {
    val palette = LocalDeskPalette.current
    val args = remember(tool.argumentsJson) { runCatching { JSONObject(tool.argumentsJson) }.getOrDefault(JSONObject()) }
    var expanded by remember(tool.id) { mutableStateOf(false) }
    val name = listOf("nickname", "name", "kind", "subagent_type", "agent_type", "agentId")
        .firstNotNullOfOrNull { args.optString(it).takeIf(String::isNotBlank) } ?: "任务"
    val status = when (tool.status) {
        ToolCallStatus.SUCCESS -> "已完成"
        ToolCallStatus.RUNNING -> "运行中"
        ToolCallStatus.WAITING_APPROVAL -> "等待确认"
        ToolCallStatus.DENIED -> "已拒绝"
        ToolCallStatus.FAILED -> "失败"
        ToolCallStatus.INTERRUPTED -> "已中断"
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(14.dp))
        .background(palette.low).clickable { expanded = !expanded }.padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("子 Agent · $name", Modifier.weight(1f), color = palette.textPrimary, fontSize = DeskType.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(status, color = if (tool.status == ToolCallStatus.FAILED) palette.danger else palette.accent, fontSize = DeskType.caption)
            trailing()
            Text(if (expanded) "收起" else "详情", color = palette.textMuted, fontSize = DeskType.caption)
        }
        val description = args.optString("description").ifBlank { args.optString("prompt").ifBlank { tool.summary } }
        if (description.isNotBlank()) Text(description, color = palette.textSecondary, fontSize = DeskType.detail,
            maxLines = if (expanded) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis)
        val toolName = args.optString("lastTool")
        if (toolName.isNotBlank()) Text("最近调用 · $toolName", color = palette.textMuted, fontSize = DeskType.caption)
        ProcessReveal(expanded) {
            val detail = listOf(args.optString("model"), args.optString("prompt").takeUnless { it == description }.orEmpty(), tool.result)
                .filter(String::isNotBlank).joinToString("\n\n")
            SelectionContainer {
                Text(detail.ifBlank { "暂无更多返回内容" }, color = palette.textSecondary, fontSize = DeskType.detail)
            }
        }
    }
}
