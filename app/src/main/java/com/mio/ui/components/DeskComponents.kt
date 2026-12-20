package com.mio.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.mio.motion.deskTween
import com.mio.theme.LocalDeskPalette
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import com.mio.theme.DeskType
import com.mio.ui.ProvideUiScaleDensity

@Composable
fun DeskIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    enabled: Boolean = true,
    size: Dp = 32.dp,
    iconSize: Dp = 18.dp,
) {
    val palette = LocalDeskPalette.current
    val source = remember { MutableInteractionSource() }
    Box(
        modifier = modifier.size(size)
            .clickable(interactionSource = source, indication = null, enabled = enabled, onClick = onClick)
            .padding(horizontal = 2.dp)
            .deskFeedback(source, selected, enabled),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = when {
                !enabled -> palette.textMuted.copy(alpha = 0.45f)
                selected -> palette.accent
                else -> palette.textSecondary
            },
            modifier = Modifier.size(iconSize),
        )
        HoverHint(source, contentDescription)
    }
}

@Composable
fun DeskPill(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = LocalDeskPalette.current.textSecondary,
    background: Color = LocalDeskPalette.current.container,
    border: Color = Color.Transparent,
    onClick: (() -> Unit)? = null,
    maxLines: Int = 1,
) {
    val base = modifier
        .clip(RoundedCornerShape(12.dp))
        .background(background)
        .then(if (border != Color.Transparent) Modifier.border(1.dp, border, RoundedCornerShape(12.dp)) else Modifier)
        .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
        .padding(horizontal = 12.dp, vertical = 6.dp)
    Text(
        text = text,
        color = color,
        fontSize = DeskType.caption,
        lineHeight = 18.sp,
        fontWeight = FontWeight.Medium,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        modifier = base,
    )
}

@Composable
fun DeskCard(
    modifier: Modifier = Modifier,
    color: Color = LocalDeskPalette.current.container,
    borderColor: Color = Color.Transparent,
    corner: Dp = 16.dp,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(corner),
        color = color,
        border = if (borderColor == Color.Transparent) null else BorderStroke(1.dp, borderColor),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        content = content,
    )
}

/** 可在任意时刻被打断的高度折叠，用临界阻尼归位，位移和透明度只在 graphicsLayer 读帧。 */
@Composable
fun SpringReveal(
    visible: Boolean,
    modifier: Modifier = Modifier,
    stiffness: Float = 1120f,
    content: @Composable () -> Unit,
) {
    val progress = remember { Animatable(if (visible) 1f else 0f) }
    LaunchedEffect(visible) {
        progress.animateTo(
            targetValue = if (visible) 1f else 0f,
            animationSpec = com.mio.motion.deskSpring(stiffness, 0.002f),
        )
    }
    val mounted = remember { androidx.compose.runtime.derivedStateOf { progress.value > 0f } }
    if (!visible && !mounted.value) return
    Layout(
        content = {
            Box(
                modifier = Modifier.graphicsLayer {
                    val p = progress.value.coerceIn(0f, 1f)
                    alpha = p
                    translationY = -(1f - p) * 6.dp.toPx()
                },
            ) { content() }
        },
        modifier = modifier.clipToBounds(),
    ) { measurables, constraints ->
        val placeable = measurables.first().measure(constraints.copy(minHeight = 0))
        val height = (placeable.height * progress.value.coerceIn(0f, 1f)).roundToInt()
        layout(placeable.width, height) {
            placeable.placeRelative(0, 0)
        }
    }
}

/** 根据锚点和可用空间决定弹层方向。 */
class DeskPopupPositionProvider(
    private val anchor: Rect,
    private val gapPx: Int,
    private val alignEnd: Boolean = true,
    private val placed: (IntOffset) -> Unit = {},
) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val x = if (alignEnd) anchor.right.roundToInt() - popupContentSize.width else anchor.left.roundToInt()
        val clampedX = x.coerceIn(8, (windowSize.width - popupContentSize.width - 8).coerceAtLeast(8))
        // 展开异步列表时保持同一侧，避免跨过锚点瞬移。
        val y = if (anchor.center.y > windowSize.height / 2f)
            anchor.top.roundToInt() - gapPx - popupContentSize.height
        else anchor.bottom.roundToInt() + gapPx
        val clampedY = y.coerceIn(8, (windowSize.height - popupContentSize.height - 8).coerceAtLeast(8))
        return IntOffset(clampedX, clampedY).also(placed)
    }
}

