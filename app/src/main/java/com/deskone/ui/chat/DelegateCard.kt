package com.deskone.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deskone.core.model.ToolCallState
import com.deskone.core.model.ToolCallStatus
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import org.json.JSONObject

/**
 * 子 Agent 过程行：头部走统一的 ProcessHeaderRow（标题“子 Agent”+ 名称摘要 + 状态/耗时 + 箭头），
 * 正文保留描述摘要（收起时最多两行）、最近调用，以及展开后的模型/完整提示词/返回内容。
 */
@Composable
internal fun DelegateCard(tool: ToolCallState, indented: Boolean = false) {
    val palette = LocalDeskPalette.current
    val args = remember(tool.argumentsJson) { runCatching { JSONObject(tool.argumentsJson) }.getOrDefault(JSONObject()) }
    var expanded by remember(tool.id) { mutableStateOf(false) }
    val name = listOf("nickname", "name", "kind", "subagent_type", "agent_type", "agentId")
        .firstNotNullOfOrNull { args.optString(it).takeIf(String::isNotBlank) } ?: "任务"
    val description = remember(args, tool.summary) {
        args.optString("description").ifBlank { args.optString("prompt").ifBlank { tool.summary } }
    }
    val toolName = args.optString("lastTool")
    val detail = remember(args, tool.result, description) {
        listOf(args.optString("model"), args.optString("prompt").takeUnless { it == description }.orEmpty(), tool.result)
            .filter(String::isNotBlank).joinToString("\n\n")
    }
    val liveMs = rememberToolLiveDuration(tool)
    val running = tool.status == ToolCallStatus.RUNNING
    val detailIndent = processDetailIndent(indented)
    val visibleDiff = tool.diff?.takeIf { !it.isBinary && tool.status == ToolCallStatus.SUCCESS }

    Column(Modifier.fillMaxWidth()) {
        ProcessHeaderRow(
            title = "子 Agent",
            leading = {
                Icon(
                    Icons.Rounded.SmartToy,
                    contentDescription = null,
                    tint = if (running) palette.accent else palette.textMuted,
                    modifier = Modifier.size(ProcessMetrics.IconSize),
                )
            },
            indented = indented,
            summary = name,
            titleColor = palette.textPrimary,
            status = delegateStatusLabel(tool.status),
            duration = toolDurationText(tool.status, tool.durationMs, liveMs),
            diffAdded = visibleDiff?.added,
            diffDeleted = visibleDiff?.deleted,
            expanded = expanded,
            onToggle = { expanded = !expanded },
            expandDescription = "展开子 Agent 详情",
            collapseDescription = "收起子 Agent 详情",
        )
        if (description.isNotBlank() || toolName.isNotBlank()) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(start = detailIndent, end = ProcessMetrics.EndMargin, top = 2.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                if (description.isNotBlank()) {
                    Text(
                        text = description,
                        color = palette.textSecondary,
                        fontSize = DeskType.detail,
                        lineHeight = 19.sp,
                        maxLines = if (expanded) Int.MAX_VALUE else 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (toolName.isNotBlank()) {
                    Text("最近调用 · $toolName", color = palette.textMuted, fontSize = DeskType.caption)
                }
            }
        }
        ProcessReveal(expanded) {
            Box(
                Modifier.fillMaxWidth().padding(start = detailIndent, end = ProcessMetrics.EndMargin, top = 4.dp, bottom = 4.dp),
            ) {
                SelectionContainer {
                    Text(
                        text = detail.ifBlank { "暂无更多返回内容" },
                        color = palette.textSecondary,
                        fontSize = DeskType.detail,
                        lineHeight = 20.sp,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                            .background(palette.low.copy(alpha = 0.55f)).padding(horizontal = 12.dp, vertical = 10.dp),
                    )
                }
            }
        }
    }
}
