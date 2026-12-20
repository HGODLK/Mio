package com.deskone.ui.office

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.deskone.motion.retainedSwitch
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.deskone.motion.deskTween
import com.deskone.ui.ProvideUiScaleDensity
import kotlinx.coroutines.launch

/** 共享旧页绘制结果，不重复创建解析器。 */
@Composable
internal fun Modifier.officePageFlip(page: Int): Modifier {
    val previous = remember { intArrayOf(page) }
    val direction = remember(page) { page.compareTo(previous[0]) }
    androidx.compose.runtime.SideEffect { previous[0] = page }
    return retainedSwitch(page, direction = direction)
}

/**
 * 全屏浮层进退动画：关闭时先播完退场动画再让宿主切回内嵌，
 * 期间只保留全屏这一份播放器/幻灯片，避免音视频或 PPT 双挂。
 */
@Composable
internal fun OfficeFullscreenGate(
    onExited: () -> Unit,
    content: @Composable BoxScope.(close: () -> Unit) -> Unit,
) {
    val progress = remember { Animatable(0f) }
    var closing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { progress.animateTo(1f, deskTween(220)) }
    val close: () -> Unit = {
        if (!closing) {
            closing = true
            scope.launch {
                progress.animateTo(0f, deskTween(180))
                onExited()
            }
        }
    }
    Dialog(
        onDismissRequest = close,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        // Dialog 是独立窗口，自带 AndroidComposeView 会重置 LocalDensity；在内容最外层补回整体界面缩放。
        val view = androidx.compose.ui.platform.LocalView.current
        androidx.compose.runtime.DisposableEffect(view) {
            val window = (view.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window
            val bars = window?.let { androidx.core.view.WindowCompat.getInsetsController(it, view) }
            bars?.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars?.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            onDispose { bars?.show(androidx.core.view.WindowInsetsCompat.Type.systemBars()) }
        }
        ProvideUiScaleDensity {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = progress.value))) {
                Box(
                    Modifier.fillMaxSize().graphicsLayer {
                        val p = progress.value
                        alpha = p
                        val scale = 0.94f + 0.06f * p
                        scaleX = scale
                        scaleY = scale
                    },
                ) {
                    content(close)
                }
            }
        }
    }
}