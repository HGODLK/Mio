package com.deskone.ui.office

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import com.deskone.motion.deskTween
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.roundToInt

private fun renderPdfPage(renderer: PdfRenderer, pageIndex: Int, targetWidth: Int): ImageBitmap? = runCatching {
    if (pageIndex !in 0 until renderer.pageCount) return@runCatching null
    renderer.openPage(pageIndex).use { pdfPage ->
        val targetHeight = (targetWidth * pdfPage.height.toFloat() / pdfPage.width.coerceAtLeast(1)).roundToInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(AndroidColor.WHITE)
        pdfPage.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        bitmap.asImageBitmap()
    }
}.getOrNull()

/** Android 原生 PdfRenderer：只渲染当前页，支持翻页方向动画、页码跳转、缩放平移与按需缩略图。 */
@Composable
fun PdfPreview(file: File, modifier: Modifier = Modifier) {
    val palette = LocalDeskPalette.current
    val descriptor = remember(file.path) { runCatching { ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY) }.getOrNull() }
    val renderer = remember(descriptor) { descriptor?.let { runCatching { PdfRenderer(it) }.getOrNull() } }
    val renderMutex = remember(renderer) { Mutex() }
    DisposableEffect(renderer, descriptor) {
        onDispose {
            // 原生渲染可能在取消后继续；等当前页关闭后再释放文件。
            kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
                renderMutex.withLock { runCatching { if (renderer == null) descriptor?.close() else renderer.close() } }
            }
        }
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
    var showThumbs by remember(renderer) { mutableStateOf(false) }
    var editingPage by remember(renderer) { mutableStateOf(false) }
    var pageInput by remember(renderer) { mutableStateOf("") }
    // 翻页时保留上一页画面直到新页渲染完成，避免中间出现空白闪烁。
    var bitmap by remember(renderer) { mutableStateOf<ImageBitmap?>(null) }
    var rendering by remember(renderer) { mutableStateOf(true) }
    var shownPage by remember(renderer) { mutableIntStateOf(-1) }
    LaunchedEffect(renderer, page) {
        rendering = true
        val target = page
        val next = withContext(Dispatchers.IO) { renderMutex.withLock { renderPdfPage(renderer, target, 1400) } }
        bitmap = next
        shownPage = target
        rendering = false
    }
    fun jumpTo(target: Int) {
        val clamped = target.coerceIn(0, renderer.pageCount - 1)
        if (clamped == page) return
        page = clamped
        zoom = 1f
        offsetX = 0f
        offsetY = 0f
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
                contentDescription = "PDF 第 ${shownPage + 1} 页",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().clipToBounds().transformable(transformState).officePageFlip(shownPage).graphicsLayer {
                    scaleX = zoom; scaleY = zoom
                    translationX = offsetX
                    translationY = offsetY
                }.padding(14.dp),
            )
        } else {
            Text(if (rendering) "正在渲染第 ${page + 1} 页…" else "无法渲染此页", color = palette.textMuted, fontSize = DeskType.detail)
        }
        if (rendering && current != null) {
            Text("正在渲染…", color = palette.textMuted, fontSize = DeskType.micro, modifier = Modifier.align(Alignment.TopCenter).padding(top = 12.dp))
        }
        Column(
            Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (showThumbs) {
                LazyRow(
                    Modifier.widthIn(max = 520.dp).clip(RoundedCornerShape(12.dp)).background(palette.container.copy(alpha = 0.96f))
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items((0 until renderer.pageCount).toList()) { index ->
                        PdfThumbnail(renderer, renderMutex, index, index == page) { jumpTo(index) }
                    }
                }
            }
            Row(
                Modifier.clip(RoundedCornerShape(99.dp)).background(palette.container.copy(alpha = 0.94f))
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                PdfAction("上一页", enabled = page > 0) { jumpTo(page - 1) }
                if (editingPage) {
                    BasicTextField(
                        value = pageInput,
                        onValueChange = { input -> pageInput = input.filter(Char::isDigit).take(5) },
                        singleLine = true,
                        textStyle = TextStyle(fontFamily = com.deskone.theme.SarasaUi, color = palette.textPrimary, fontSize = DeskType.caption),
                        modifier = Modifier.width(44.dp).clip(RoundedCornerShape(6.dp)).background(palette.high).padding(horizontal = 6.dp, vertical = 4.dp),
                    )
                    PdfAction("前往", enabled = pageInput.toIntOrNull() != null) {
                        pageInput.toIntOrNull()?.let { jumpTo(it - 1) }
                        editingPage = false
                    }
                    PdfAction("取消") { editingPage = false }
                } else {
                    Text(
                        "${page + 1} / ${renderer.pageCount}",
                        color = palette.textSecondary,
                        fontSize = DeskType.caption,
                        modifier = Modifier.clip(RoundedCornerShape(8.dp))
                            .clickable { pageInput = "${page + 1}"; editingPage = true }
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                    )
                }
                PdfAction("下一页", enabled = page < renderer.pageCount - 1) { jumpTo(page + 1) }
                PdfAction("−") { zoom = (zoom - 0.25f).coerceAtLeast(0.75f) }
                Text("${(zoom * 100).roundToInt()}%", color = palette.textSecondary, fontSize = DeskType.caption)
                PdfAction("+") { zoom = (zoom + 0.25f).coerceAtMost(4f) }
                PdfAction("重置") { zoom = 1f; offsetX = 0f; offsetY = 0f }
                PdfAction(if (showThumbs) "收起缩略图" else "缩略图") { showThumbs = !showThumbs }
            }
        }
    }
}

/** 单页缩略图按需渲染：只组合可见项，小尺寸位图，共用渲染互斥锁。 */
@Composable
private fun PdfThumbnail(renderer: PdfRenderer, mutex: Mutex, pageIndex: Int, selected: Boolean, onClick: () -> Unit) {
    val palette = LocalDeskPalette.current
    val bitmap by produceState<ImageBitmap?>(null, renderer, pageIndex) {
        value = withContext(Dispatchers.IO) { mutex.withLock { renderPdfPage(renderer, pageIndex, 160) } }
    }
    val edge by animateColorAsState(if (selected) palette.accent else palette.subtle, deskTween(140), label = "PDF 缩略图选中")
    Column(
        Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onClick).padding(2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Box(
            Modifier.size(width = 60.dp, height = 80.dp).clip(RoundedCornerShape(4.dp)).background(Color.White)
                .border(if (selected) 2.dp else 1.dp, edge, RoundedCornerShape(4.dp)),
            contentAlignment = Alignment.Center,
        ) {
            val current = bitmap
            if (current != null) Image(current, contentDescription = "第 ${pageIndex + 1} 页缩略图", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
            else Text("…", color = palette.textMuted, fontSize = DeskType.micro)
        }
        Text("${pageIndex + 1}", color = if (selected) palette.accent else palette.textMuted, fontSize = DeskType.micro)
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