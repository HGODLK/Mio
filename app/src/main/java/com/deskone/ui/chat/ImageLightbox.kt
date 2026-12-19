package com.deskone.ui.chat

import android.graphics.BitmapFactory
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.deskone.motion.deskTween
import com.deskone.theme.LocalDeskPalette
import com.deskone.ui.ProvideUiScaleDensity
import com.deskone.ui.components.DeskIconButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 全屏看图浮层：ViewedImages 与浏览器截图组共用同一套遮罩、圆角容器与右上角关闭按钮。
 * 内容由调用方铺满浮层（图片 + 可选角注），关闭按钮始终覆盖在最上层。
 * 传入缩略图在窗口中的位置 [origin] 时，大图从缩略图处放大展开，关闭时收回原处再销毁；
 * 缩放与透明度只在 graphicsLayer 里读帧，不参与布局。
 */
@Composable
internal fun ImageLightbox(
    onDismiss: () -> Unit,
    origin: Rect? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val palette = LocalDeskPalette.current
    val scope = rememberCoroutineScope()
    val progress = remember { Animatable(0f) }
    var closing by remember { mutableStateOf(false) }
    var container by remember { mutableStateOf(Rect.Zero) }
    fun requestClose() {
        if (closing) return
        closing = true
        scope.launch {
            progress.animateTo(0f, deskTween(ChatRevealExitMillis))
            onDismiss()
        }
    }
    LaunchedEffect(Unit) {
        // 先按起始态布局一帧，再开始放大展开，避免首帧直接闪出成品。
        withFrameNanos { }
        progress.animateTo(1f, deskTween(ChatEntranceMillis))
    }
    Dialog(onDismissRequest = { requestClose() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        // Dialog 是独立窗口，自带 AndroidComposeView 会重置 LocalDensity；在内容最外层补回整体界面缩放。
        ProvideUiScaleDensity {
            // 组合期读取容器位置，布局落定后更新 lambda 捕获值，保证位移计算用到真实容器矩形。
            val containerRect = container
            Box(
                Modifier.fillMaxSize(0.92f)
                    .onGloballyPositioned { container = it.boundsInWindow() }
                    .graphicsLayer {
                        val p = progress.value.coerceIn(0f, 1f)
                        alpha = p
                        val src = origin
                        if (src != null && src.width > 0f && src.height > 0f && size.width > 0 && size.height > 0) {
                            val sx = (src.width / size.width).coerceIn(0.2f, 1f)
                            val sy = (src.height / size.height).coerceIn(0.2f, 1f)
                            scaleX = 1f + (sx - 1f) * (1f - p)
                            scaleY = 1f + (sy - 1f) * (1f - p)
                            if (containerRect.width > 0f && containerRect.height > 0f) {
                                translationX = (src.center.x - containerRect.center.x) * (1f - p)
                                translationY = (src.center.y - containerRect.center.y) * (1f - p)
                            }
                        }
                    }
                    .clip(RoundedCornerShape(18.dp))
                    .background(palette.container),
            ) {
                content()
                DeskIconButton(Icons.Rounded.Close, "关闭", { requestClose() }, Modifier.align(Alignment.TopEnd))
            }
        }
    }
}

/**
 * 在后台调度器按最大边长降采样解码图片字节（内存中的 PNG/JPEG 等）；字节为空或无法解码时返回 null。
 * 缩略图用较小上限、全屏大图用较大上限，避免直接解码原图占用过多内存。
 */
internal suspend fun decodeImageBitmap(bytes: ByteArray?, maxDimension: Int): ImageBitmap? {
    if (bytes == null || bytes.isEmpty()) return null
    return withContext(Dispatchers.Default) {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        while (maxOf(opts.outWidth, opts.outHeight) / opts.inSampleSize.coerceAtLeast(1) > maxDimension) {
            opts.inSampleSize = opts.inSampleSize.coerceAtLeast(1) * 2
        }
        opts.inJustDecodeBounds = false
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.asImageBitmap()
    }
}