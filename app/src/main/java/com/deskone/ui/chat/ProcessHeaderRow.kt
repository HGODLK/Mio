package com.deskone.ui.chat

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.animation.animateContentSize
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deskone.core.model.ToolCallState
import com.deskone.core.model.ToolCallStatus
import com.deskone.motion.deskTween
import com.deskone.theme.LocalDeskPalette
import com.deskone.theme.MonoFamily
import java.util.Locale

/*
 * 对话过程区的统一过程头：思考、工具/命令、工具组汇总、子 Agent、图片查看结果都走 ProcessHeaderRow。
 *
 * 一行固定为四段：
 *   [左侧图标槽（可选子级缩进）] [标题 + 摘要 weight(1f)] [状态/差异/耗时（不压缩）] [28dp 箭头槽 + 4dp 右外边距]
 *
 * 关键约束：子级缩进只包裹左侧图标与间距，右侧耗时与箭头始终贴整行右缘，
 * 所以顶层行、分组内子行、子 Agent 行的箭头中心 X 完全一致（误差 0dp）。
 * 不可展开的行、没有耗时的行仍保留等宽空槽位，避免同一列出现漂移。
 */

/** 过程行统一尺寸与字号。所有过程头共用这一组参数，调用处不再手写零散数值。 */
internal object ProcessMetrics {
    /** 行最小高度。 */
    val RowMinHeight: Dp = 32.dp
    /** 普通过程图标尺寸。 */
    val IconSize: Dp = 16.dp
    /** 左侧图标槽宽度，图标在槽内居中。 */
    val IconSlotWidth: Dp = 20.dp
    /** 图标槽与标题文字间距。 */
    val IconTextGap: Dp = 6.dp
    /** 子项目左缩进：只缩进左侧图标与文字，不缩进右侧耗时和箭头。 */
    val ChildIndent: Dp = 28.dp
    /** 行的右外边距（箭头槽之后）。 */
    val EndMargin: Dp = 4.dp
    /** 箭头点击区域。 */
    val ChevronHitSize: Dp = 28.dp
    /** 箭头图标尺寸。 */
    val ChevronIconSize: Dp = 16.dp
    /** 耗时与箭头之间的间距。 */
    val DurationGap: Dp = 4.dp
    /** 耗时槽最小宽度：不同长度的耗时共用右对齐基线，短耗时不抖动，长耗时按内容伸展且不压缩。 */
    val DurationMinWidth: Dp = 44.dp
    /** 标题字号，对应 DeskType.body。 */
    val TitleSize: TextUnit = 14.sp
    /** 摘要字号，对应 DeskType.detail。 */
    val SummarySize: TextUnit = 13.sp
    /** 耗时字号，对应 DeskType.caption。 */
    val DurationSize: TextUnit = 12.sp
    /** 箭头展开/收起旋转时长（毫秒）。 */
    const val ChevronDurationMillis: Int = 180
}

/** 标题与摘要之间的分隔符。 */
internal const val ProcessSummarySeparator: String = " · "

/** 单行摘要的硬上限（按码点计）；真正的视觉省略由 Text(maxLines = 1, Ellipsis) 完成。 */
internal const val ProcessSummaryHardLimit: Int = 240

/**
 * 一行过程头各槽位相对整行左缘的位置（dp）。
 * 只依赖行宽与是否子级，与标题、摘要、耗时内容无关。
 */
internal data class ProcessHeaderSlots(
    /** 左侧图标槽起点。 */
    val leadingStart: Dp,
    /** 当前层级图标中心 X：展开详情引导线沿这条线绘制。 */
    val iconCenter: Dp,
    /** 标题文字起点（图标槽 + 间距）。 */
    val textStart: Dp,
    /** 耗时槽右缘：箭头槽左侧 [ProcessMetrics.DurationGap]。 */
    val durationEnd: Dp,
    /** 箭头槽左缘。 */
    val chevronSlotStart: Dp,
    /** 箭头中心 X：所有层级共用的垂直基准线。 */
    val chevronCenter: Dp,
) {
    /** 箭头点击区右缘。 */
    val chevronSlotEnd: Dp get() = chevronSlotStart + ProcessMetrics.ChevronHitSize
}

