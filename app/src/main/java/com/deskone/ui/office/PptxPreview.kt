package com.deskone.ui.office

import android.graphics.BitmapFactory
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Image as ComposeImage
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deskone.core.model.PptxAlign
import com.deskone.core.model.PptxElement
import com.deskone.core.model.PptxParagraph
import com.deskone.core.model.PptxPresentation
import com.deskone.core.model.PptxSlide
import com.deskone.motion.deskTween
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 真实 PPTX 预览：左侧缩略图、主区按原始宽高比绘制、翻页、页码与全屏；不外发文件。 */
@Composable
fun PptxPreview(presentation: PptxPresentation, modifier: Modifier = Modifier) {
    if (presentation.slides.isEmpty()) return
    val palette = LocalDeskPalette.current
    var page by remember(presentation) { mutableIntStateOf(0) }
    var fullscreen by remember { mutableStateOf(false) }
    val aspect = (presentation.widthEmu.toFloat() / presentation.heightEmu.coerceAtLeast(1L)).coerceIn(0.3f, 4f)
    val draft = presentation.slides.getOrNull(page.coerceIn(0, presentation.slides.lastIndex)) ?: presentation.slides.first()
    val slideWidthPt = presentation.widthEmu / 12700f
    fun go(delta: Int) { page = (page + delta).coerceIn(0, presentation.slides.lastIndex) }
    Row(modifier.background(palette.base)) {
        LazyColumn(
            state = rememberLazyListState(),
            modifier = Modifier.width(148.dp).fillMaxHeight().background(palette.low).padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            itemsIndexed(presentation.slides, key = { _, slide -> slide.index }) { index, slide ->
                val thumbEdge by animateColorAsState(if (index == page) palette.accent else palette.subtle, deskTween(140), label = "幻灯片缩略图选中")
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { page = index }) {
                    Box(
                        Modifier.fillMaxWidth().aspectRatio(aspect).clip(RoundedCornerShape(4.dp))
                            .border(if (index == page) 2.dp else 1.dp, thumbEdge, RoundedCornerShape(4.dp)),
                    ) {
                        PptxSlideView(slide, aspect, slideWidthPt, Modifier.fillMaxSize())
                    }
                    Text("${index + 1}", color = if (index == page) palette.textPrimary else palette.textMuted, fontSize = DeskType.micro, modifier = Modifier.padding(top = 2.dp, start = 2.dp))
                }
            }
        }
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Row(Modifier.fillMaxWidth().height(38.dp).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("${page + 1} / ${presentation.slides.size}", color = palette.textSecondary, fontSize = DeskType.caption, modifier = Modifier.weight(1f))
                Icon(Icons.Rounded.ChevronLeft, contentDescription = "上一页", tint = if (page > 0) palette.textSecondary else palette.textMuted.copy(alpha = 0.35f), modifier = Modifier.size(26.dp).clip(CircleShape).clickable(enabled = page > 0) { go(-1) }.padding(4.dp))
                Icon(Icons.Rounded.ChevronRight, contentDescription = "下一页", tint = if (page < presentation.slides.lastIndex) palette.textSecondary else palette.textMuted.copy(alpha = 0.35f), modifier = Modifier.size(26.dp).clip(CircleShape).clickable(enabled = page < presentation.slides.lastIndex) { go(1) }.padding(4.dp))
                Icon(Icons.Rounded.Fullscreen, contentDescription = "全屏预览", tint = palette.textSecondary, modifier = Modifier.size(26.dp).clip(CircleShape).clickable { fullscreen = true }.padding(4.dp))
            }
            Text(
                "预览范围：幻灯片纯色背景、文字、基础形状、图片及按顺序淡入的入场对象；复杂动画、SmartArt、图表、母版继承和嵌入对象请用外部 Office 查看。" +
                    if (presentation.warnings.isNotEmpty()) "（${presentation.warnings.joinToString("；")}）" else "",
                color = palette.textMuted, fontSize = DeskType.micro, lineHeight = 16.sp, modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
            )
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().background(palette.lowest).padding(12.dp), contentAlignment = Alignment.Center) {
                val availableAspect = maxWidth / maxHeight.coerceAtLeast(1.dp)
                val width = if (availableAspect > aspect) maxHeight * aspect else maxWidth
                val height = if (availableAspect > aspect) maxHeight else maxWidth / aspect
                Box(Modifier.width(width).height(height).border(1.dp, palette.subtle).background(Color.White).officePageFlip(page)) {
                    androidx.compose.animation.Crossfade(draft, animationSpec = deskTween(240), label = "翻页") {
                        PptxSlideView(it, aspect, slideWidthPt, Modifier.fillMaxSize(), play = true)
                    }
                }
            }
        }
    }
    if (fullscreen) {
        OfficeFullscreenGate(onExited = { fullscreen = false }) { close ->
            BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
                val availableAspect = maxWidth / maxHeight.coerceAtLeast(1.dp)
                val width = if (availableAspect > aspect) maxHeight * aspect else maxWidth
                val height = if (availableAspect > aspect) maxHeight else maxWidth / aspect
                Box(Modifier.width(width).height(height).align(Alignment.Center).officePageFlip(page)) {
                    androidx.compose.animation.Crossfade(draft, animationSpec = deskTween(240), label = "翻页") {
                        PptxSlideView(it, aspect, slideWidthPt, Modifier.fillMaxSize(), play = true)
                    }
                }
                Row(Modifier.align(Alignment.TopEnd).padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${page + 1}/${presentation.slides.size}", color = Color.White, fontSize = DeskType.detail, modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(Color.Black.copy(alpha = 0.45f)).padding(horizontal = 10.dp, vertical = 7.dp))
                    Icon(Icons.Rounded.Close, contentDescription = "退出全屏", tint = Color.White, modifier = Modifier.size(34.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)).clickable { close() }.padding(6.dp))
                }
                Row(Modifier.align(Alignment.BottomCenter).padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("上一页", color = Color.White, modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(Color.Black.copy(alpha = 0.45f)).clickable(enabled = page > 0) { go(-1) }.padding(horizontal = 14.dp, vertical = 8.dp))
                    Text("下一页", color = Color.White, modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(Color.Black.copy(alpha = 0.45f)).clickable(enabled = page < presentation.slides.lastIndex) { go(1) }.padding(horizontal = 14.dp, vertical = 8.dp))
                }
            }
        }
    }
}

