package com.mio.ui.components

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
import com.mio.theme.LocalDeskPalette

/** 玻璃容器按所处层级选择不透明度：侧栏、输入框、设置页与普通浮层各有独立档位。 */
enum class GlassTone { Regular, Sidebar, Composer, Settings }

/** 同屏模糊名额的优先级：弹层 > 侧栏 > 其它浮层（提示、菜单）> 内联玻璃。 */
object DeskGlassPriority {
    const val DialogBackdrop = 30
    const val Sidebar = 24
    const val Floating = 28
    const val Inline = 5
}

/**
 * 统一悬浮玻璃与圆角参数（第六章）。
 * 玻璃底色浅色 #FFFFFF / 深色 #17191D，模糊半径 30dp，1dp 描边，无投影；
 * API 31 以下或模糊名额不足时退化为高不透明度底板（浅色 0.95、深色 0.94）。
 */
object DeskGlassDefaults {
    /** 背景模糊半径（图层采样降采样 1/4 后执行 BlurEffect）。 */
    val BlurRadius: Dp get() = when (com.mio.state.Preference.Blur.value) {
        0 -> 16.dp
        2 -> 42.dp
        else -> 30.dp
    }
    /** 玻璃描边宽度。 */
    val BorderWidth: Dp = 1.dp

    /** 玻璃基础色：浅色纯白、深色 #17191D。 */
    val LightBase: Color = Color(0xFFFFFFFF)
    val DarkBase: Color = Color(0xFF17191D)

    // 各档位容器不透明度（浅色 / 深色）。
    const val RegularLightAlpha = 0.68f
    const val RegularDarkAlpha = 0.64f
    const val SidebarLightAlpha = 0.66f
    const val SidebarDarkAlpha = 0.62f
    const val ComposerLightAlpha = 0.72f
    const val ComposerDarkAlpha = 0.68f
    const val SettingsLightAlpha = 0.76f
    const val SettingsDarkAlpha = 0.72f

    /** 背景内容复杂时允许在基础不透明度上最多提高 0.10，优先保证文字可读性。 */
    const val MaxReadabilityBoost = 0.10f

    /** API 31 以下或模糊名额已满时的兼容底板不透明度。 */
    const val FallbackLightAlpha = 0.95f
    const val FallbackDarkAlpha = 0.94f

    /** 描边：浅色黑色 9%、深色白色 12%。 */
    const val LightBorderAlpha = 0.09f
    const val DarkBorderAlpha = 0.12f
    const val BorderAlpha = DarkBorderAlpha

    /** 旧名兼容：ComposerPane 仍引用这两个常量，对应输入框档位（浅 0.72 / 深 0.68）。 */
    const val LightContainerAlpha = ComposerLightAlpha
    const val DarkContainerAlpha = ComposerDarkAlpha
    /** 旧名兼容：输入框圆角（26dp）。 */
    val CornerRadius: Dp = 26.dp

    // 统一圆角（第六章）：工作台主窗口/侧栏 20、设置 24、普通对话框 22、模型菜单 18、工作区卡片 16、
    // 会话选中背景 12、普通菜单行 10、胶囊 99、输入框 26。
    val WindowCornerRadius: Dp = 20.dp
    val SidebarCornerRadius: Dp = 20.dp
    val SettingsCornerRadius: Dp = 24.dp
    val DialogCornerRadius: Dp = 22.dp
    val MenuCornerRadius: Dp = 18.dp
    val WorkspaceCardCornerRadius: Dp = 16.dp
    val ThreadSelectedCornerRadius: Dp = 12.dp
    val MenuRowCornerRadius: Dp = 10.dp
    val PillCornerRadius: Dp = 99.dp
    val ComposerCornerRadius: Dp = 26.dp

    /** 基础容器不透明度（0~1），不含复杂背景的可读性补偿。 */
    fun containerAlpha(tone: GlassTone, light: Boolean, readabilityBoost: Float = 0f): Float {
        val base = when (tone) {
            GlassTone.Regular -> if (light) RegularLightAlpha else RegularDarkAlpha
            GlassTone.Sidebar -> if (light) SidebarLightAlpha else SidebarDarkAlpha
            GlassTone.Composer -> if (light) ComposerLightAlpha else ComposerDarkAlpha
            GlassTone.Settings -> if (light) SettingsLightAlpha else SettingsDarkAlpha
        }
        return (base + readabilityBoost.coerceIn(0f, MaxReadabilityBoost)).coerceAtMost(1f)
    }