/** 暴露锚点坐标的弹层，供模型滑块卡与 Git 变更树共用。 */
@Composable
fun AnchoredPopup(
    expanded: Boolean,
    onDismiss: () -> Unit,
    anchorBounds: Rect,
    modifier: Modifier = Modifier,
    alignEnd: Boolean = true,
    dropDown: Boolean = false,
    content: @Composable () -> Unit,
) {
    val progress = remember { Animatable(0f) }
    val scale = remember { Animatable(if (expanded) .84f else .92f) }
    LaunchedEffect(expanded) {
        progress.animateTo(if (expanded) 1f else 0f, deskTween(if (expanded) 220 else 180))
    }
    LaunchedEffect(expanded) {
        if (expanded || progress.value > 0f) scale.animateTo(if (expanded) 1f else .92f, deskTween(if (expanded) 280 else 220))
        if (!expanded) scale.snapTo(.84f)
    }
    val mounted by remember { androidx.compose.runtime.derivedStateOf { progress.value > 0f } }
    if (!expanded && !mounted) return
    val density = LocalDensity.current
    val gap = with(density) { 8.dp.roundToPx() }
    var origin by remember { mutableStateOf(IntOffset.Zero) }
    // 退出阶段保留打开时的锚点，避免关闭菜单时跳回工具栏。
    val retainedAnchor = remember { mutableStateOf(anchorBounds) }
    if (expanded) androidx.compose.runtime.SideEffect { retainedAnchor.value = anchorBounds }
    val anchor = if (expanded) anchorBounds else retainedAnchor.value
    val provider = remember(anchor, gap, alignEnd) {
        DeskPopupPositionProvider(anchor, gap, alignEnd) { origin = it }
    }
    Popup(
        popupPositionProvider = provider,
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true, dismissOnBackPress = true, dismissOnClickOutside = true),
    ) {
        // Popup 是独立窗口，自带 AndroidComposeView 会重置 LocalDensity；在内容最外层补回整体界面缩放。
        ProvideUiScaleDensity {
            Box(modifier.graphicsLayer {
                val p = progress.value
                alpha = p
                scaleX = if (dropDown) 1f else scale.value
                scaleY = scaleX
                if (dropDown) translationY = -10.dp.toPx() * (1f - p)
                // 使用布局裁切后的真实弹层位置，窄窗和靠边菜单也从按钮处展开。
                val x = (anchor.center.x - origin.x) / size.width.coerceAtLeast(1f)
                val y = (anchor.center.y - origin.y) / size.height.coerceAtLeast(1f)
                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(
                    x.coerceIn(0f, 1f), y.coerceIn(0f, 1f),
                )
            }) { content() }
        }
    }
}

@Composable
fun BoundsReporter(onBounds: (Rect) -> Unit): Modifier =
    Modifier.onGloballyPositioned { onBounds(it.boundsInWindow()) }

@Composable
fun DeskDivider(modifier: Modifier = Modifier, color: Color = LocalDeskPalette.current.subtle) {
    Box(modifier.fillMaxWidth().height(1.dp).background(color))
}

@Composable
fun LabelValue(label: String, value: String, modifier: Modifier = Modifier) {
    val palette = LocalDeskPalette.current
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = palette.textMuted, fontSize = DeskType.caption)
        Spacer(Modifier.width(8.dp))
        Text(value, color = palette.textSecondary, fontSize = DeskType.caption, fontWeight = FontWeight.Medium)
    }
}

@Composable
fun EmptyHint(text: String, modifier: Modifier = Modifier) {
    val palette = LocalDeskPalette.current
    Box(modifier, contentAlignment = Alignment.Center) {
        Text(text, color = palette.textMuted, fontSize = DeskType.detail)
    }
}
