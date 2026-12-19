package com.deskone.ui.chat

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.deskone.theme.LocalDeskPalette

/** 过程区折叠容器：高度可中断地展开 / 收起，收起后不组合内容；首次入场由阶段头与各块自己负责。 */
@Composable
internal fun ProcessReveal(expanded: Boolean, content: @Composable ColumnScope.() -> Unit) {
    ChatReveal(visible = expanded) { Column(content = content) }
}

/**
 * 单个阶段自己的“思考与 x 次工具调用”折叠头：只统计本阶段的思考段与工具调用次数，独立展开 / 收起。
 * 与思考 / 工具行共用 ProcessHeaderRow，左侧图标、标题、箭头槽完全同规格，箭头中心落在同一条右侧基准线。
 * “展开/收起”提示放在摘要槽，右侧仍只保留耗时空槽（此处无耗时）与箭头槽。
 *
 * 运行 → 完成时只过渡标题色、图标与浅底色，行高和槽位不变：不收起高度、不顶动滚动，也不闪一下。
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
    val titleColor by animateColorAsState(
        targetValue = if (running) palette.textPrimary else palette.textSecondary,
        animationSpec = tween(ChatEntranceMillis, easing = ChatMotionEase),
        label = "阶段标题颜色",
    )
    ProcessHeaderRow(
        title = summary,
        modifier = modifier,
        leading = {
            // 图标槽宽度固定，运行中的旋转圆与完成后的层叠图标交叉淡换，不改变行高与右侧基准线。
            Crossfade(
                targetState = running,
                animationSpec = tween(ChatStateFadeMillis, easing = ChatMotionEase),
                label = "阶段运行状态",
            ) { isRunning ->
                if (isRunning) {
                    CircularProgressIndicator(color = palette.accent, strokeWidth = 1.5.dp, modifier = Modifier.size(13.dp))
                } else {
                    Icon(
                        Icons.Rounded.Layers,
                        contentDescription = null,
                        tint = palette.textMuted,
                        modifier = Modifier.size(ProcessMetrics.IconSize),
                    )
                }
            }
        },
        titleColor = titleColor,
        titleWeight = if (running) FontWeight.Medium else FontWeight.Normal,
        summary = if (expanded) "收起" else "展开",
        expanded = expanded,
        onToggle = onToggle,
        containerColor = palette.low.copy(alpha = 0.72f),
        expandDescription = "展开本阶段思考与工具",
        collapseDescription = "收起本阶段思考与工具",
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
