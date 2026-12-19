package com.deskone.ui.chat

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.deskone.data.browser.BrowserCapture
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** 缩略图与查看大图的最大解码边长：缩略图够用即可，大图保留细节但限制内存。 */
private const val CaptureThumbMaxPx = 480
private const val CaptureLargeMaxPx = 2560

private val CaptureTileWidth = 144.dp
private val CaptureTileHeight = 92.dp

private val CaptureClockFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

/**
 * 浏览器截图标注文案（纯函数）：时间 + 整页尺寸或局部区域尺寸，例如 “14:32 · 局部 320×200”“14:32 · 整页 1280×800”。
 * 没有记录时间（createdAt <= 0）时只显示区域信息。
 */
internal fun browserCaptureCaption(capture: BrowserCapture, zone: ZoneId = ZoneId.systemDefault()): String {
    val region = capture.region
    val area = if (region != null) "局部 ${region.width}×${region.height}" else "整页 ${capture.width}×${capture.height}"
    return if (capture.createdAt > 0L) {
        "${CaptureClockFormat.format(Instant.ofEpochMilli(capture.createdAt).atZone(zone))} · $area"
    } else {
        area
    }
}

/**
 * 当前助手消息末尾的浏览器截图组：标题 + 横向滚动的缩略图（带时间与整页/局部区域提示），点按打开全屏大图。
 * captures 来自进程内 BrowserCaptureStore，按会话过滤去重、按时间从旧到新；图片解码按 capture.id 记忆，重组不重复解码。
 */
@Composable
internal fun BrowserCaptureGallery(captures: List<BrowserCapture>, modifier: Modifier = Modifier) {
    if (captures.isEmpty()) return
    val palette = LocalDeskPalette.current
    var selected by remember { mutableStateOf<BrowserCapture?>(null) }
    // 缩略图在窗口中的位置：大图从这里展开，关闭时收回原处。
    var origin by remember { mutableStateOf(Rect.Zero) }
    Column(modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(Icons.Rounded.PhotoLibrary, contentDescription = null, tint = palette.textMuted, modifier = Modifier.size(14.dp))
            Text("浏览器截图", color = palette.textMuted, fontSize = DeskType.caption, fontWeight = FontWeight.Medium)
            if (captures.size > 1) Text("· ${captures.size} 张", color = palette.textMuted, fontSize = DeskType.caption)
        }
        Spacer(Modifier.height(6.dp))
        LazyRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(captures, key = { it.id }) { capture ->
                CaptureTile(capture = capture, onClick = { rect -> origin = rect; selected = capture })
            }
        }
    }
    selected?.let { capture -> CaptureLightbox(capture = capture, origin = origin, onDismiss = { selected = null }) }
}

@Composable
private fun CaptureTile(capture: BrowserCapture, onClick: (Rect) -> Unit) {
    val palette = LocalDeskPalette.current
    val caption = remember(capture.id, capture.createdAt) { browserCaptureCaption(capture) }
    var loading by remember(capture.id) { mutableStateOf(true) }
    val bitmap by produceState<ImageBitmap?>(initialValue = null, capture.id) {
        value = decodeImageBitmap(capture.png, CaptureThumbMaxPx)
        loading = false
    }
    var bounds by remember(capture.id) { mutableStateOf(Rect.Zero) }
    Column(
        modifier = Modifier
            .width(CaptureTileWidth)
            .clip(RoundedCornerShape(12.dp))
            .onGloballyPositioned { bounds = it.boundsInWindow() }
            .clickable { onClick(bounds) },
    ) {
        Box(
            modifier = Modifier.fillMaxWidth().height(CaptureTileHeight).background(palette.low),
            contentAlignment = Alignment.Center,
        ) {
            val loaded = bitmap
            if (loaded != null) {
                Image(
                    bitmap = loaded,
                    contentDescription = "浏览器截图 · $caption",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            } else {
                Text(if (loading) "加载中…" else "图像不可用", color = palette.textMuted, fontSize = DeskType.micro)
            }
        }
        Spacer(Modifier.height(3.dp))
        Text(
            text = caption,
            color = palette.textMuted,
            fontSize = DeskType.micro,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 2.dp),
        )
    }
}

/** 全屏查看单张浏览器截图：复用共享的 ImageLightbox 样式，底部标注时间与区域。 */
@Composable
private fun CaptureLightbox(capture: BrowserCapture, origin: Rect, onDismiss: () -> Unit) {
    val palette = LocalDeskPalette.current
    val caption = remember(capture.id, capture.createdAt) { browserCaptureCaption(capture) }
    var loading by remember(capture.id) { mutableStateOf(true) }
    val bitmap by produceState<ImageBitmap?>(initialValue = null, capture.id) {
        value = decodeImageBitmap(capture.png, CaptureLargeMaxPx)
        loading = false
    }
    ImageLightbox(onDismiss = onDismiss, origin = origin) {
        val loaded = bitmap
        if (loaded != null) {
            Image(
                bitmap = loaded,
                contentDescription = "浏览器截图大图 · $caption",
                modifier = Modifier.fillMaxSize().padding(16.dp),
                contentScale = ContentScale.Fit,
            )
        } else {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(if (loading) "加载中…" else "图像不可用", color = palette.textMuted, fontSize = DeskType.caption)
            }
        }
        Text(
            text = "浏览器截图 · $caption",
            color = palette.textSecondary,
            fontSize = DeskType.caption,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 18.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(palette.low.copy(alpha = 0.92f))
                .padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}