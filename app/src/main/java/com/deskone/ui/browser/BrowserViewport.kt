package com.deskone.ui.browser

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.deskone.data.browser.BrowserFitMode
import com.deskone.data.browser.DesktopViewport
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import com.deskone.ui.components.AnchoredPopup
import com.deskone.ui.components.WindowGlass
import com.deskone.ui.components.DeskDivider

/**
 * 地址栏旁的分辨率入口（宽窗格显示“分辨率 · 百分比”，中等宽度只显示分辨率）。
 * 它只负责展示文案与上报锚点，弹层展开状态由 BrowserTabPane 统一持有，
 * 这样工具条上常驻的缩放百分比也能打开同一个弹层。
 * [onOpen] 传入入口在窗口中的位置作为弹层锚点，并用于用户开始调整视口时接管并停止 Agent。
 */
@Composable
internal fun ViewportMenuButton(
    label: String,
    onOpen: (Rect) -> Unit,
) {
    val palette = LocalDeskPalette.current
    var bounds by remember { mutableStateOf(Rect.Zero) }
    BrowserPressBox(
        onClick = { onOpen(bounds) },
        modifier = Modifier
            .onGloballyPositioned { bounds = it.boundsInWindow() }
            .height(30.dp)
            .clip(RoundedCornerShape(10.dp)),
    ) {
        Row(
            modifier = Modifier.fillMaxHeight().padding(horizontal = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                Icons.Rounded.AspectRatio,
                contentDescription = "分辨率与缩放",
                tint = palette.textSecondary,
                modifier = Modifier.size(15.dp),
            )
            Text(
                label,
                color = palette.textSecondary,
                fontSize = DeskType.caption,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * 悬浮玻璃视口弹层：显示方式 / 桌面分辨率 / 页面缩放（− 百分比 +，可点开预设档位）/ 恢复默认。
 * 所有修改立即应用；[onApply] 由调用方统一处理“先停止 Agent 接管，再更新视口”。
 */
@Composable
internal fun ViewportMenuPopup(
    expanded: Boolean,
    anchorBounds: Rect,
    viewport: DesktopViewport,
    onDismiss: () -> Unit,
    onApply: (DesktopViewport) -> Unit,
) {
    AnchoredPopup(
        expanded = expanded,
        onDismiss = onDismiss,
        anchorBounds = anchorBounds,
        modifier = Modifier.width(332.dp),
    ) {
        ViewportMenu(
            viewport = viewport,
            onApply = onApply,
            onClose = onDismiss,
        )
    }
}

@Composable
private fun ViewportMenu(
    viewport: DesktopViewport,
    onApply: (DesktopViewport) -> Unit,
    onClose: () -> Unit,
) {
    val palette = LocalDeskPalette.current
    var page by remember { mutableIntStateOf(PAGE_MAIN) }
    WindowGlass(shape = RoundedCornerShape(18.dp)) {
        Column(Modifier.fillMaxWidth().padding(6.dp)) {
            when (page) {
                PAGE_FIT -> FitModePage(viewport, onApply, onBack = { page = PAGE_MAIN })
                PAGE_RESOLUTION -> ResolutionPage(viewport, onApply, onBack = { page = PAGE_MAIN }, onCustom = { page = PAGE_CUSTOM })
                PAGE_CUSTOM -> CustomResolutionPage(viewport, onApply, onBack = { page = PAGE_RESOLUTION })
                PAGE_ZOOM -> ZoomPresetPage(viewport, onApply, onBack = { page = PAGE_MAIN })
                else -> {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            if (viewport.desktop) "桌面浏览器" else "移动版页面",
                            color = palette.textPrimary,
                            fontSize = DeskType.body,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            "${viewport.width}×${viewport.height}",
                            color = palette.textMuted,
                            fontSize = DeskType.caption,
                        )
                    }
                    MenuActionRow("显示方式", viewport.fitMode.label) { page = PAGE_FIT }
                    MenuActionRow("桌面分辨率", viewport.resolutionLabel) { page = PAGE_RESOLUTION }
                    ZoomRow(
                        zoom = viewport.zoom,
                        onStep = { direction -> onApply(viewport.stepZoom(direction)) },
                        onOpenPresets = { page = PAGE_ZOOM },
                    )
                    DeskDivider(Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                onApply(DesktopViewport.DEFAULT)
                                onClose()
                            }
                            .padding(horizontal = 10.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("恢复默认", color = palette.accent, fontSize = DeskType.detail, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }
}

@Composable
private fun FitModePage(viewport: DesktopViewport, onApply: (DesktopViewport) -> Unit, onBack: () -> Unit) {
    val palette = LocalDeskPalette.current
    BackRow("显示方式", onBack)
    BrowserFitMode.entries.forEach { mode ->
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable {
                    onApply(viewport.copy(fitMode = mode))
                    onBack()
                }
                .padding(horizontal = 10.dp, vertical = 8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    mode.label,
                    color = if (mode == viewport.fitMode) palette.accent else palette.textPrimary,
                    fontSize = DeskType.detail,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f),
                )
                if (mode == viewport.fitMode) Text("✓", color = palette.accent, fontSize = DeskType.detail)
            }
            Text(mode.description, color = palette.textMuted, fontSize = DeskType.caption, modifier = Modifier.padding(top = 2.dp))
        }
    }
}

@Composable
private fun ResolutionPage(
    viewport: DesktopViewport,
    onApply: (DesktopViewport) -> Unit,
    onBack: () -> Unit,
    onCustom: () -> Unit,
) {
    val palette = LocalDeskPalette.current
    BackRow("桌面分辨率", onBack)
    DesktopViewport.RESOLUTION_PRESETS.forEach { (width, height) ->
        val selected = viewport.width == width && viewport.height == height
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable {
                    onApply(viewport.copy(width = width, height = height))
                    onBack()
                }
                .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "$width×$height",
                color = if (selected) palette.accent else palette.textPrimary,
                fontSize = DeskType.detail,
                modifier = Modifier.weight(1f),
            )
            if (selected) Text("✓", color = palette.accent, fontSize = DeskType.detail)
        }
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onCustom)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val custom = !DesktopViewport.isPresetResolution(viewport.width, viewport.height)
        Text(
            if (custom) "自定义 · ${viewport.resolutionLabel}" else "自定义",
            color = if (custom) palette.accent else palette.textPrimary,
            fontSize = DeskType.detail,
            modifier = Modifier.weight(1f),
        )
        Text("›", color = palette.textMuted, fontSize = DeskType.detail)
    }
}

@Composable
private fun CustomResolutionPage(viewport: DesktopViewport, onApply: (DesktopViewport) -> Unit, onBack: () -> Unit) {
    val palette = LocalDeskPalette.current
    var widthText by remember { mutableStateOf(viewport.width.toString()) }
    var heightText by remember { mutableStateOf(viewport.height.toString()) }
    val width = widthText.toIntOrNull()
    val height = heightText.toIntOrNull()
    val error = DesktopViewport.validateResolution(width, height)
    val candidate = if (error == null) runCatching { viewport.copy(width = width!!, height = height!!) }.getOrNull() else null
    BackRow("自定义分辨率", onBack)
    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        NumberField("宽度", widthText, Modifier.weight(1f)) { widthText = it.filter(Char::isDigit).take(4) }
        NumberField("高度", heightText, Modifier.weight(1f)) { heightText = it.filter(Char::isDigit).take(4) }
    }
    Text(
        error ?: "宽 640～3840，高 360～2560，总像素不超过 8,294,400",
        color = if (error != null) palette.danger else palette.textMuted,
        fontSize = DeskType.caption,
        modifier = Modifier.padding(start = 10.dp, end = 10.dp, top = 8.dp),
    )
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.End,
    ) {
        Box(
            Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(if (candidate != null) palette.accentSoft else palette.low)
                .clickable(enabled = candidate != null) {
                    candidate?.let {
                        onApply(it)
                        onBack()
                    }
                }
                .padding(horizontal = 14.dp, vertical = 8.dp),
        ) {
            Text(
                "应用",
                color = if (candidate != null) palette.accent else palette.textMuted,
                fontSize = DeskType.detail,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Composable
private fun ZoomPresetPage(viewport: DesktopViewport, onApply: (DesktopViewport) -> Unit, onBack: () -> Unit) {
    val palette = LocalDeskPalette.current
    BackRow("页面缩放", onBack)
    Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        DesktopViewport.ZOOM_PRESETS.chunked(5).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { zoom ->
                    val selected = zoom == viewport.zoom
                    Box(
                        Modifier
                            .weight(1f)
                            .height(34.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(if (selected) palette.accentSoft else palette.low)
                            .clickable {
                                onApply(viewport.withZoom(zoom))
                                onBack()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "$zoom%",
                            color = if (selected) palette.accent else palette.textSecondary,
                            fontSize = DeskType.caption,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    }
                }
                repeat(5 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
    Text(
        "支持 25%～200%；缩放只改变网页 CSS 视口，窗口适配独立计算。",
        color = palette.textMuted,
        fontSize = DeskType.caption,
        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
    )
}

@Composable
private fun ZoomRow(zoom: Int, onStep: (Int) -> Unit, onOpenPresets: () -> Unit) {
    val palette = LocalDeskPalette.current
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("页面缩放", color = palette.textPrimary, fontSize = DeskType.detail, modifier = Modifier.weight(1f))
        ZoomStepButton("−", enabled = zoom > DesktopViewport.MIN_ZOOM) { onStep(-1) }
        Text(
            "$zoom%",
            color = palette.textSecondary,
            fontSize = DeskType.detail,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .widthIn(min = 56.dp)
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onOpenPresets)
                .padding(vertical = 8.dp),
        )
        ZoomStepButton("+", enabled = zoom < DesktopViewport.MAX_ZOOM) { onStep(1) }
    }
}

@Composable
private fun ZoomStepButton(label: String, enabled: Boolean, onClick: () -> Unit) {
    val palette = LocalDeskPalette.current
    Box(
        Modifier
            .size(32.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(palette.low)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = if (enabled) palette.textPrimary else palette.textMuted.copy(alpha = 0.5f), fontSize = DeskType.title)
    }
}

@Composable
private fun MenuActionRow(title: String, value: String, onClick: () -> Unit) {
    val palette = LocalDeskPalette.current
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, color = palette.textPrimary, fontSize = DeskType.detail)
        Spacer(Modifier.width(14.dp))
        Text(
            "$value  ›",
            color = palette.textMuted,
            fontSize = DeskType.detail,
            textAlign = TextAlign.End,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun BackRow(title: String, onBack: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onBack)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("‹  $title", color = LocalDeskPalette.current.textSecondary, fontSize = DeskType.detail, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun NumberField(label: String, value: String, modifier: Modifier = Modifier, onValueChange: (String) -> Unit) {
    val palette = LocalDeskPalette.current
    Column(modifier) {
        Text(label, color = palette.textMuted, fontSize = DeskType.caption)
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = TextStyle(fontFamily = com.deskone.theme.SarasaUi, color = palette.textPrimary, fontSize = DeskType.body),
            cursorBrush = SolidColor(palette.accent),
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(palette.low)
                .padding(horizontal = 9.dp, vertical = 8.dp),
        )
    }
}

private const val PAGE_MAIN = 0
private const val PAGE_FIT = 1
private const val PAGE_RESOLUTION = 2
private const val PAGE_CUSTOM = 3
private const val PAGE_ZOOM = 4
