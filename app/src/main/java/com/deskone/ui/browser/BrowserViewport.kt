package com.deskone.ui.browser

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.deskone.theme.*

import com.deskone.data.browser.DesktopViewport

@Composable
internal fun ViewportButton(current: DesktopViewport, apply: (DesktopViewport) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Text(current.width.toString() + "×" + current.height + " · " + current.zoom + "%",
        Modifier.clickable { open = true }.padding(5.dp), color = LocalDeskPalette.current.textSecondary, fontSize = DeskType.caption, maxLines = 1)
    if (!open) return
    var w by remember { mutableStateOf(current.width.toString()) }
    var h by remember { mutableStateOf(current.height.toString()) }
    var zoom by remember { mutableFloatStateOf(current.zoom.toFloat()) }
    val next = runCatching { DesktopViewport(w.toInt(),h.toInt(),zoom.toInt()) }.getOrNull()
    com.deskone.ui.components.GlassPrompt(onDismissRequest = { open = false }, title = { Text("桌面浏览器") }, text = {
        Column {
            Text("网页按比例适应窗口，截图保留设定分辨率")
            Row {
                OutlinedTextField(w, { w = it.filter(Char::isDigit).take(4) }, Modifier.weight(1f), label = { Text("宽度") }, singleLine = true)
                Spacer(Modifier.width(8.dp))
                OutlinedTextField(h, { h = it.filter(Char::isDigit).take(4) }, Modifier.weight(1f), label = { Text("高度") }, singleLine = true)
            }
            if (next == null) Text("最小 320×320，最大 3840×2160 或等量像素")
            Text("页面缩放 " + zoom.toInt() + "%", Modifier.padding(top = 12.dp))
            Slider(zoom, { zoom = it }, valueRange = 50f..200f, steps = 29)
        }
    }, confirmButton = { TextButton(enabled = next != null, onClick = { next?.let(apply); open = false }) { Text("应用") } },
    dismissButton = { TextButton(onClick = { apply(DesktopViewport()); open = false }) { Text("恢复默认") } })
}

@Composable
internal fun Modifier.viewport(size: DesktopViewport, constraints: androidx.compose.ui.unit.Constraints): Modifier {
    val scale = minOf(constraints.maxWidth.toFloat() / size.width, constraints.maxHeight.toFloat() / size.height)
    return with(LocalDensity.current) {
        this@viewport.requiredSize(size.width.toDp(), size.height.toDp()).graphicsLayer(scaleX = scale, scaleY = scale)
    }
}
