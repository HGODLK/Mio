package com.deskone.ui.chat

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.rounded.ExpandMore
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deskone.core.model.ReasoningBlock
import com.deskone.motion.deskTween
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import com.deskone.ui.components.SpringReveal
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 一段独立思考的时间线样式。运行中显示最新内容并限制高度；用户上滑查看旧内容时暂停跟随；
 * 结束后默认收起成一行摘要，用户展开后保留展开状态，不受后续 token 或相邻思考段影响。
 */
@Composable
fun ReasoningBlockRow(block: ReasoningBlock, modifier: Modifier = Modifier) {
    val palette = LocalDeskPalette.current
    val clipboard = LocalClipboardManager.current
    val configuration = LocalConfiguration.current
    var expandedOverride by remember(block.id) { mutableStateOf<Boolean?>(null) }
    val running = block.running
    val expanded = expandedOverride ?: false
    val chevron by animateFloatAsState(if (expanded) 180f else 0f, deskTween(if (expanded) 220 else 170), label = "思考箭头")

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
    val finishedMaxHeight = (configuration.screenHeightDp * 0.36f).coerceIn(220f, 312f).dp

    Column(
        modifier = modifier.fillMaxWidth().drawBehind {
            val x = 12.dp.toPx()
            drawLine(palette.strong, Offset(x, 18.dp.toPx()), Offset(x, size.height - 8.dp.toPx()), strokeWidth = 1.dp.toPx())
        },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 34.dp).clip(RoundedCornerShape(8.dp))
                .clickable(enabled = block.text.isNotBlank()) {
                    expandedOverride = !expanded
                }.padding(end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.padding(start = 3.dp).graphicsLayer { alpha = pulse.value }, contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Psychology, contentDescription = null, tint = if (running) palette.accent else palette.textMuted, modifier = Modifier.size(18.dp))
            }
            Text(
                text = if (running) "正在思考" else "思考过程",
                color = if (running) palette.textPrimary else palette.textSecondary,
                fontSize = DeskType.body,
                fontWeight = if (running) FontWeight.Medium else FontWeight.Normal,
                modifier = Modifier.padding(start = 2.dp),
            )
            if (!expanded && preview.isNotBlank()) {
                Text(
                    text = " · $preview",
                    color = palette.textMuted,
                    fontSize = DeskType.detail,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            } else {
                Box(Modifier.weight(1f))
            }
            if ((running && liveMs > 0L) || (!running && liveMs >= 1000L)) {
                Text(
                    text = if (running) "已思考 " + formatToolDuration(liveMs) else formatToolDuration(liveMs),
                    color = palette.textMuted,
                    fontSize = DeskType.caption,
                    modifier = Modifier.padding(horizontal = 6.dp),
                )
            }
            if (!running && block.text.isNotBlank() && expanded) {
                Text(
                    text = "复制",
                    color = palette.textMuted,
                    fontSize = DeskType.caption,
                    modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable {
                        clipboard.setText(AnnotatedString(block.text))
                    }.padding(horizontal = 6.dp, vertical = 4.dp),
                )
            }
            if (block.text.isNotBlank()) {
                Icon(
                    Icons.Rounded.ExpandMore,
                    contentDescription = if (expanded) "收起思考" else "展开思考",
                    tint = palette.textMuted,
                    modifier = Modifier.padding(horizontal = 3.dp).size(16.dp).graphicsLayer { rotationZ = chevron },
                )
            }
        }
        SpringReveal(visible = expanded) {
            Box(Modifier.fillMaxWidth().padding(start = ThreadIndent, top = 2.dp, bottom = 6.dp)) {
                Column(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .background(palette.low.copy(alpha = 0.55f)).padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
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
                        Modifier.fillMaxWidth().heightIn(max = if (running) 128.dp else finishedMaxHeight)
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
