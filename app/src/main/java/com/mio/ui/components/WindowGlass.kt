package com.mio.ui.components

import androidx.compose.animation.animateContentSize

import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.*
import androidx.compose.ui.unit.dp
import com.mio.theme.LocalDeskPalette

private class Scene(val layer: GraphicsLayer) {
    var bounds by mutableStateOf(Rect.Zero)
}
// 工作台内部同一 View 的玻璃不能再绘制工作台自身，否则 RenderNode 会形成循环。
// 独立 Popup、Dialog 有各自的 View，仍可采样工作台。
private val LocalRecordingView = staticCompositionLocalOf<android.view.View?> { null }
private val LocalScene = staticCompositionLocalOf<Scene?> { null }

internal fun LayoutCoordinates.screenRect() = Rect(positionOnScreen(), Size(size.width.toFloat(),size.height.toFloat()))

/** 只录制窗口下方内容，弹层在采样区域以外绘制，避免递归采样。 */
@Composable
internal fun WindowScene(modifier: Modifier, body: @Composable BoxScope.() -> Unit, overlays: @Composable BoxScope.() -> Unit) {
    val layer = rememberGraphicsLayer()
    val scene = remember(layer) { Scene(layer) }
    CompositionLocalProvider(LocalScene provides scene) {
        Box(modifier) {
            Box(Modifier.fillMaxSize().onGloballyPositioned { scene.bounds = it.screenRect() }.drawWithContent {
                layer.record { this@drawWithContent.drawContent() }
                drawLayer(layer)
            }) {
                CompositionLocalProvider(LocalRecordingView provides androidx.compose.ui.platform.LocalView.current) {
                    body()
                }
            }
            overlays()
        }
    }
}

/**
 * 悬浮玻璃的统一入口：采样 WindowScene 录下的真实工作台内容，按档位叠加统一底色与描边。
 * 默认圆角 22dp（普通对话框）；工作台主窗口 20dp（deskPanel）、侧栏 20dp、设置主窗口 24dp、
 * 模型菜单 18dp 等由调用方按 [DeskGlassDefaults] 中的统一常量传入。
 * 悬浮窗统一使用同一档位的玻璃底色，不使用系统投影。
 */
@Composable
internal fun WindowGlass(
    modifier: Modifier = Modifier,
    shape: RoundedCornerShape = RoundedCornerShape(DeskGlassDefaults.DialogCornerRadius),
    priority: Int = DeskGlassPriority.Floating,
    readabilityBoost: Float = 0f,
    animateSize: Boolean = true,
    content: @Composable BoxScope.() -> Unit
) {
    val recordingHere = LocalRecordingView.current === androidx.compose.ui.platform.LocalView.current
    val scene = if (recordingHere) null else LocalScene.current
    val palette = LocalDeskPalette.current
    val light = palette.base.luminance() > .5f
    val layer = rememberGraphicsLayer()
    val childScene = remember(layer) { Scene(layer) }
    val view = androidx.compose.ui.platform.LocalView.current
    // 在本层玻璃合成后记录完整画面。后续独立窗口只采样直接父层，不回退到工作台。
    val captured = modifier.onGloballyPositioned { childScene.bounds = it.screenRect() }.drawWithContent {
        layer.record { this@drawWithContent.drawContent() }
        drawLayer(layer)
    }
    DeskBackdropGlass(
        backdropLayer = scene?.layer,
        backdropBounds = { scene?.bounds ?: Rect.Zero },
        modifier = captured,
        shape = shape,
        blurRadius = DeskGlassDefaults.BlurRadius,
        containerColor = DeskGlassDefaults.containerColor(GlassTone.Regular, light, readabilityBoost),
        fallbackColor = DeskGlassDefaults.fallbackColor(light),
        border = BorderStroke(DeskGlassDefaults.BorderWidth, Brush.verticalGradient(listOf(
            Color.White.copy(alpha = if (light) .80f else .26f),
            DeskGlassDefaults.borderColor(light),
        ))),
        shadowElevation = 0.dp,
        priority = priority,
        screenCoordinates = true,
    ) {
        CompositionLocalProvider(LocalScene provides childScene, LocalRecordingView provides view) {
            val sizing = if (animateSize) Modifier.animateContentSize(com.mio.motion.deskTween(240)) else Modifier
            Box(sizing, propagateMinConstraints = true) {
                content()
            }
        }
    }
}

@Composable
internal fun GlassPrompt(
    onDismissRequest: () -> Unit,
    title: @Composable () -> Unit,
    text: @Composable () -> Unit,
    confirmButton: @Composable (close: () -> Unit) -> Unit,
    dismissButton: @Composable (close: () -> Unit) -> Unit,
) {
    DeskModalDialog(onDismissRequest, Modifier.widthIn(max = 440.dp).fillMaxWidth(.94f)) { close ->
        CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides LocalDeskPalette.current.textPrimary) {
            androidx.compose.material3.ProvideTextStyle(androidx.compose.material3.MaterialTheme.typography.titleMedium) { title() }
            Box(Modifier.weight(1f, fill = false)) { text() }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                dismissButton(close)
                Spacer(Modifier.width(8.dp))
                confirmButton(close)
            }
        }
    }
}

/** 系统默认变暗与自绘遮罩叠加会让玻璃看起来像实心白纸。 */
@Composable
internal fun FloatingWindowDim() {
    val parent = androidx.compose.ui.platform.LocalView.current.parent
    SideEffect {
        (parent as? androidx.compose.ui.window.DialogWindowProvider)?.window?.setDimAmount(0f)
    }
}
