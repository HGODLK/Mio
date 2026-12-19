package com.deskone.ui.browser

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.core.content.edit
import androidx.compose.ui.unit.dp
import com.deskone.theme.*

@Composable
internal fun rememberViewport(): MutableState<IntSize> {
    val prefs = LocalContext.current.getSharedPreferences("browser_view", 0)
    val size = remember { mutableStateOf(IntSize(prefs.getInt("width", 0), prefs.getInt("height", 0))) }
    LaunchedEffect(size.value) {
        prefs.edit { putInt("width", size.value.width).putInt("height", size.value.height) }
    }
    return size
}

@Composable
internal fun ViewportButton(size: MutableState<IntSize>) {
    var open by remember { mutableStateOf(false) }
    val current = size.value
    Text(if (current == IntSize.Zero) "自适应" else current.width.toString() + "×" + current.height,
        Modifier.clickable { open = true }.padding(6.dp), color = LocalDeskPalette.current.textSecondary, fontSize = DeskType.caption)
    if (!open) return
    var w by remember { mutableStateOf(current.width.takeIf { it > 0 }?.toString() ?: "1280") }
    var h by remember { mutableStateOf(current.height.takeIf { it > 0 }?.toString() ?: "800") }
    AlertDialog(onDismissRequest = { open = false }, title = { Text("浏览器分辨率") }, text = {
        Column {
            Text("截图像素，宽高各 320 至 2560，等比缩放到面板")
            OutlinedTextField(w, { w = it.filter(Char::isDigit).take(4) }, label = { Text("宽度") }, singleLine = true)
            OutlinedTextField(h, { h = it.filter(Char::isDigit).take(4) }, label = { Text("高度") }, singleLine = true)
        }
    }, confirmButton = {
        TextButton(enabled = w.toIntOrNull() in 320..2560 && h.toIntOrNull() in 320..2560,
            onClick = { size.value = IntSize(w.toInt(), h.toInt()); open = false }) { Text("应用") }
    }, dismissButton = { TextButton(onClick = { size.value = IntSize.Zero; open = false }) { Text("恢复自适应") } })
}

@Composable
internal fun Modifier.viewport(size: IntSize, constraints: androidx.compose.ui.unit.Constraints): Modifier {
    if (size == IntSize.Zero) return fillMaxSize()
    val scale = minOf(constraints.maxWidth.toFloat() / size.width, constraints.maxHeight.toFloat() / size.height)
    return with(LocalDensity.current) {
        this@viewport.requiredSize(size.width.toDp(), size.height.toDp()).graphicsLayer(scaleX = scale, scaleY = scale)
    }
}
