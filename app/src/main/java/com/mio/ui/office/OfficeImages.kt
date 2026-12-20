package com.mio.ui.office

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import com.mio.theme.LocalDeskPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.ZipFile

// 直接按条目读取内嵌图片，不释放文件到磁盘，也不允许编辑原文档。
internal fun embeddedImages(file: File): List<String> = runCatching {
    ZipFile(file).use { zip ->
        zip.entries().asSequence().filter { entry ->
            entry.size in 1..32_000_000L &&
                listOf("ppt/media/", "word/media/", "xl/media/", "Pictures/").any { entry.name.startsWith(it) } &&
                entry.name.substringAfterLast('.').lowercase() in setOf("png", "jpg", "jpeg", "gif", "webp", "bmp")
        }.map { it.name }.take(2048).toList()
    }
}.getOrDefault(emptyList())

private fun readImage(file: File, name: String) = runCatching {
    ZipFile(file).use { zip ->
        val entry = requireNotNull(zip.getEntry(name))
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true; inSampleSize = 1 }
        zip.getInputStream(entry).use { BitmapFactory.decodeStream(it, null, opts) }
        require(opts.outWidth > 0 && opts.outHeight > 0)
        opts.inJustDecodeBounds = false
        while (maxOf(opts.outWidth, opts.outHeight) / opts.inSampleSize > 2048) opts.inSampleSize *= 2
        zip.getInputStream(entry).use { BitmapFactory.decodeStream(it, null, opts)?.asImageBitmap() }
    }
}.getOrNull()

@Composable
internal fun OfficeImages(file: File, images: List<String>, close: () -> Unit) {
    var index by remember { mutableIntStateOf(0) }
    val name = images[index]
    androidx.activity.compose.BackHandler(onBack = close)
    Column(Modifier.fillMaxSize().background(LocalDeskPalette.current.base)) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            key(name) {
                val image by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null) {
                    value = withContext(Dispatchers.IO) { readImage(file, name) }
                }
                image?.let { Image(it, name, Modifier.fillMaxSize()) } ?: Text(name.substringAfterLast('/'))
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton({ index-- }, enabled = index > 0) { Text("‹") }
            Text("${index + 1} / ${images.size}")
            TextButton({ index++ }, enabled = index < images.lastIndex) { Text("›") }
            TextButton(close) { Text("返回文档") }
        }
    }
}
