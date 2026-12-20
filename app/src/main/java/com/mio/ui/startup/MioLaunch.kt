package com.mio.ui.startup

import android.graphics.PathMeasure
import android.os.SystemClock
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.PathParser
import com.mio.state.initialization.AgentInitializationState as Init
import kotlin.math.*

internal fun launchBackground(light: Boolean) = if (light) Color.White else Color(0xff11141a)

internal fun Init.launchLabel() = when (this) {
    Init.Idle -> "正在初始化"
    Init.PreparingRuntime -> "正在准备运行环境"
    Init.ConnectingHost -> "正在连接本地主机"
    Init.ResolvingBackend -> "正在检查 Agent"
    Init.ResolvingProvider -> "正在检查模型服务"
    Init.PreparingSession -> "正在准备会话"
    Init.ResolvingCapabilities -> "正在读取模型能力"
    Init.ApplyingPreferences -> "正在应用会话设置"
    Init.ConfigurationRequired -> "需要配置 Agent 或模型服务"
    is Init.Failed -> reason
    is Init.Ready -> ""
}

internal fun ease(t: Float) = .5f - .5f * cos(PI.toFloat() * t.coerceIn(0f, 1f))
private fun arc(t: Float) = sin(PI.toFloat() * t.coerceIn(0f, 1f))
private fun mix(a: Float, b: Float, u: Float) = a + (b - a) * u

// 与原型一致，三条笔画按弧长等分，形变时同一采样点持续对应同一位置。
private val letters by lazy {
    listOf(
        "M5 63 C10 40 18 5 26 6 C35 7 24 55 30 55 C34 55 49 3 58 6 C66 9 43 86 79 42",
        "M82 31 C69 76 87 67 102 42",
        "M119 32 C98 25 87 69 109 64 C129 60 131 25 116 32 C108 36 125 55 140 39",
    ).map { d ->
        val measure = PathMeasure(PathParser.createPathFromPathData(d), false)
        val point = FloatArray(2)
        Array(121) { i ->
            measure.getPosTan(measure.length * i / 120, point, null)
            Offset(point[0], point[1])
        }
    }
}

internal fun launchWave(phase: Float, i: Int, fold: Float) =
    ease((phase - 55 * i) / 620) * (1 - ease((phase - 2050 - 65 * i) / 655)) * (1 - fold)

