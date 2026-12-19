package com.deskone.ui.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.deskone.theme.LocalDeskPalette
import com.deskone.ui.components.SpringReveal

@Composable
internal fun ProcessReveal(expanded: Boolean, animateEntry: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    var entered by remember { mutableStateOf(!animateEntry) }
    LaunchedEffect(Unit) { entered = true }
    SpringReveal(expanded && entered) { Column(content = content) }
}

/**
 * 当前一轮思考过程与工具调用的总开关：点击可一键收起或展开本轮全部过程内容。
 * 与思考/工具行共用 ProcessHeaderRow，左侧图标、标题、箭头槽完全同规格，箭头中心落在同一条右侧基准线。
 * “展开/收起”提示放在摘要槽，右侧仍只保留耗时空槽（此处无耗时）与箭头槽。
 */
@Composable
internal fun TurnProcessToggleRow(
    reasoningCount: Int,
    toolCount: Int,
    running: Boolean,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalDeskPalette.current
    val summary = buildProcessSummary(reasoningCount, toolCount, running)
    ProcessHeaderRow(
        title = summary,
        modifier = modifier,
        leading = {
            if (running) {
                CircularProgressIndicator(color = palette.accent, strokeWidth = 1.5.dp, modifier = Modifier.size(13.dp))
            } else {
                Icon(Icons.Rounded.Layers, contentDescription = null, tint = palette.textMuted, modifier = Modifier.size(ProcessMetrics.IconSize))
            }
        },
        titleColor = if (running) palette.textPrimary else palette.textSecondary,
        titleWeight = if (running) FontWeight.Medium else FontWeight.Normal,
        summary = if (expanded) "收起" else "展开",
        expanded = expanded,
        onToggle = onToggle,
        containerColor = palette.low.copy(alpha = 0.72f),
        expandDescription = "展开本轮思考与工具",
        collapseDescription = "收起本轮思考与工具",
    )
}

internal fun buildProcessSummary(reasoningCount: Int, toolCount: Int, running: Boolean): String = when {
    running && reasoningCount > 0 && toolCount > 0 -> "正在思考 · 已调用 $toolCount 个工具"
    running && toolCount > 0 -> "正在执行工具（$toolCount）"
    running -> "正在思考"
    reasoningCount > 0 && toolCount > 0 -> "思考与 $toolCount 次工具调用"
    toolCount > 0 -> "调用了 $toolCount 个工具"
    reasoningCount > 1 -> "思考过程（$reasoningCount 段）"
    else -> "思考过程"
}
