package com.deskone.ui.office

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

/** Android 原生 PdfRenderer：只渲染当前页，支持翻页、缩放和平移，大文档不一次性解码。 */
@Composable
fun PdfPreview(file: File, modifier: Modifier = Modifier) {
    val palette = LocalDeskPalette.current
    val descriptor = remember(file.path) { runCatching { ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY) }.getOrNull() }
    val renderer = remember(descriptor) { descriptor?.let { runCatching { PdfRenderer(it) }.getOrNull() } }
    DisposableEffect(renderer) {
        onDispose { runCatching { renderer?.close() } }
    }
    if (renderer == null) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("无法读取 PDF：文件损坏或未受支持", color = palette.textMuted, fontSize = DeskType.detail)
        }
        return
    }
    var page by remember(renderer) { mutableIntStateOf(0) }
    var zoom by remember(renderer) { mutableFloatStateOf(1f) }
    var offsetX by remember(renderer) { mutableFloatStateOf(0f) }
    var offsetY by remember(renderer) { mutableFloatStateOf(0f) }
    val renderMutex = remember(renderer) { Mutex() }
    val bitmap by produceState<ImageBitmap?>(null, renderer, page) {
        value = withContext(Dispatchers.IO) {
            renderMutex.withLock {
                runCatching {
                    if (page !in 0 until renderer.pageCount) return@withLock null
                    renderer.openPage(page).use { pdfPage ->
                        val targetWidth = 1400
                        val targetHeight = (targetWidth * pdfPage.height.toFloat() / pdfPage.width.coerceAtLeast(1)).roundToInt().coerceAtLeast(1)
                        val bitmap = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
                        bitmap.eraseColor(AndroidColor.WHITE)
                        pdfPage.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        bitmap.asImageBitmap()
                    }
                }.getOrNull()
            }
        }
    }
    val transformState = rememberTransformableState { zoomChange, panChange, _ ->
        zoom = (zoom * zoomChange).coerceIn(0.75f, 4f)
        offsetX += panChange.x
        offsetY += panChange.y
    }
    Box(modifier.fillMaxSize().background(palette.lowest), contentAlignment = Alignment.Center) {
        val current = bitmap
        if (current != null) {
            Image(
                bitmap = current,
                contentDescription = "PDF 第 ${page + 1} 页",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().clipToBounds().transformable(transformState)
                    .graphicsLayer {
                        scaleX = zoom; scaleY = zoom; translationX = offsetX; translationY = offsetY
                    }.padding(14.dp),
            )
        } else {
            Text("正在渲染第 ${page + 1} 页…", color = palette.textMuted, fontSize = DeskType.detail)
        }
        Row(
            Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp).clip(RoundedCornerShape(99.dp)).background(palette.container.copy(alpha = 0.94f))
                .padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            PdfAction("上一页", enabled = page > 0) { page--; offsetX = 0f; offsetY = 0f }
            Text("${page + 1} / ${renderer.pageCount}", color = palette.textSecondary, fontSize = DeskType.caption, modifier = Modifier.padding(horizontal = 6.dp))
            PdfAction("下一页", enabled = page < renderer.pageCount - 1) { page++; offsetX = 0f; offsetY = 0f }
            PdfAction("−") { zoom = (zoom - 0.25f).coerceAtLeast(0.75f) }
            Text("${(zoom * 100).roundToInt()}%", color = palette.textSecondary, fontSize = DeskType.caption)
            PdfAction("+") { zoom = (zoom + 0.25f).coerceAtMost(4f) }
            PdfAction("重置") { zoom = 1f; offsetX = 0f; offsetY = 0f }
        }
    }
}

@Composable
private fun PdfAction(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    val palette = LocalDeskPalette.current
    Text(
        label,
        color = if (enabled) palette.textSecondary else palette.textMuted.copy(alpha = 0.4f),
        fontSize = DeskType.caption,
        modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(enabled = enabled, onClick = onClick).padding(horizontal = 8.dp, vertical = 5.dp),
    )
}