@Composable
private fun PptxSlideView(slide: PptxSlide, aspect: Float, slideWidthPt: Float, modifier: Modifier = Modifier, play: Boolean = false) {
    val density = LocalDensity.current
    BoxWithConstraints(modifier.background(Color(slide.backgroundArgb ?: 0xFFFFFFFF.toInt()))) {
        val widthDp = maxWidth
        val heightDp = maxHeight
        val widthPx = constraints.maxWidth.toFloat()
        val pxPerPt = if (slideWidthPt > 0f) widthPx / slideWidthPt else 1f
        slide.elements.forEach { element ->
            val x = widthDp * element.x.coerceIn(-0.2f, 1.2f)
            val y = heightDp * element.y.coerceIn(-0.2f, 1.2f)
            val w = widthDp * element.width.coerceAtLeast(0f)
            val h = heightDp * element.height.coerceAtLeast(0f)
            if (w > 0.dp && h > 0.dp) {
                val base = Modifier.slideEntrance(if (play) slide.entranceOrder.indexOf(element.id) else -1).offset(x = x, y = y).size(w.coerceAtMost(widthDp * 2f), h.coerceAtMost(heightDp * 2f))
                    .graphicsLayer { rotationZ = element.rotation }
                when (element) {
                    is PptxElement.Shape -> {
                        val shape = when (element.preset) {
                            "ellipse", "circle" -> CircleShape
                            "roundRect", "round2SameRect", "round1Rect" -> RoundedCornerShape((minOf(w, h) * 0.14f).coerceAtLeast(2.dp))
                            else -> RoundedCornerShape(0.dp)
                        }
                        val lineColor = element.lineArgb?.let { Color(it) }
                        val fill = element.fillArgb?.let { Color(it) }
                        Box(base.clip(shape).background(fill ?: Color.Transparent).then(if (lineColor != null) Modifier.border((1.dp).coerceAtMost(minOf(w, h) / 3), lineColor, shape) else Modifier)) {
                            if (element.paragraphs.isNotEmpty()) {
                                Column(
                                    Modifier.fillMaxSize().padding(horizontal = (w * 0.055f).coerceIn(2.dp, 24.dp), vertical = (h * 0.045f).coerceIn(1.dp, 16.dp)),
                                    verticalArrangement = Arrangement.Top,
                                ) {
                                    element.paragraphs.forEach { paragraph ->
                                        PptxParagraphView(paragraph, pxPerPt, density, widthDp.value)
                                        Spacer(Modifier.height(2.dp))
                                    }
                                }
                            }
                        }
                    }
                    is PptxElement.Picture -> {
                        val bitmap by produceState<ImageBitmap?>(null, element.bytes) {
                            value = withContext(Dispatchers.Default) {
                                runCatching { BitmapFactory.decodeByteArray(element.bytes, 0, element.bytes.size)?.asImageBitmap() }.getOrNull()
                            }
                        }
                        val current = bitmap
                        if (current != null) ComposeImage(current, contentDescription = element.alt.ifBlank { "幻灯片图片" }, contentScale = ContentScale.Fit, modifier = base)
                        else Box(base.clip(RoundedCornerShape(3.dp)).background(Color(0xFFE9ECF0)))
                    }
                }
            }
        }
    }
}

@Composable
private fun PptxParagraphView(paragraph: PptxParagraph, pxPerPt: Float, density: androidx.compose.ui.unit.Density, boxWidthDp: Float) {
    val densityScope = density
    val annotated = buildAnnotatedString {
        if (paragraph.bullet) append("• ")
        paragraph.runs.forEach { run ->
            val color = run.colorArgb?.let { Color(it) } ?: Color(0xFF232323)
            val family = officeFont(run.fontFamily)
            withStyle(
                SpanStyle(
                    color = color,
                    fontWeight = if (run.bold) FontWeight.Bold else FontWeight.Normal,
                    fontStyle = if (run.italic) FontStyle.Italic else FontStyle.Normal,
                    fontFamily = family,
                    fontSize = with(densityScope) { (run.fontSizePt * pxPerPt).toSp() },
                ),
            ) { append(run.text) }
        }
    }
    val fallbackPt = paragraph.runs.firstOrNull()?.fontSizePt ?: 18f
    val baseSp = with(densityScope) { (fallbackPt * pxPerPt).toSp() }
    Text(
        text = annotated,
        color = Color(0xFF232323),
        fontSize = baseSp,
        lineHeight = baseSp * 1.18f,
        textAlign = when (paragraph.align) {
            PptxAlign.CENTER -> TextAlign.Center
            PptxAlign.RIGHT -> TextAlign.End
            else -> TextAlign.Start
        },
        modifier = Modifier.fillMaxWidth(),
    )
}
