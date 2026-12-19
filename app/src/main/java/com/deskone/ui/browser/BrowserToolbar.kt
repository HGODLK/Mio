package com.deskone.ui.browser

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.deskone.data.browser.DesktopViewport
import com.deskone.motion.deskSpring
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette

/** 浏览器地址工具条的宽度档位：越窄依次收起分辨率文案与独立入口，“− 百分比 +”始终常驻。 */
internal enum class BrowserToolbarDensity {
    /** 宽窗格：地址栏 + 缩放三件套 + “分辨率 · 百分比”入口并排。 */
    WIDE,

    /** 中等窗格：独立入口只显示分辨率，避免与旁边常驻的百分比重复。 */
    MEDIUM,

    /** 窄窗格：收起独立入口，点常驻百分比打开同一个视口弹层，把宽度让给地址栏。 */
    COMPACT,
}

/**
 * 工具条响应式排布策略（纯逻辑，JVM 单测直接验证）。
 *
 * 固定占用按实际控件尺寸保守估算（dp）：
 * - 行左右内边距 6dp×2，相邻控件间距 2dp；
 * - 后退 / 前进 / 刷新三个 30dp 图标按钮；
 * - 缩放三件套 28dp（−）+ 42dp（百分比）+ 28dp（＋）；
 * - 独立分辨率入口 = 左右内边距 7dp×2 + 15dp 图标 + 4dp 图标间距 + 文案。
 *
 * 阈值保证最小窗格宽度（320dp）下地址输入框仍不少于 [ADDRESS_MIN_WIDTH_DP]，不会被按钮挤没。
 */
internal object BrowserToolbarPolicy {
    /** 低于该宽度进入 COMPACT：收起独立分辨率入口。 */
    const val MEDIUM_MIN_WIDTH_DP = 420f
    /** 达到该宽度进入 WIDE：独立入口显示“分辨率 · 百分比”。 */
    const val WIDE_MIN_WIDTH_DP = 560f
    /** 地址输入框至少保留的宽度。 */
    const val ADDRESS_MIN_WIDTH_DP = 96f
    /** 缩放三件套总宽：− 28dp、百分比 42dp、＋ 28dp。 */
    const val ZOOM_CONTROL_WIDTH_DP = 98f

    private const val ROW_PADDING_DP = 12f
    private const val NAV_BUTTON_DP = 30f
    private const val NAV_COUNT = 3
    private const val GAP_DP = 2f
    /** 独立入口的图标与内边距：7dp×2 + 15dp 图标 + 4dp 间距。 */
    private const val ENTRY_CHROME_DP = 33f
    /** 12sp 文案保守估算：“1920×1080 · 100%”。 */
    private const val ENTRY_FULL_TEXT_DP = 108f
    /** 12sp 文案保守估算：“1920×1080”。 */
    private const val ENTRY_SHORT_TEXT_DP = 64f

    /** 按窗格宽度选择档位；非法或非有限宽度按最紧凑档处理，避免把工具条撑爆。 */
    fun densityFor(availableWidthDp: Float): BrowserToolbarDensity = when {
        !availableWidthDp.isFinite() || availableWidthDp < MEDIUM_MIN_WIDTH_DP -> BrowserToolbarDensity.COMPACT
        availableWidthDp < WIDE_MIN_WIDTH_DP -> BrowserToolbarDensity.MEDIUM
        else -> BrowserToolbarDensity.WIDE
    }

    /** 独立分辨率入口的文案；COMPACT 返回 null 表示不显示独立入口（百分比仍可打开同一弹层）。 */
    fun entryLabel(density: BrowserToolbarDensity, viewport: DesktopViewport): String? = when (density) {
        BrowserToolbarDensity.WIDE -> "${viewport.resolutionLabel} · ${viewport.zoom}%"
        BrowserToolbarDensity.MEDIUM -> viewport.resolutionLabel
        BrowserToolbarDensity.COMPACT -> null
    }

