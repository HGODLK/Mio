package com.mio.ui.chat

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mio.core.model.ReasoningBlock
import com.mio.motion.deskTween
import com.mio.theme.DeskType
import com.mio.theme.LocalDeskPalette
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 一段独立思考的时间线样式。运行中显示最新内容并限制高度；用户上滑查看旧内容时暂停跟随；
 * 结束后默认收起成一行摘要，用户展开后保留展开状态，不受后续 token 或相邻思考段影响。
 * 头部通过 ProcessHeaderRow 排版，箭头与工具行、汇总行共用同一条右侧基准线。
 */
@Composable
fun ReasoningBlockRow(block: ReasoningBlock, modifier: Modifier = Modifier) {
    val palette = LocalDeskPalette.current
    val clipboard = LocalClipboardManager.current
    val configuration = LocalConfiguration.current
    var expandedOverride by rememberSaveable(block.id) { mutableStateOf<Boolean?>(null) }
    val running = block.running
    val expanded = expandedOverride ?: when (com.mio.state.Preference.Reasoning.value) { 1 -> true; 2 -> false; else -> running }
    val expandable = block.text.isNotBlank()

    val scroll = rememberScrollState()
    var follow by remember(block.id) { mutableStateOf(true) }
    var autoScrolling by remember(block.id) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(scroll, block.id) {
        snapshotFlow { scroll.isScrollInProgress to (scroll.maxValue == 0 || scroll.value >= scroll.maxValue - 6) }
            .collect { (scrolling, atBottom) ->
                if (scrolling && !autoScrolling) follow = atBottom
                else if (atBottom) follow = true
            }
    }
    LaunchedEffect(block.text.length, running, scroll.maxValue) {
        if (running && follow) {
            withFrameNanos { }
            autoScrolling = true
            try {
                scroll.scrollTo(scroll.maxValue)
            } finally {
                autoScrolling = false
            }
        }
    }
    // 只在本段思考仍运行时计时；结束即停止，不把整轮回复耗时算到思考上。
    val liveMs by produceState(initialValue = block.durationMs, block.id, running, block.startedAtMs) {
        if (running && block.startedAtMs > 0L) {
            while (true) {
                value = (System.currentTimeMillis() - block.startedAtMs).coerceAtLeast(0L)
                delay(250)
            }
        } else {
            value = block.durationMs
        }
    }
    val pulse = remember(block.id) { Animatable(0.35f) }
    LaunchedEffect(running) {
        if (running) {
            while (true) {
                pulse.animateTo(1f, deskTween(900))
                pulse.animateTo(0.35f, deskTween(900))
            }
        } else {
            pulse.snapTo(0.35f)
        }
    }
    val preview = remember(block.text, running) {
        if (running) block.text.takeLast(56).replace('\n', ' ').trim()
        else block.text.lineSequence().map { it.trim().trimStart('#', '*', '-', '>', ' ').trim() }
            .firstOrNull { it.isNotBlank() }.orEmpty()
    }
    val maxHeight = (configuration.screenHeightDp * 0.5f).coerceAtLeast(120f).dp

    Column(modifier = modifier.fillMaxWidth()) {
        ProcessHeaderRow(
            title = if (running) "正在思考" else "思考过程",
            leading = {
                Icon(
                    Icons.Rounded.Psychology,
                    contentDescription = null,
                    tint = if (running) palette.accent else palette.textMuted,
                    modifier = Modifier.size(ProcessMetrics.IconSize).graphicsLayer { alpha = pulse.value },
                )
            },
            summary = if (expanded) null else preview,
            titleColor = if (running) palette.textPrimary else palette.textSecondary,
            titleWeight = if (running) FontWeight.Medium else FontWeight.Normal,
            duration = thinkingDurationText(liveMs, running),
            expandable = expandable,
            expanded = expanded,
            onToggle = if (expandable) ({ expandedOverride = !expanded }) else null,
            expandDescription = "展开思考",
            collapseDescription = "收起思考",
        )
        ChatReveal(visible = expanded, animateInitially = !running && expandedOverride == true) {
            ThreadBlock {
                Column(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .background(palette.low.copy(alpha = 0.55f)).padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    // 复制放在展开后的思考卡片右上角，过程头只保留统一四段槽位。
                    if (block.text.isNotBlank()) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            Text(
                                text = "复制",
                                color = palette.textMuted,
                                fontSize = DeskType.caption,
                                modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable {
                                    clipboard.setText(AnnotatedString(block.text))
                                }.padding(horizontal = 6.dp, vertical = 4.dp),
                            )
                        }
                    }
                    if (running && !follow) {
                        Text(
                            "正在查看较早内容，已暂停跟随 · 回到最新",
                            color = palette.accent,
                            fontSize = DeskType.caption,
                            modifier = Modifier.padding(bottom = 5.dp).clip(RoundedCornerShape(6.dp)).clickable {
                                follow = true
                                scope.launch {
                                    autoScrolling = true
                                    try { scroll.animateScrollTo(scroll.maxValue) } finally { autoScrolling = false }
                                }
                            },
                        )
                    }
                    Box(
                        Modifier.fillMaxWidth().heightIn(max = maxHeight)
                            .verticalScroll(scroll),
                    ) {
                        SelectionContainer {
                            Text(
                                text = block.text,
                                color = palette.textSecondary,
                                fontSize = DeskType.detail,
                                lineHeight = 20.sp,
                            )
                        }
                    }
                }
            }
        }
    }
}