/** 当前层级图标列中线相对整行左缘的 X（dp），展开详情的引导线沿这条中线绘制。 */
internal fun processIconCenterX(indented: Boolean = false): Dp =
    (if (indented) ProcessMetrics.ChildIndent else 0.dp) + ProcessMetrics.IconSlotWidth / 2

/**
 * 推导过程头各槽位位置。Compose 侧的 Row 按同一套规则排布：
 * 左侧缩进只包裹图标与间距；文本占剩余宽度；状态/耗时按内容测量不参与压缩；箭头槽固定 28dp 加 4dp 右外边距。
 */
internal fun processHeaderSlots(rowWidth: Dp, indented: Boolean = false): ProcessHeaderSlots {
    val leadingStart = if (indented) ProcessMetrics.ChildIndent else 0.dp
    val textStart = leadingStart + ProcessMetrics.IconSlotWidth + ProcessMetrics.IconTextGap
    val chevronSlotStart = rowWidth - ProcessMetrics.EndMargin - ProcessMetrics.ChevronHitSize
    val chevronCenter = chevronSlotStart + ProcessMetrics.ChevronHitSize / 2
    val durationEnd = chevronSlotStart - ProcessMetrics.DurationGap
    return ProcessHeaderSlots(
        leadingStart = leadingStart,
        iconCenter = processIconCenterX(indented),
        textStart = textStart,
        durationEnd = durationEnd,
        chevronSlotStart = chevronSlotStart,
        chevronCenter = chevronCenter,
    )
}

/** 过程详情内容的左缩进：顶层行 28dp；子级行在其基础上再加 28dp。 */
internal fun processDetailIndent(indented: Boolean = false): Dp =
    if (indented) ProcessMetrics.ChildIndent * 2 else ProcessMetrics.ChildIndent

/**
 * 把任意多行文本压成一行摘要：合并连续空白、去掉首尾空白；纯空白返回空串。
 * 摘要只保留单行，换行不会把过程头撑高。
 */
internal fun normalizeProcessSummary(raw: String?): String {
    if (raw.isNullOrEmpty()) return ""
    val builder = StringBuilder(raw.length)
    var pendingSpace = false
    raw.forEach { ch ->
        if (ch.isWhitespace()) {
            pendingSpace = builder.isNotEmpty()
        } else {
            if (pendingSpace) builder.append(' ')
            builder.append(ch)
            pendingSpace = false
        }
    }
    return builder.toString()
}

/**
 * 先压成单行，再按码点截断到 [maxCodePoints] 以内，超出时保留前面的码点并追加省略号。
 * 按码点截断不会拆开代理对（emoji 等），渲染层随后仍以单行省略号做视觉截断。
 */
internal fun elideProcessSummary(raw: String?, maxCodePoints: Int = ProcessSummaryHardLimit): String {
    val oneLine = normalizeProcessSummary(raw)
    if (maxCodePoints <= 0) return ""
    if (oneLine.codePointCount(0, oneLine.length) <= maxCodePoints) return oneLine
    val keep = (maxCodePoints - 1).coerceAtLeast(0)
    val end = oneLine.offsetByCodePoints(0, keep)
    return oneLine.substring(0, end).trimEnd() + "…"
}

/** 工具/思考耗时的紧凑格式：0.1 秒精度，10 秒以内保留一位小数，10 秒以上取整到秒。 */
internal fun formatToolDuration(ms: Long): String = when {
    ms < 100L -> "不到 0.1 秒"
    ms < 10_000L -> String.format(Locale.US, "%.1f 秒", ms / 1000f)
    else -> formatTurnDuration(ms)
}

/** 整轮/长耗时的取整格式：不足 60 秒显示秒，超过 60 秒显示分秒。 */
internal fun formatTurnDuration(ms: Long): String {
    val seconds = (ms / 1000L).coerceAtLeast(1L)
    return if (seconds < 60L) "$seconds 秒" else "${seconds / 60L} 分 ${seconds % 60L} 秒"
}

