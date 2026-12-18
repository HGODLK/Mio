package com.deskone.ui.chat

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deskone.core.model.effortTitle
import com.deskone.motion.deskSpring
import com.deskone.theme.LocalDeskPalette
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import com.deskone.theme.DeskType

/** 蓝色粗胶囊物理滑块：拖动实时跟手，松手用临界阻尼弹簧吸附到最近思考等级。 */
@Composable
fun ReasoningSlider(
    levels: List<String>,
    selectedIndex: Int,
    onLevelSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalDeskPalette.current
    val safeLevels = levels.ifEmpty { listOf("low", "high", "max") }
    val maxIndex = safeLevels.lastIndex.coerceAtLeast(1)
    val targetIndex = selectedIndex.coerceIn(0, safeLevels.lastIndex)
    val anim = remember(safeLevels) { Animatable(targetIndex.toFloat()) }
    var liveValue by remember(safeLevels) { mutableFloatStateOf(targetIndex.toFloat()) }
    val scope = rememberCoroutineScope()
    var trackWidthPx by remember { mutableIntStateOf(0) }
    var dragging by remember { mutableStateOf(false) }
    var settling by remember { mutableStateOf(false) }
    var settleJob: Job? by remember { mutableStateOf(null) }
    val thumbPx = with(LocalDensity.current) { 28.dp.toPx() }

    LaunchedEffect(targetIndex, dragging, settling) {
        if (!dragging && !settling) {
            val velocity = anim.velocity
            settleJob?.cancel()
            settleJob = scope.launch {
                anim.snapTo(liveValue)
                anim.animateTo(targetIndex.toFloat(), deskSpring(340f), initialVelocity = velocity) {
                    liveValue = value
                }
            }
        }
    }

    fun indexFor(value: Float): Int = (value.coerceIn(0f, 1f) * maxIndex).roundToInt().coerceIn(0, safeLevels.lastIndex)

    Column(modifier) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .onSizeChanged { trackWidthPx = it.width }
                .pointerInput(safeLevels, trackWidthPx, thumbPx) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        settleJob?.cancel()
                        settleJob = null
                        settling = false
                        dragging = true
                        val usable = (trackWidthPx - thumbPx).coerceAtLeast(1f)
                        fun valueAt(x: Float): Float = ((x - thumbPx / 2f) / usable).coerceIn(0f, 1f)
                        val downValue = valueAt(down.position.x)
                        liveValue = downValue
                        var lastIndex = indexFor(downValue)
                        onLevelSelected(lastIndex)
                        val tracker = VelocityTracker()
                        tracker.addPosition(down.uptimeMillis, down.position)
                        val pointerId = down.id
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                            tracker.addPosition(change.uptimeMillis, change.position)
                            if (!change.pressed) break
                            change.consume()
                            val newValue = valueAt(change.position.x)
                            liveValue = newValue
                            val newIndex = indexFor(newValue)
                            if (newIndex != lastIndex) {
                                lastIndex = newIndex
                                onLevelSelected(newIndex)
                            }
                        }
                        dragging = false
                        val velocityX = tracker.calculateVelocity().x
                        val target = indexFor(liveValue)
                        settling = true
                        settleJob = scope.launch {
                            anim.snapTo(liveValue)
                            anim.animateTo(
                                targetValue = target.toFloat(),
                                animationSpec = deskSpring(340f),
                                initialVelocity = (velocityX * maxIndex / usable).coerceIn(-8f, 8f),
                            ) {
                                liveValue = value
                            }
                            onLevelSelected(indexFor(liveValue))
                            settling = false
                        }
                    }
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            Canvas(Modifier.matchParentSize()) {
                val p = liveValue.coerceIn(0f, 1f)
                val thumbRadius = thumbPx / 2f
                val usable = (size.width - thumbPx).coerceAtLeast(1f)
                val trackHeight = 18.dp.toPx()
                val top = size.height / 2f - trackHeight / 2f
                drawRoundRect(
                    color = palette.high,
                    topLeft = Offset(thumbRadius, top),
                    size = Size(usable, trackHeight),
                    cornerRadius = CornerRadius(trackHeight / 2f, trackHeight / 2f),
                )
                if (p > 0f) {
                    drawRoundRect(
                        color = palette.accent,
                        topLeft = Offset(thumbRadius, top),
                        size = Size(usable * p, trackHeight),
                        cornerRadius = CornerRadius(trackHeight / 2f, trackHeight / 2f),
                    )
                }
                for (i in 0..maxIndex) {
                    val x = thumbRadius + usable * (i.toFloat() / maxIndex)
                    val reached = i.toFloat() / maxIndex <= p + 0.01f
                    drawLine(
                        color = if (reached) palette.onAccent.copy(alpha = 0.85f) else palette.textMuted.copy(alpha = 0.55f),
                        start = Offset(x, size.height / 2f - 4.dp.toPx()),
                        end = Offset(x, size.height / 2f + 4.dp.toPx()),
                        strokeWidth = 1.5.dp.toPx(),
                    )
                }
            }
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .graphicsLayer {
                        val p = liveValue.coerceIn(0f, 1f)
                        translationX = p * (trackWidthPx - thumbPx).coerceAtLeast(0f)
                    }
                    .clip(CircleShape)
                    .background(palette.base)
                    .border(3.dp, palette.accent, CircleShape),
            )
        }
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth()) {
            safeLevels.forEachIndexed { index, level ->
                if (index > 0) Spacer(Modifier.weight(1f))
                Text(
                    text = effortTitle(level),
                    color = if (index == targetIndex) palette.textPrimary else palette.textMuted,
                    fontSize = DeskType.caption,
                    fontWeight = if (index == targetIndex) FontWeight.SemiBold else FontWeight.Normal,
                    textAlign = if (index == 0) TextAlign.Start else if (index == safeLevels.lastIndex) TextAlign.End else TextAlign.Center,
                )
            }
        }
    }
}