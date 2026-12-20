package com.mio.ui.chat

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.mio.AppGraph
import com.mio.core.model.ChatThread
import com.mio.motion.deskTween
import com.mio.state.agentMismatch
import com.mio.theme.DeskType
import com.mio.theme.LocalDeskPalette
import com.mio.ui.settings.AgentSwitchPrompt

@Composable
internal fun AgentComposerGate(graph: AppGraph, thread: ChatThread, content: @Composable (Boolean) -> Unit) {
    val active by graph.settings.agentBackend.collectAsState()
    val locked = agentMismatch(thread.backend, active)
    val palette = LocalDeskPalette.current
    val amount by animateFloatAsState(if (locked) 1f else 0f, deskTween(210), label = "会话输入锁")
    var confirm by remember(thread.id, active) { mutableStateOf(false) }
    val shape = RoundedCornerShape(24.dp)
    Box(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth()
            .then(if (locked) Modifier.focusProperties { canFocus = false }.clearAndSetSemantics { }
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                    }
                } else Modifier)
            .blur((amount * 12).dp)) {
            key(locked) { content(locked) }
        }
        if (locked || amount > 0f) {
            val previous = remember { mutableStateOf(active) }
            if (locked) SideEffect { previous.value = active }
            Box(Modifier.matchParentSize().padding(horizontal = 14.dp)
                .graphicsLayer { alpha = amount }
                .clip(shape).background(palette.base.copy(alpha = .83f)).border(1.dp, palette.border, shape)
                .clickable(interactionSource = null, indication = null) { })
            Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp)
                .heightIn(min = 94.dp).graphicsLayer { alpha = amount }
                .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Text("当前对话使用 ${thread.backend.label}，正在运行的是 ${previous.value.label}。",
                    color = palette.textSecondary, fontSize = DeskType.detail, textAlign = TextAlign.Center)
                Text("切换到 ${thread.backend.label}", color = palette.accent, fontSize = DeskType.detail,
                    modifier = Modifier.padding(top = 6.dp).clip(RoundedCornerShape(14.dp))
                        .background(palette.accentSoft).clickable(enabled = locked) { confirm = true }
                        .padding(horizontal = 14.dp, vertical = 7.dp))
            }
        }
    }
    if (locked && confirm) AgentSwitchPrompt(graph, thread.id, active, thread.backend) { confirm = false }
}