/**
 * 思考段右侧耗时：运行中实时显示，结束后满 1 秒才显示，避免短思考一闪而过。
 * 返回 null 表示该行不展示耗时，此时箭头槽位仍保留，布局不变。
 */
internal fun thinkingDurationText(ms: Long, running: Boolean): String? = when {
    running && ms > 0L -> "已思考 " + formatToolDuration(ms)
    !running && ms >= 1_000L -> formatToolDuration(ms)
    else -> null
}

/**
 * 工具/子 Agent 右侧耗时：运行中显示实时耗时；成功后满 1 秒才显示记录耗时；
 * 其它状态由右侧状态标签表达，不再叠加耗时。
 */
internal fun toolDurationText(status: ToolCallStatus, durationMs: Long, liveMs: Long): String? = when (status) {
    ToolCallStatus.RUNNING -> liveMs.takeIf { it > 0L }?.let(::formatToolDuration)
    ToolCallStatus.SUCCESS -> durationMs.takeIf { it >= 1_000L }?.let(::formatToolDuration)
    else -> null
}

/** 过程行右侧状态标签的语义色调；只使用语义色，不拿强调色当装饰。 */
internal enum class ProcessTone { MUTED, ACCENT, APPROVAL, DANGER }

/** 过程行右侧状态标签：文字与语义色调成对出现。 */
internal data class ProcessStatus(val text: String, val tone: ProcessTone)

/**
 * 工具行的状态标签：等待审批、拒绝、失败、中断需要明示；
 * 运行中由图标槽转圈 + 实时耗时表达，成功由耗时与增删统计表达，不再重复文字。
 */
internal fun toolStatusLabel(status: ToolCallStatus): ProcessStatus? = when (status) {
    ToolCallStatus.WAITING_APPROVAL -> ProcessStatus("等待确认", ProcessTone.APPROVAL)
    ToolCallStatus.DENIED -> ProcessStatus("已拒绝", ProcessTone.MUTED)
    ToolCallStatus.FAILED -> ProcessStatus("失败", ProcessTone.DANGER)
    ToolCallStatus.INTERRUPTED -> ProcessStatus("已中断", ProcessTone.MUTED)
    ToolCallStatus.RUNNING, ToolCallStatus.SUCCESS -> null
}

/** 子 Agent 行的状态标签：卡片头没有工具输出页脚，所有状态都明示。 */
internal fun delegateStatusLabel(status: ToolCallStatus): ProcessStatus = when (status) {
    ToolCallStatus.SUCCESS -> ProcessStatus("已完成", ProcessTone.MUTED)
    ToolCallStatus.RUNNING -> ProcessStatus("运行中", ProcessTone.ACCENT)
    ToolCallStatus.WAITING_APPROVAL -> ProcessStatus("等待确认", ProcessTone.APPROVAL)
    ToolCallStatus.DENIED -> ProcessStatus("已拒绝", ProcessTone.MUTED)
    ToolCallStatus.FAILED -> ProcessStatus("失败", ProcessTone.DANGER)
    ToolCallStatus.INTERRUPTED -> ProcessStatus("已中断", ProcessTone.MUTED)
}

/**
 * 思考、工具、汇总、子 Agent、图片查看详情等过程行的统一排版组件。
 *
 * @param title 标题（14sp），单行显示且优先保留。
 * @param leading 左侧 20dp 图标槽内容；普通过程图标 16dp，运行中可放 13dp 进度圈。
 * @param indented 子级行只把左侧图标与文字缩进 28dp；右侧耗时与箭头保持与顶层同一基准线。
 * @param summary 摘要（13sp），单行省略；空白或 null 时不显示。
 * @param summaryMono 摘要是否使用等宽字体（命令、路径）。
 * @param onSummaryClick 点击摘要的回调（例如打开目标文件），与整行展开互不干扰。
 * @param status 右侧状态标签（等待确认/失败等），不参与压缩。
 * @param duration 右侧耗时文字（12sp），固定最小宽度并右对齐到箭头前 4dp；不参与压缩。
 * @param diffAdded 成功工具的 Git 新增行数（语义绿）。
 * @param diffDeleted 成功工具的 Git 删除行数（语义红）。
 * @param expandable 是否可展开；不可展开时保留 28dp 等宽空箭头槽。
 * @param expanded 当前是否展开，决定箭头旋转角度。
 * @param onToggle 点击整行或 28×28dp 箭头命中区时触发；为 null 时整行与箭头都不可点。
 * @param highlighted 运行中的行使用强调浅底提示，带 220ms 颜色过渡。
 * @param containerColor 整行底色（如轮次总开关的浅底条）；不改变任何槽位尺寸。
 */