    /** 工具条在给定档位下的固定占用宽度（不含地址栏），用于核对地址栏最小宽度。 */
    fun fixedWidthDp(density: BrowserToolbarDensity): Float {
        val nav = NAV_COUNT * NAV_BUTTON_DP + (NAV_COUNT - 1) * GAP_DP
        val gaps = if (density == BrowserToolbarDensity.COMPACT) GAP_DP * 4 else GAP_DP * 5
        val entry = when (density) {
            BrowserToolbarDensity.WIDE -> ENTRY_CHROME_DP + ENTRY_FULL_TEXT_DP
            BrowserToolbarDensity.MEDIUM -> ENTRY_CHROME_DP + ENTRY_SHORT_TEXT_DP
            BrowserToolbarDensity.COMPACT -> 0f
        }
        return ROW_PADDING_DP + nav + ZOOM_CONTROL_WIDTH_DP + gaps + entry
    }

    /** 给定宽度下地址输入框可获得的宽度（按权重分配前的预算核算）。 */
    fun addressWidthDp(availableWidthDp: Float): Float = availableWidthDp - fixedWidthDp(densityFor(availableWidthDp))
}

/**
 * 地址栏工具条上常驻的页面缩放控件：`−` / 当前百分比 / `+`。
 * - `−` / `+` 调用 [onStep]（由调用方先停止 Agent 接管，再按 [DesktopViewport.stepZoom] 档位调整）；
 * - 百分比自身可点击，通过 [onOpenMenu] 打开与分辨率入口相同的视口弹层（分辨率、显示方式、预设缩放、恢复默认都在弹层里）。
 * 三个按钮都带轻量按压缩放；缩放值变化时百分比轻微弹一下，确认档位已切换。
 */
@Composable
internal fun BrowserZoomControl(
    zoom: Int,
    onStep: (Int) -> Unit,
    onOpenMenu: (Rect) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalDeskPalette.current
    var percentBounds by remember { mutableStateOf(Rect.Zero) }
    // 缩放变化时从 0.9 弹回 1：只动当前控件，不重挂任何内容。
    val pulse = remember { Animatable(1f) }
    LaunchedEffect(zoom) {
        pulse.snapTo(0.9f)
        pulse.animateTo(1f, deskSpring(420f, 0.001f))
    }
    Row(
        modifier = modifier
            .height(30.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(palette.low),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ToolbarZoomStepButton(
            label = "−",
            description = "缩小页面",
            enabled = zoom > DesktopViewport.MIN_ZOOM,
            onClick = { onStep(-1) },
        )
        BrowserPressBox(
            onClick = { onOpenMenu(percentBounds) },
            modifier = Modifier.height(30.dp).widthIn(min = 42.dp).clip(RoundedCornerShape(6.dp)),
        ) {
            Box(
                modifier = Modifier
                    .onGloballyPositioned { percentBounds = it.boundsInWindow() }
                    .height(30.dp)
                    .widthIn(min = 42.dp)
                    .semantics { contentDescription = "当前页面缩放 $zoom%" },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "$zoom%",
                    color = palette.textSecondary,
                    fontSize = DeskType.caption,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    modifier = Modifier.graphicsLayer {
                        scaleX = pulse.value
                        scaleY = pulse.value
                    },
                )
            }
        }
        ToolbarZoomStepButton(
            label = "+",
            description = "放大页面",
            enabled = zoom < DesktopViewport.MAX_ZOOM,
            onClick = { onStep(1) },
        )
    }
}

@Composable
private fun ToolbarZoomStepButton(label: String, description: String, enabled: Boolean, onClick: () -> Unit) {
    val palette = LocalDeskPalette.current
    BrowserPressBox(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .size(width = 28.dp, height = 30.dp)
            .semantics { contentDescription = description }
            .clip(RoundedCornerShape(8.dp)),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                label,
                color = if (enabled) palette.textPrimary else palette.textMuted.copy(alpha = 0.45f),
                fontSize = DeskType.title,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}