private fun DrawScope.drawMio(path: Path, a: Float, exit: Float, light: Boolean, setup: Float, targetY: Float, unit: Float, buttonWidth: Float) {
    val ink = if (light) Color(0xff19202c) else Color(0xfff4f6fc)
    val blue = if (light) Color(0xff4165ee) else Color(0xff92acff)
    val fold = ease(exit / 420)
    val join = ease(setup / .34f)
    val open = mix(ease((a - 580) / 730), 1f, join) * (1 - fold)
    val origin = 43 + 29 * open
    val phase = (a - 1870).coerceAtLeast(0f) % 3480
    val beat = phase * .0056f
    fun wave(i: Int) = launchWave(phase, i, fold) * (1 - join)
    letters.forEachIndexed { i, points ->
        val grow = if (i == 0) 1f else mix(ease((a - 660 - (i - 1) * 220) / 480), 1f, join) * (1 - fold)
        val amount = if (i == 0) mix(ease(a / 600), 1f, max(join, fold)) else grow
        if (amount <= 0) return@forEachIndexed
        val u = wave(i)
        val cy = 36 + (i - 1) * 18 + sin(beat - i * .88f) * 3.8f
        val span = 90 - i * 12 + 8 * sin(beat + i)
        val lift = arc(u) * 9 * (1 - i)
        path.rewind()
        for (j in 0..(120 * amount).roundToInt()) {
            val v = j / 120f
            val p = points[j]
            val x = mix(mix(79f, p.x, grow), 72 + (v - .5f) * span, u) - origin
            val y = mix(mix(42f, p.y, grow), cy + sin(v * 6.28f - beat + i) * 4.4f, u) - lift - 36
            if (j == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        val width = mix(mix(10.6f, 8.1f, open), 6.7f, u) * min(1f, grow * 5)
        drawPath(path, ink, style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
    val jump = ease((a - 585) / 735)
    val u = wave(1)
    val dx = mix(81f, 85.64f, open) - origin
    val dy = mix(15f, 11.2f, open) - 36 - 13 * arc(fold) -
        (24 * arc(jump) + 4 * arc((a - 1320) / 225)) * (1 - fold) * (1 - join)
    val flight = ease((setup - .32f) / .43f)
    val stretch = ease((setup - .71f) / .25f)
    val x = mix(mix(dx, 56 + 3 * sin(beat), u), 0f, flight) + 31 * arc(flight)
    val y = mix(mix(dy, sin(beat - .88f) * 3.8f, u) - 18 * arc(u), targetY, flight) - 32 * arc(flight)
    val radius = mix(7f, 5.43f, open) * max(ease(a / 230), join)
    val h = mix(radius, 23 * unit, stretch)
    val w = mix(radius, buttonWidth * unit / 2, stretch)
    drawRoundRect(blue, Offset(x - w, y - h), Size(w * 2, h * 2), CornerRadius(h))

}

internal fun setupButtonTop(height: Float, zoom: Float) =
    min(height * .46f + zoom * 54, (height - 62).coerceAtLeast(0f))

@Composable
internal fun MioLaunch(start: Long, light: Boolean, label: String, exit: () -> Float = { 0f },
                       configure: Boolean = false, onConfigure: () -> Unit = {},
                       onCancel: (() -> Unit)? = null) {
    var time by remember(start) { mutableFloatStateOf((SystemClock.uptimeMillis() - start).toFloat()) }
    val reduced = com.mio.motion.DeskMotionDurationScale.reduceMotion
    val setup = remember { Animatable(0f) }
    LaunchedEffect(configure, reduced) {
        val target = if (configure) 1f else 0f
        if (reduced) setup.snapTo(target)
        else if (setup.value != target) setup.animateTo(target, tween(if (configure) 920 else 480, easing = LinearEasing))
    }
    LaunchedEffect(start, reduced, configure) {
        if (reduced) {
            time = 1800f
            return@LaunchedEffect
        }
        if (configure) return@LaunchedEffect
        if (setup.value > 0f) time = 1800f
        var last = SystemClock.uptimeMillis()
        while (exit() == 0f) withFrameNanos {
            val now = SystemClock.uptimeMillis()
            if (exit() == 0f && setup.value == 0f) time += now - last
            last = now
        }
    }
    val path = remember { Path() }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val z = minOf(maxWidth.value / 245, maxHeight.value / 232, 2.12f)
        val buttonTop = setupButtonTop(maxHeight.value, z)
        val buttonWidth = min(228f, maxWidth.value * .9f)
        val landing = (buttonTop + 23 - maxHeight.value * .46f) / z
        Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = 1 - ease((exit() - 165) / 345) }) {
            val zoom = z * density * (1 - .18f * ease((exit() - 165) / 345))
            translate(size.width / 2, size.height * .46f) {
                scale(zoom, zoom, Offset.Zero) { drawMio(path, time, exit(), light, setup.value, landing, 1f / z, buttonWidth) }
            }
        }
        if (setup.value > .76f) {
            Box(Modifier.align(Alignment.TopCenter).offset(y = buttonTop.dp)
                .width(buttonWidth.dp).height(46.dp)
                .graphicsLayer { alpha = ease((setup.value - .76f) / .24f) }
                .clickable(enabled = configure && setup.value >= .96f, role = Role.Button, onClick = onConfigure),
                contentAlignment = Alignment.Center) {
                Text("配置 Agent 和模型服务", color = if (light) Color.White else Color(0xff11141a), fontSize = 15.sp)
            }
        }
        Column(Modifier.align(Alignment.TopCenter).offset(y = minOf(maxHeight * .46f + (54 * z).dp, (maxHeight - 68.dp).coerceAtLeast(0.dp)))
            .graphicsLayer { alpha = ease((time - 1400) / 340) * (1 - ease(exit() / 200)) * (1 - ease(setup.value / .18f)) },
            horizontalAlignment = Alignment.CenterHorizontally) {
            Crossfade(label, label = "初始化阶段") {
                Text(it, color = if (light) Color(0xff737d8e) else Color(0xffa9b1c0), fontSize = 14.sp)
            }
            if (onCancel != null) Text("取消", Modifier.clickable(onClick = onCancel).padding(10.dp),
                color = if (light) Color(0xff4165ee) else Color(0xff92acff))
        }
    }
}