@Composable
internal fun ProcessHeaderRow(
    title: String,
    modifier: Modifier = Modifier,
    leading: (@Composable () -> Unit)? = null,
    indented: Boolean = false,
    summary: String? = null,
    summaryMono: Boolean = false,
    onSummaryClick: (() -> Unit)? = null,
    titleColor: Color? = null,
    titleWeight: FontWeight = FontWeight.Normal,
    status: ProcessStatus? = null,
    duration: String? = null,
    diffAdded: Int? = null,
    diffDeleted: Int? = null,
    expandable: Boolean = true,
    expanded: Boolean = false,
    onToggle: (() -> Unit)? = null,
    highlighted: Boolean = false,
    containerColor: Color = Color.Transparent,
    expandDescription: String = "展开",
    collapseDescription: String = "收起",
) {
    val palette = LocalDeskPalette.current
    val shownSummary = remember(summary) { elideProcessSummary(summary) }
    // 运行中浅底强调，结束后淡出；容器自带底色（如轮次总开关）时直接使用容器色
    val rowBackground by animateColorAsState(
        targetValue = if (highlighted) palette.accentSoft else containerColor,
        animationSpec = deskTween(220),
        label = "过程行高亮",
    )
    val toggle = onToggle
    val summaryClick = onSummaryClick
    val resolvedTitleColor = titleColor ?: palette.textSecondary
    val resolvedSummaryColor = if (summaryClick != null) palette.textSecondary else palette.textMuted

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = ProcessMetrics.RowMinHeight)
            .clip(RoundedCornerShape(8.dp))
            .background(rowBackground)
            .then(if (toggle != null) Modifier.clickable(onClick = toggle) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // LeadingContent：子级缩进只包裹图标与间距，右侧槽位不跟着缩进
        Row(
            modifier = Modifier.padding(start = if (indented) ProcessMetrics.ChildIndent else 0.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.width(ProcessMetrics.IconSlotWidth), contentAlignment = Alignment.Center) {
                leading?.invoke()
            }
            Spacer(Modifier.width(ProcessMetrics.IconTextGap))
        }

        // TextContent：占满剩余宽度；标题优先保留，摘要单行省略
        Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = title,
                color = resolvedTitleColor,
                fontSize = ProcessMetrics.TitleSize,
                fontWeight = titleWeight,
                lineHeight = 20.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val lastSummary = remember { androidx.compose.runtime.mutableStateOf(shownSummary) }
            androidx.compose.runtime.SideEffect { if (shownSummary.isNotEmpty()) lastSummary.value = shownSummary }
            ChatReveal(visible = shownSummary.isNotEmpty(), modifier = Modifier.weight(1f, fill = false)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = ProcessSummarySeparator,
                        color = palette.textMuted,
                        fontSize = ProcessMetrics.SummarySize,
                        lineHeight = 18.sp,
                        maxLines = 1,
                        softWrap = false,
                    )
                    Text(
                        text = shownSummary.ifEmpty { lastSummary.value },
                        color = resolvedSummaryColor,
                        fontSize = ProcessMetrics.SummarySize,
                        lineHeight = 18.sp,
                        fontFamily = if (summaryMono) MonoFamily else null,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .then(
                                if (summaryClick != null) {
                                    Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = summaryClick)
                                } else Modifier,
                            ),
                    )
                }
            }
        }

        // DurationContent：状态 / 增删统计 / 耗时都不参与 weight，先按内容测量，不会被标题摘要挤没
        if (status != null || duration != null || diffAdded != null || diffDeleted != null) {
            Row(
                modifier = Modifier.padding(start = 8.dp, end = ProcessMetrics.DurationGap),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                status?.let { label ->
                    Text(
                        text = label.text,
                        color = processToneColor(label.tone),
                        fontSize = ProcessMetrics.DurationSize,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                if (diffAdded != null || diffDeleted != null) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        diffAdded?.let { added ->
                            Text(
                                text = "+$added",
                                color = palette.cdp,
                                fontSize = ProcessMetrics.DurationSize,
                                fontFamily = MonoFamily,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                        diffDeleted?.let { deleted ->
                            Text(
                                text = "−$deleted",
                                color = palette.danger,
                                fontSize = ProcessMetrics.DurationSize,
                                fontFamily = MonoFamily,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
                duration?.let { text ->
                    Text(
                        text = text,
                        color = palette.textMuted,
                        fontSize = ProcessMetrics.DurationSize,
                        maxLines = 1,
                        softWrap = false,
                        textAlign = TextAlign.End,
                        modifier = Modifier.widthIn(min = ProcessMetrics.DurationMinWidth),
                    )
                }
            }
        }

        // ChevronSlot：固定 28×28dp 命中的箭头槽 + 4dp 右外边距；没有耗时、不可展开都保留同样宽度
        Box(
            modifier = Modifier
                .size(ProcessMetrics.ChevronHitSize)
                .then(
                    if (expandable && toggle != null) {
                        Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = toggle)
                    } else Modifier,
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (expandable) {
                val rotation by animateFloatAsState(
                    targetValue = if (expanded) 180f else 0f,
                    animationSpec = deskTween(ProcessMetrics.ChevronDurationMillis),
                    label = "过程箭头",
                )
                Icon(
                    imageVector = Icons.Rounded.ExpandMore,
                    contentDescription = if (expanded) collapseDescription else expandDescription,
                    tint = palette.textMuted,
                    modifier = Modifier
                        .size(ProcessMetrics.ChevronIconSize)
                        .graphicsLayer { rotationZ = rotation },
                )
            }
        }
        Spacer(Modifier.width(ProcessMetrics.EndMargin))
    }
}

/** 状态标签的语义色映射：等待审批用警告色，失败用错误红，其余用弱文字色。 */
@Composable
private fun processToneColor(tone: ProcessTone): Color {
    val palette = LocalDeskPalette.current
    return when (tone) {
        ProcessTone.MUTED -> palette.textMuted
        ProcessTone.ACCENT -> palette.accent
        ProcessTone.APPROVAL -> palette.approval
        ProcessTone.DANGER -> palette.danger
    }
}

/**
 * 过程行展开内容：左缩进到文字起点，并沿当前层级图标列中线画引导线。
 * 只包裹正文/工具输出等详情，不包裹其他过程头行，否则会把右侧箭头一起缩进。
 */
@Composable
internal fun ThreadBlock(indented: Boolean = false, content: @Composable () -> Unit) {
    val palette = LocalDeskPalette.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .drawBehind {
                val x = processIconCenterX(indented).toPx()
                drawLine(palette.strong, Offset(x, 2.dp.toPx()), Offset(x, size.height - 2.dp.toPx()), strokeWidth = 1.dp.toPx())
            }
            .animateContentSize(deskTween(225))
            .padding(start = processDetailIndent(indented), top = 2.dp, bottom = 6.dp),
    ) { content() }
}

/**
 * 子过程行容器：只沿父级图标列中线画引导线，不整体缩进。
 * 子行通过 ProcessHeaderRow(indented = true) 自行只缩进左侧内容，右侧箭头仍与父级共用同一条基准线。
 */
@Composable
internal fun ThreadChildren(indented: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    val palette = LocalDeskPalette.current
    val height = androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val line = androidx.compose.animation.core.animateFloatAsState(height.intValue.toFloat(), deskTween(225), label = "过程引导线")
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .onSizeChanged { height.intValue = it.height }
            .drawBehind {
                val x = processIconCenterX(indented).toPx()
                drawLine(palette.strong, Offset(x, 0f), Offset(x, line.value.coerceIn(0f, size.height)), strokeWidth = 1.dp.toPx())
            },
        content = content,
    )
}