    fun containerColor(tone: GlassTone, light: Boolean, readabilityBoost: Float = 0f): Color =
        (if (light) LightBase else DarkBase).copy(alpha = containerAlpha(tone, light, readabilityBoost))

    /** API 31 以下或模糊名额不足时的兜底底板颜色（高不透明度但保留一点透光）。 */
    fun fallbackColor(light: Boolean): Color =
        (if (light) LightBase else DarkBase).copy(alpha = if (light) FallbackLightAlpha else FallbackDarkAlpha)

    fun borderColor(light: Boolean): Color =
        if (light) Color.Black.copy(alpha = LightBorderAlpha) else Color.White.copy(alpha = DarkBorderAlpha)
}

/**
 * 同一屏为侧栏、父窗口及子菜单保留三层实时模糊预算。高优先级给弹窗/浮层与侧栏；超出的玻璃改用高不透明度纯色退化，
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
        if (entries.size <= 3) return entries.any { it.token == token }
        return entries.sortedWith(compareByDescending<Entry> { it.priority }.thenByDescending { it.sequence })
            .take(3).any { it.token == token }
    }
}

@Composable
internal fun rememberBlurSlot(priority: Int, key: String? = null): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && priority < DeskGlassPriority.Sidebar) return false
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
 * 通用玻璃容器（不采样真实背景，只模糊自身的柔和底色层）。
 * API 31+ 在有实时模糊名额时先模糊环境底色再叠普通玻璃不透明度（浅 0.68 / 深 0.64）与 1dp 描边；
 * API 26–30 或名额已满时退化为高不透明度底板。需要真实背景采样时用 [WindowGlass] / [DeskBackdropGlass]。
 * 调用方不应在滚动列表的每一行放 DeskGlass。
 */
@Composable
fun DeskGlass(
    modifier: Modifier = Modifier,
    shape: RoundedCornerShape = RoundedCornerShape(DeskGlassDefaults.WindowCornerRadius),
    priority: Int = 1,
    tone: GlassTone = GlassTone.Regular,
    readabilityBoost: Float = 0f,
    content: @Composable BoxScope.() -> Unit,
) {
    val palette = LocalDeskPalette.current
    val light = palette.base.luminance() > 0.5f
    val blurred = rememberBlurSlot(priority)
    val density = LocalDensity.current
    val alpha = if (blurred) DeskGlassDefaults.containerAlpha(tone, light, readabilityBoost)
    else if (light) DeskGlassDefaults.FallbackLightAlpha else DeskGlassDefaults.FallbackDarkAlpha
    val borderColor = if (light) Color.Black.copy(alpha = DeskGlassDefaults.LightBorderAlpha) else Color.White.copy(alpha = DeskGlassDefaults.DarkBorderAlpha)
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
        Box(
            Modifier.matchParentSize().background(
                (if (light) DeskGlassDefaults.LightBase else DeskGlassDefaults.DarkBase).copy(alpha = alpha),
            ),
        )
        Box(Modifier.matchParentSize().border(DeskGlassDefaults.BorderWidth, borderColor, shape))
        content()
    }
}

/** 仅作为 RenderEffect 的输入层：中性底色与极柔和明度层次，不画彩色污渍。 */
@Composable
private fun GlassAmbientBackdrop() {
    val palette = LocalDeskPalette.current
    val light = palette.base.luminance() > 0.5f
    Canvas(Modifier.fillMaxSize()) {
        drawRect(if (light) palette.low else palette.base)
        val longest = maxOf(size.width, size.height)
        val tint = if (light) Color.White.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.04f)
        drawCircle(tint, radius = longest * 0.55f, center = Offset(size.width * 0.2f, size.height * 0.12f))
    }
}

/** Compose Dialog 独立窗口：API 31+ 请系统对窗口后方做 30dp 模糊，补充窗口内的 WindowGlass。 */
@Composable
fun DialogBackdropBlur(radius: Dp = DeskGlassDefaults.BlurRadius) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
    // 系统的窗口后方模糊同样占一个名额；它比普通玻璃优先，打开弹窗时底下侧栏/输入框不再叠加实时模糊。
    rememberBlurSlot(priority = DeskGlassPriority.DialogBackdrop, key = "dialog-backdrop")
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
