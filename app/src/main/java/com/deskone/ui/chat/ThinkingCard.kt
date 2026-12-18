package com.deskone.ui.chat

import android.os.SystemClock
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deskone.core.model.ChatMessage
import com.deskone.motion.DeskEase
import com.deskone.theme.LocalDeskPalette
import com.deskone.ui.components.SpringReveal
import kotlinx.coroutines.delay
import java.util.Locale

@Composable
fun ThinkingCard(message: ChatMessage) {
    val palette = LocalDeskPalette.current
    var expanded by remember(message.id) { mutableStateOf(true) }
    var liveMs by remember(message.id) { mutableLongStateOf(message.thinkingDurationMs) }

    LaunchedEffect(message.thinkingRunning, message.thinkingDurationMs) {
        if (message.thinkingRunning) {
            val base = message.thinkingDurationMs
            val started = SystemClock.elapsedRealtime()
            while (true) {
                liveMs = base + (SystemClock.elapsedRealtime() - started)
                delay(100)
            }
        } else {
            liveMs = message.thinkingDurationMs
        }
    }

    val transition = rememberInfiniteTransition(label = "thinking-pulse")
    val pulse by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(850, easing = DeskEase), RepeatMode.Reverse),
        label = "pulse",
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(palette.low)
            .border(1.dp, palette.subtle, RoundedCornerShape(12.dp)),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(horizontal = 11.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .graphicsLayer { alpha = if (message.thinkingRunning) pulse else 0.9f }
                    .background(if (message.thinkingRunning) palette.blue else palette.cdp, CircleShape),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = (if (message.thinkingRunning) "思考中" else "已完成思考") + " · " + String.format(Locale.US, "%.1fs", liveMs / 1000f),
                color = palette.textSecondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            Text(if (expanded) "收起" else "展开", color = palette.textMuted, fontSize = 10.5.sp)
            Icon(
                Icons.Rounded.ExpandMore,
                contentDescription = null,
                tint = palette.textMuted,
                modifier = Modifier.size(17.dp).graphicsLayer { rotationZ = if (expanded) 180f else 0f },
            )
        }
        SpringReveal(visible = expanded) {
            Box(Modifier.fillMaxWidth().padding(start = 13.dp, end = 13.dp, bottom = 11.dp)) {
                Text(
                    text = message.thinking.ifBlank { "正在生成思考过程…" },
                    color = palette.textSecondary,
                    fontSize = 11.5.sp,
                    lineHeight = 18.sp,
                )
            }
        }
    }
}