package com.deskone.ui.chat

import android.graphics.BitmapFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.deskone.theme.LocalDeskPalette
import com.deskone.ui.ProvideUiScaleDensity
import com.deskone.ui.components.DeskIconButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 全屏看图浮层：ViewedImages 与浏览器截图组共用同一套遮罩、圆角容器与右上角关闭按钮。
 * 内容由调用方铺满浮层（图片 + 可选角注），关闭按钮始终覆盖在最上层。
 */
@Composable
internal fun ImageLightbox(
    onDismiss: () -> Unit,
    content: @Composable BoxScope.() -> Unit,
) {
    val palette = LocalDeskPalette.current
    Dialog(onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        // Dialog 是独立窗口，自带 AndroidComposeView 会重置 LocalDensity；在内容最外层补回整体界面缩放。
        ProvideUiScaleDensity {
            Box(Modifier.fillMaxSize(0.92f).clip(RoundedCornerShape(18.dp)).background(palette.container)) {
                content()
                DeskIconButton(Icons.Rounded.Close, "关闭", onDismiss, Modifier.align(Alignment.TopEnd))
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
