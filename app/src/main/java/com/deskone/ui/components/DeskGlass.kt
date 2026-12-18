package com.deskone.ui.components

import android.os.Build
import android.view.WindowManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import com.deskone.theme.LocalDeskPalette

/** MusicOne Mio 助手的毛玻璃参数：26dp 模糊、28dp 圆角、72%–78% 容器、onSurface 12% 的 1dp 描边。 */
object DeskGlassDefaults {
    val BlurRadius: Dp = 26.dp
    val CornerRadius: Dp = 28.dp
    const val BorderAlpha = 0.12f
    const val DarkContainerAlpha = 0.76f
    const val LightContainerAlpha = 0.74f
    const val FallbackDarkAlpha = 0.91f
    const val FallbackLightAlpha = 0.89f
}

/**
 * 同一屏最多两层实时模糊的预算。高优先级给弹窗/浮层；超出的玻璃改用不透明度的纯色退化，
 * 布局和层次不变。这里的 token 只存在主线程组合里，不参与业务状态。
 */
private object GlassBlurBudget {
    private data class Entry(val token: Any, val priority: Int, val sequence: Long)
    private val entries = mutableStateListOf<Entry>()
    private var sequence = 0L

    fun register(token: Any, priority: Int) {
        entries.removeAll { it.token == token }
        entries.add(Entry(token, priority, ++sequence))
    }

    fun unregister(token: Any) { entries.removeAll { it.token == token } }

    fun isActive(token: Any): Boolean {
        if (entries.size <= 2) return entries.any { it.token == token }
        return entries.sortedWith(compareByDescending<Entry> { it.priority }.thenByDescending { it.sequence })
            .take(2).any { it.token == token }
    }
}

@Composable
private fun rememberBlurSlot(priority: Int, key: String? = null): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
    val token = remember(key) { key ?: Any() }
    DisposableEffect(token, priority) {
        GlassBlurBudget.register(token, priority)
        onDispose { GlassBlurBudget.unregister(token) }
    }
    val active by remember(token) { derivedStateOf { GlassBlurBudget.isActive(token) } }
    return active
}

/** 对调用方的背景内容层应用真实 RenderEffect 模糊（API 31+），并占用一个同屏模糊名额。 */
fun Modifier.deskBlurLayer(active: Boolean, priority: Int = 10, radius: Dp = DeskGlassDefaults.BlurRadius): Modifier = composed {
    val allowed = if (active) rememberBlurSlot(priority) else false
    val density = LocalDensity.current
    graphicsLayer {
        if (allowed) {
            val px = with(density) { radius.toPx() }
            renderEffect = BlurEffect(px, px, TileMode.Clamp)
            clip = true
        } else {
            renderEffect = null
        }
    }
}

/**
 * 通用玻璃容器。API 31+ 在有实时模糊名额时先用 RenderEffect 模糊玻璃内的柔和底色层，
 * 再叠 72–78% 容器色与 1dp 描边；API 26–30 或名额已满时退化为略高不透明度的纯色容器。
 * 它不渲染列表项内部，调用方不应在滚动列表的每一行放 DeskGlass。
 */
@Composable
fun DeskGlass(
    modifier: Modifier = Modifier,
    shape: RoundedCornerShape = RoundedCornerShape(DeskGlassDefaults.CornerRadius),
    priority: Int = 1,
    content: @Composable BoxScope.() -> Unit,
) {
    val palette = LocalDeskPalette.current
    val light = palette.base.luminance() > 0.5f
    val blurred = rememberBlurSlot(priority)
    val density = LocalDensity.current
    val alpha = when {
        blurred && light -> DeskGlassDefaults.LightContainerAlpha
        blurred -> DeskGlassDefaults.DarkContainerAlpha
        light -> DeskGlassDefaults.FallbackLightAlpha
        else -> DeskGlassDefaults.FallbackDarkAlpha
    }
    Box(modifier.clip(shape)) {
        if (blurred) {
            Box(
                Modifier.matchParentSize().graphicsLayer {
                    val px = with(density) { DeskGlassDefaults.BlurRadius.toPx() }
                    renderEffect = BlurEffect(px, px, TileMode.Clamp)
                    clip = true
                },
            ) { GlassAmbientBackdrop() }
        }
        Box(Modifier.matchParentSize().background(palette.container.copy(alpha = alpha)))
        Box(Modifier.matchParentSize().border(1.dp, palette.textPrimary.copy(alpha = DeskGlassDefaults.BorderAlpha), shape))
        content()
    }
}

/** 仅作为 RenderEffect 的输入层：柔和色团，不含任何文字或交互；被模糊后提供通透的层次。 */
@Composable
private fun GlassAmbientBackdrop() {
    val palette = LocalDeskPalette.current
    Canvas(Modifier.fillMaxSize()) {
        drawRect(palette.base)
        val longest = maxOf(size.width, size.height)
        val shortest = minOf(size.width, size.height)
        drawCircle(palette.accent.copy(alpha = 0.30f), radius = longest * 0.56f, center = Offset(size.width * 0.08f, size.height * 0.10f))
        drawCircle(palette.dshAccent.copy(alpha = 0.24f), radius = shortest * 0.62f, center = Offset(size.width * 0.94f, size.height * 0.72f))
        drawCircle(palette.cdp.copy(alpha = 0.15f), radius = longest * 0.34f, center = Offset(size.width * 0.55f, size.height * 0.04f))
        drawCircle(Color.White.copy(alpha = 0.05f), radius = shortest * 0.42f, center = Offset(size.width * 0.25f, size.height * 0.92f))
    }
}

/** Compose Dialog 独立窗口：API 31+ 请系统对窗口后方做 26dp 模糊，补充窗口内的 DeskGlass。 */
@Composable
fun DialogBackdropBlur(radius: Dp = DeskGlassDefaults.BlurRadius) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
    // 系统的窗口后方模糊同样占一个名额；它比普通玻璃优先，打开弹窗时底下侧栏/输入框不再叠加实时模糊。
    rememberBlurSlot(priority = 30, key = "dialog-backdrop")
    val view = LocalView.current
    val density = LocalDensity.current
    SideEffect {
        val window = (view.parent as? DialogWindowProvider)?.window ?: return@SideEffect
        runCatching {
            window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            window.setBackgroundBlurRadius(with(density) { radius.roundToPx() })
            window.setDimAmount(0.18f)
        }
    }
}
