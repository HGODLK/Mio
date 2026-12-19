package com.deskone.ui.chat

import android.graphics.BitmapFactory
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.deskone.AppGraph
import com.deskone.core.model.ToolCallState
import com.deskone.core.model.ToolCallStatus
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import com.deskone.ui.components.DeskIconButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal fun ToolCallState.isViewedImage() = status == ToolCallStatus.SUCCESS &&
    (imageIds.isNotEmpty() || name.lowercase() in setOf("view_image", "read_image"))

private data class ViewedImage(val id: String?, val path: String?)

@Composable
internal fun ViewedImages(graph: AppGraph, threadId: String, tools: List<ToolCallState>) {
    val palette = LocalDeskPalette.current
    val images = remember(tools) {
        tools.flatMap { tool ->
            val path = tool.targetPath ?: runCatching { JSONObject(tool.argumentsJson).optString("path") }.getOrNull()
            if (tool.imageIds.isEmpty()) listOf(ViewedImage(null, path))
            else tool.imageIds.map { ViewedImage(it, path.takeIf { tool.imageIds.size == 1 }) }
        }
    }
    Gallery(graph, threadId, images, true)
}

@Composable
internal fun SentGallery(graph: AppGraph, threadId: String, ids: List<String>, viewed: Boolean) {
    if (ids.isNotEmpty()) Gallery(graph, threadId, ids.map { ViewedImage(it,null) }, viewed)
}

@Composable
private fun Gallery(graph: AppGraph, threadId: String, images: List<ViewedImage>, viewed: Boolean) {
    val palette = LocalDeskPalette.current
    var open by remember { mutableStateOf(!viewed || images.any { it.path != null || it.id?.startsWith("local-") != true }) }
    var selected by remember { mutableStateOf<ViewedImage?>(null) }
    if (viewed) Row(Modifier.clip(RoundedCornerShape(8.dp)).clickable { open = !open }.padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        Icon(Icons.Rounded.PhotoLibrary, null, Modifier.size(16.dp), tint = palette.textMuted)
        Text("已查看 " + images.size + " 张图片", color = palette.textSecondary, fontSize = DeskType.detail)
        Text(if (open) "⌃" else "⌄", color = palette.textMuted, fontSize = DeskType.detail)
    }
    ProcessReveal(open) {
        LazyRow(Modifier.widthIn(max = (images.size * 152 + 22).dp).padding(start = if (viewed) 22.dp else 0.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(images.size) { index ->
                val image = images[index]
                Preview(graph, threadId, image, false, Modifier.size(144.dp, 92.dp).clip(RoundedCornerShape(12.dp))
                    .background(palette.low).clickable { selected = image })
            }
        }
    }
    selected?.let { image ->
        Dialog({ selected = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Box(Modifier.fillMaxSize(0.92f).clip(RoundedCornerShape(18.dp)).background(palette.container)) {
                Preview(graph, threadId, image, true, Modifier.fillMaxSize().padding(16.dp))
                DeskIconButton(Icons.Rounded.Close, "关闭", { selected = null }, Modifier.align(Alignment.TopEnd))
            }
        }
    }
}

@Composable
private fun Preview(graph: AppGraph, threadId: String, image: ViewedImage, large: Boolean, modifier: Modifier) {
    val palette = LocalDeskPalette.current
    var loading by remember(image) { mutableStateOf(true) }
    val bitmap by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, threadId, image, large) {
        val data = image.id?.let { graph.agent.viewedImage(threadId, it) }
            ?: image.path?.takeIf { it.isNotBlank() }?.let { graph.workspace.readBytes(it) }
        value = if (data == null) null else withContext(Dispatchers.Default) {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(data, 0, data.size, opts)
            val max = if (large) 2560 else 480
            while (maxOf(opts.outWidth, opts.outHeight) / opts.inSampleSize.coerceAtLeast(1) > max) {
                opts.inSampleSize = opts.inSampleSize.coerceAtLeast(1) * 2
            }
            opts.inJustDecodeBounds = false
            BitmapFactory.decodeByteArray(data, 0, data.size, opts)?.asImageBitmap()
        }
        loading = false
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        val loaded = bitmap
        if (loaded != null) Image(loaded, image.path ?: "已查看的图像", Modifier.fillMaxSize(),
            contentScale = if (large) ContentScale.Fit else ContentScale.Crop)
        else Text(if (loading) "加载中…" else "图像不可用", color = palette.textMuted, fontSize = DeskType.caption)
    }
}
