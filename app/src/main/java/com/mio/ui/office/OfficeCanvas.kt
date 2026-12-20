package com.mio.ui.office

import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import org.json.JSONArray

internal data class CanvasInfo(val kind: String, val index: Int, val count: Int, val playing: Boolean, val names: List<String>)

internal fun canvasInfo(raw: String): CanvasInfo? = runCatching {
    val data = JSONArray(raw)
    val names = data.optJSONArray(4)
    CanvasInfo(data.getString(0), data.optInt(1), data.optInt(2).coerceAtLeast(1),
        data.optBoolean(3), List(names?.length() ?: 0) { names!!.optString(it) })
}.getOrNull()

// 仅在本地引擎页面安装一次。让放映画布留在宿主窗口中，避免 WebChromeClient 接管全屏。
internal const val CanvasProbe = """
(() => {
  if (typeof app === 'undefined' || !app.map || !app.map._docLoaded) return null;
  const m = app.map, canvas = document.getElementById('document-canvas');
  if (window.mioControls?.status()) return ["presentation",m.getCurrentPartNumber(),m.getNumberOfParts(),true,[]];
  if (!canvas || !canvas.clientWidth || !canvas.clientHeight ||
      canvas.style.visibility === 'hidden') return null;
  window.mioControls?.markers();
  if (document.body.classList.contains('mio-playing')) return null;
  const visible = e => e && e.getClientRects().length && getComputedStyle(e).visibility === 'visible';
  const root = document.getElementById('document-container');
  const rect = root?.getBoundingClientRect();
  if (getComputedStyle(document.documentElement).getPropertyValue('--mio-canvas-only').trim() !== '1'
      || !visible(canvas) || !rect || rect.width < innerWidth - 3 || rect.height < innerHeight - 3
      || Math.abs(rect.top) > 3 || Math.abs(rect.left) > 3 ||
      ['navigation-sidebar','toolbar-wrapper','mobile-edit-button','main-menu','toolbar-down',
       'spreadsheet-toolbar','slide-sorter','navigator-floating-icon','viewMode']
       .some(id => visible(document.getElementById(id)))) return false;
  if (!window.mioReader) {
    window.mioReader = true;
    const request = Element.prototype.requestFullscreen;
    const exit = document.exitFullscreen?.bind(document);
    let presenter;
    Element.prototype.requestFullscreen = function(...args) {
      if (this.id !== 'presenter-container') return request.apply(this,args);
      presenter = this;
      Object.defineProperty(document,'fullscreenElement',{configurable:true,get:()=>presenter});
      setTimeout(()=>document.dispatchEvent(new Event('fullscreenchange')),0);
      return Promise.resolve();
    };
    document.exitFullscreen = () => {
      if (!presenter) return exit?.();
      presenter = null;
      delete document.fullscreenElement;
      document.dispatchEvent(new Event('fullscreenchange'));
      return Promise.resolve();
    };
    window.dispatchEvent(new Event('resize'));
    if (typeof m.invalidateSize === "function") m.invalidateSize();
    if (m.stateChangeHandler?.getItemValue?.('.uno:SpellOnline') === 'true')
      m.sendUnoCommand('.uno:SpellOnline');
  }
  const kind=m.getDocType(), sheet=kind==='spreadsheet';
  return [kind,m.getCurrentPartNumber(),m.getNumberOfParts(),
    false,sheet ? m._docLayer._partNames : []];
})()
"""

@Composable
internal fun ReaderInput(host: OfficeHost, modifier: Modifier) {
    var zoom by remember { mutableFloatStateOf(1f) }
    Box(modifier.readSelection(host).pointerInput(host) {
        detectTransformGestures { _, pan, scale, _ ->
            zoom *= scale
            if (zoom > 1.13f || zoom < .88f) {
                host.zoom(zoom > 1f)
                zoom = 1f
            }
            if (pan.x != 0f || pan.y != 0f) host.pan(-pan.x / density, -pan.y / density)
        }
    }.pointerInput(host) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent()
                if (event.type == PointerEventType.Scroll) {
                    val delta = event.changes.first().scrollDelta
                    host.pan(delta.x * 60, delta.y * 60)
                    event.changes.forEach { it.consume() }
                }
            }
        }
    })
}

@Composable
internal fun ReaderBar(host: OfficeHost, info: CanvasInfo, images: List<String>, selectImage: () -> Unit) {
    val palette = com.mio.theme.LocalDeskPalette.current
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (info.playing) {
            TextButton({ host.action("app.map.slideShowPresenter._slideShowNavigator.rewindEffect()") }) { Text("上一步") }
            TextButton({ host.action("app.map.slideShowPresenter._slideShowNavigator.dispatchEffect()") }) { Text("下一步") }
            TextButton({ host.action("window.mioControls.stop()") }) { Text("结束放映") }
            return@Row
        }
        val ppt = info.kind == "presentation"
        val sheet = info.kind == "spreadsheet"
        if (sheet || info.kind == "text") TextButton({ host.copySelection() }) { Text("复制") }
        if (ppt) TextButton({ host.action("window.mioControls.play()") }) { Text("放映") }
        if (ppt || sheet) {
            var selecting by remember { mutableStateOf(false) }
            TextButton({ host.part(info.index - 1) }, enabled = info.index > 0) { Text("‹") }
            var anchor by remember { mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
            Box {
                TextButton({ selecting = true }, com.mio.ui.components.BoundsReporter { anchor = it }) {
                    Text(info.names.getOrNull(info.index) ?: "${info.index + 1} / ${info.count}")
                }
                com.mio.ui.components.AnchoredPopup(selecting, { selecting = false }, anchor) {
                    com.mio.ui.components.WindowGlass(shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp)) {
                    androidx.compose.foundation.lazy.LazyColumn(Modifier.width(178.dp).heightIn(max = 240.dp)) {
                        items(info.count) { index ->
                            TextButton({ selecting = false; host.part(index) }, Modifier.fillMaxWidth()) {
                                Text(info.names.getOrNull(index) ?: "第 ${index + 1} 页",
                                    color = if (index == info.index) palette.accent else palette.textPrimary)
                            }
                        }
                    }
                }
                }
            }
            TextButton({ host.part(info.index + 1) }, enabled = info.index + 1 < info.count) { Text("›") }
        }
        if (images.isNotEmpty()) TextButton(selectImage) { Text("图片") }
        TextButton({ host.zoom(false) }) { Text("−") }
        TextButton({ host.zoom(true) }) { Text("＋") }
    }
}
