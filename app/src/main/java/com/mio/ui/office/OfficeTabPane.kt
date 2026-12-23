package com.mio.ui.office

import com.mio.ui.fileDrag
import android.graphics.BitmapFactory
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.selection.selectable
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.mio.motion.retainedSwitch
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mio.motion.deskTween
import com.mio.AppGraph
import com.mio.ui.quote.quotePath
import com.mio.core.model.DocxBlock
import com.mio.core.model.OfficeDocument
import com.mio.core.model.SheetPreview
import com.mio.core.model.WorkspaceFile
import com.mio.data.workspace.OfficeFileKind
import com.mio.data.workspace.OfficeFileTypes
import com.mio.theme.DeskType
import com.mio.theme.LocalDeskPalette
import com.mio.theme.MonoFamily
import com.mio.ui.chat.openWorkspaceFile
import com.mio.ui.components.DeskDivider
import com.mio.ui.components.DeskIconButton
import com.mio.ui.components.EmptyHint
import com.mio.ui.components.MarkdownText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun OfficeTabPane(graph: AppGraph, modifier: Modifier = Modifier, documents: Boolean = false) {
    val controller = if (documents) graph.documents else graph.office
    val palette = LocalDeskPalette.current
    val state by controller.state.collectAsState()
    val source = state.selectedPath?.takeIf { it.substringAfterLast('.').lowercase() in setOf("docx", "xlsx", "pptx") }
    val selectedIndex = remember(state.files, state.selectedPath) {
        state.files.indexOfFirst { it.relativePath == state.selectedPath }
    }
    val lastIndex = remember(state.projectId) { intArrayOf(-1) }
    val direction = remember(state.selectedPath, selectedIndex) {
        if (lastIndex[0] < 0 || selectedIndex < 0) 0 else 2 * selectedIndex.compareTo(lastIndex[0])
    }
    androidx.compose.runtime.SideEffect { lastIndex[0] = selectedIndex }
    val preferred by controller.preferCollabora.collectAsState()
    val selected = state.selectedPath
    var embedded by remember(state.projectId, selected, preferred) {
        mutableStateOf(preferred && selected != null && com.mio.state.supportsCollabora(selected))
    }
    var immersive by remember(selected, state.projectId) { mutableStateOf(false) }
    val preview = state.document
    val prepared = androidx.compose.runtime.key(state.projectId, selected, preview as? OfficeDocument.Markdown) {
        produceState(preview !is OfficeDocument.Markdown) {
            if (preview is OfficeDocument.Markdown) {
                com.mio.ui.components.MarkdownParseCache.prepare(preview.source)
                value = true
            }
        }
    }
    val context = androidx.compose.ui.platform.LocalContext.current
    val file by androidx.compose.runtime.key(state.projectId, selected) {
        produceState<java.io.File?>(null) {
            if (selected != null) {
                value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    if (com.mio.state.supportsCollabora(selected)) prepareOfficeFonts(context)
                    controller.absoluteFile(selected)
                }
            }
        }
    }
    val host = rememberOfficeHost(if (embedded) file else null) { embedded = false }
    if (immersive) OfficeFullscreenGate(onExited = { immersive = false }) { close ->
        Box(Modifier.fillMaxSize().background(palette.base)) {
            if (host != null) OfficeSurface(host, Modifier.fillMaxSize())
            else if (source != null && file != null) LocalOfficeView(requireNotNull(file), Modifier.fillMaxSize())
            else state.document?.let { DocumentPreview(graph, it, state.selectedPath.orEmpty(), Modifier.fillMaxSize()) }
            DeskIconButton(Icons.Rounded.Close, "退出完全全屏", close, Modifier.align(Alignment.TopEnd))
        }
    }
    Column(modifier.background(palette.base)) {
        OfficeToolbar(controller, state, documents, embedded, file != null,
            togglePreview = { embedded = !embedded }, enterFullscreen = { immersive = true })
        DeskDivider()
        Row(Modifier.weight(1f).fillMaxWidth()) {
            OfficeDirectory(controller, state.projectId, state.files, state.selectedPath,
                { path -> graph.workspace.quotePath(path, false)?.let { com.mio.ui.quote.QuotePayload(listOf(it)) } }, controller::selectFile)
            Box(Modifier.width(1.dp).fillMaxHeight().background(palette.subtle))
            val content = Modifier.weight(1f).fillMaxHeight().retainedSwitch(
                state.projectId to selected,
                ready = if (embedded) host?.first?.let { it.ready || it.failed } == true else !state.loading && prepared.value,
                direction = direction,
                waitMillis = if (embedded) 1500L else 360L,
            )
            if (immersive) Spacer(Modifier.weight(1f))
            else if (embedded && host == null && file == null) Box(content, contentAlignment = Alignment.Center) {
                var delayed by remember(selected) { mutableStateOf(false) }
                LaunchedEffect(selected) { kotlinx.coroutines.delay(1500); delayed = true }
                if (delayed) androidx.compose.material3.TextButton({ embedded = false }) { Text("切换到快速预览") }
            }
            else if (host != null) OfficeSurface(host, content)
            else if (source != null && file != null) {
                LocalOfficeView(requireNotNull(file), content)
            } else Box(content) {
                when {
                    state.loading -> Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        CircularProgressIndicator(color = palette.accent, strokeWidth = 2.dp, modifier = Modifier.size(24.dp))
                        Spacer(Modifier.height(10.dp))
                        Text("正在解析文档…", color = palette.textSecondary, fontSize = DeskType.detail)
                        Spacer(Modifier.height(8.dp))
                        Text("取消", color = palette.accent, fontSize = DeskType.caption, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { controller.cancelLoading() }.padding(horizontal = 12.dp, vertical = 6.dp))
                    }
                    !prepared.value -> Unit
                    state.document == null -> EmptyHint(
                        if (state.files.isEmpty()) "当前工作区没有可预览的文档" else "选择文件开始预览",
                        Modifier.fillMaxSize(),
                    )
                    else -> Box(Modifier.fillMaxSize()) {
                        androidx.compose.runtime.key(state.projectId, selected) {
                            DocumentPreview(graph, state.document!!, state.selectedPath.orEmpty(), Modifier.fillMaxSize())
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun OfficeFileRow(file: WorkspaceFile, selected: Boolean, quote: () -> com.mio.ui.quote.QuotePayload?, onClick: () -> Unit) {
    val palette = LocalDeskPalette.current
    val nameColor = if (selected) palette.textPrimary else palette.textSecondary
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
        .fileDrag(file.relativePath, 21, quote).selectable(selected = selected, interactionSource = null, indication = null, onClick = onClick)) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 9.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                com.mio.ui.components.FileSymbol(file.relativePath, 22.dp)
                Spacer(Modifier.width(6.dp))
                Text(file.relativePath.substringAfterLast('/'), color = nameColor, fontSize = DeskType.caption, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            }
            val meta = remember(file.sizeBytes, file.lastModifiedMs) {
                listOf(formatFileSize(file.sizeBytes), SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(file.lastModifiedMs)))
                    .joinToString(" · ")
            }
            Text(meta, color = palette.textMuted, fontSize = DeskType.micro, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 2.dp, top = 4.dp))
        }
    }
}

@Composable
private fun DocumentPreview(graph: AppGraph, document: OfficeDocument, path: String, modifier: Modifier) {
    val palette = LocalDeskPalette.current
    when (document) {
        is OfficeDocument.Markdown -> Box(modifier.padding(22.dp), contentAlignment = Alignment.TopCenter) {
            SelectionContainer {
                MarkdownText(
                    source = document.source,
                    paged = true,
                    modifier = Modifier.widthIn(max = 880.dp).fillMaxWidth(),
                    fontSize = 16,
                    onOpenLink = { openWorkspaceFile(graph, it) },
                    imageLoader = { graph.workspace.readBytes(it) },
                )
            }
        }
        is OfficeDocument.Text -> PlainDocument(document.source, modifier)
        is OfficeDocument.Csv -> CsvPreview(graph.office, path, document, modifier)
        is OfficeDocument.Spreadsheet -> SpreadsheetDocument(document.sheets, modifier)
        is OfficeDocument.Docx -> DocxDocumentPreview(document.blocks, modifier)
        is OfficeDocument.Pptx -> PptxPreview(document.presentation, modifier)
        is OfficeDocument.Pdf -> {
            val file = graph.office.absoluteFile(path)
            if (file != null) PdfPreview(file, modifier) else EmptyHint("PDF 文件已移动、删除或当前工作区不可用", modifier)
        }
        is OfficeDocument.Image -> ImageDocumentPreview(document, modifier)
        is OfficeDocument.Audio -> AudioDocumentPreview(document, modifier)
        is OfficeDocument.Video -> VideoDocumentPreview(document, modifier)
        is OfficeDocument.Unsupported -> Column(modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text("无法端内预览", color = palette.textPrimary, fontSize = DeskType.title, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            Text(document.message, color = palette.textSecondary, fontSize = DeskType.body, lineHeight = 22.sp)
            Spacer(Modifier.height(6.dp))
            Text(document.fileName, color = palette.textMuted, fontSize = DeskType.caption, fontFamily = MonoFamily)
            val ext = OfficeFileTypes.extensionOf(document.fileName)
            val kind = OfficeFileTypes.kindOf(document.fileName)
            val mediaKind = kind == OfficeFileKind.IMAGE || kind == OfficeFileKind.AUDIO || kind == OfficeFileKind.VIDEO
            if (ext in setOf("doc", "xls", "ppt", "pptx", "docx", "xlsx", "pdf") || mediaKind) {
                Spacer(Modifier.height(10.dp))
                Text(
                    if (mediaKind) "可用上方“用…打开”交给外部媒体应用打开" else "可用上方“用…打开”交给外部 Office 应用打开",
                    color = palette.accent,
                    fontSize = DeskType.caption,
                )
            }
        }
    }
}

@Composable
private fun SpreadsheetDocument(sheets: List<SheetPreview>, modifier: Modifier) {
    val palette = LocalDeskPalette.current
    var index by remember(sheets) { mutableIntStateOf(0) }
    val sheet = sheets.getOrNull(index.coerceIn(0, sheets.lastIndex.coerceAtLeast(0)))
    Column(modifier) {
        if (sheets.size > 1) {
            Row(Modifier.fillMaxWidth().background(palette.low).horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                sheets.forEachIndexed { i, item ->
                    val tabBackground by animateColorAsState(if (i == index) palette.accentSoft else Color.Transparent, deskTween(140), label = "工作表页签背景")
                    val tabColor by animateColorAsState(if (i == index) palette.accent else palette.textMuted, deskTween(140), label = "工作表页签文字")
                    Text(
                        item.name, color = tabColor, fontSize = DeskType.caption,
                        fontWeight = if (i == index) FontWeight.SemiBold else FontWeight.Normal,
                        modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(tabBackground).clickable { index = i }.padding(horizontal = 9.dp, vertical = 5.dp),
                    )
                }
            }
            DeskDivider()
        }
        if (sheet != null) {
            Box(Modifier.weight(1f).fillMaxWidth().officePageFlip(index)) {
                SpreadsheetPreview(sheet.rows, sheet.columnWidths, sheet.mergedCells, Modifier.fillMaxSize())
            }
        } else EmptyHint("空工作表", Modifier.weight(1f).fillMaxWidth())
    }
}

@Composable
private fun DocxDocumentPreview(blocks: List<DocxBlock>, modifier: Modifier) {
    val palette = LocalDeskPalette.current
    val paper = Color(0xFFF6F4EE)
    val ink = Color(0xFF232323)
    val border = Color(0xFFD6D2C7)
    Box(modifier.fillMaxSize().background(palette.lowest).verticalScroll(rememberScrollState()).padding(18.dp), contentAlignment = Alignment.TopCenter) {
        Surface(modifier = Modifier.widthIn(max = 760.dp).fillMaxWidth(), color = paper, shape = RoundedCornerShape(8.dp), shadowElevation = 0.dp) {
            Column(Modifier.padding(horizontal = 38.dp, vertical = 32.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
                if (blocks.isEmpty()) Text("文档正文为空", color = ink.copy(alpha = 0.6f), fontSize = DeskType.detail)
                blocks.forEach { block ->
                    when (block) {
                        is DocxBlock.Paragraph -> Text(
                            block.text, color = block.color?.let { Color(it) } ?: ink,
                            modifier = Modifier.fillMaxWidth(),
                            fontFamily = officeFont(block.font),
                            textAlign = when (block.align) {
                                "center" -> androidx.compose.ui.text.style.TextAlign.Center
                                "right", "end" -> androidx.compose.ui.text.style.TextAlign.End
                                "both" -> androidx.compose.ui.text.style.TextAlign.Justify
                                else -> androidx.compose.ui.text.style.TextAlign.Start
                            },
                            fontSize = block.sizePt?.times(1.2f)?.sp ?: if (block.heading) 19.sp else 13.sp,
                            lineHeight = block.sizePt?.times(1.7f)?.sp ?: if (block.heading) 27.sp else 21.sp,
                            fontWeight = if (block.heading || block.bold) FontWeight.Bold else FontWeight.Normal,
                            fontStyle = if (block.italic) FontStyle.Italic else FontStyle.Normal,
                        )
                        is DocxBlock.Table -> {
                            val columns = block.rows.maxOfOrNull { it.size }?.coerceAtLeast(1) ?: 1
                            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(3.dp)).border(1.dp, border)) {
                                block.rows.forEachIndexed { rowIndex, row ->
                                    Row(Modifier.fillMaxWidth()) {
                                        for (column in 0 until columns) {
                                            Box(Modifier.weight(1f).background(if (rowIndex == 0) Color(0xFFEAE7DF) else paper).border(0.5.dp, border).padding(horizontal = 7.dp, vertical = 6.dp)) {
                                                Text(row.getOrNull(column).orEmpty(), color = ink, fontSize = DeskType.caption, fontWeight = if (rowIndex == 0) FontWeight.SemiBold else FontWeight.Normal)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        is DocxBlock.Image -> {
                            val bitmap by produceState<ImageBitmap?>(null, block.bytes) {
                                value = withContext(Dispatchers.Default) {
                                    runCatching { BitmapFactory.decodeByteArray(block.bytes, 0, block.bytes.size)?.asImageBitmap() }.getOrNull()
                                }
                            }
                            val bmp = bitmap
                            if (bmp != null) Image(bmp, contentDescription = block.alt.ifBlank { "文档图片" }, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp).clip(RoundedCornerShape(4.dp)))
                            else Text("文档中的图片无法解码", color = ink.copy(alpha = 0.55f), fontSize = DeskType.caption)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ImageDocumentPreview(document: OfficeDocument.Image, modifier: Modifier) {
    val palette = LocalDeskPalette.current
    val bitmap by produceState<ImageBitmap?>(null, document.bytes) {
        value = withContext(Dispatchers.Default) {
            runCatching { BitmapFactory.decodeByteArray(document.bytes, 0, document.bytes.size)?.asImageBitmap() }.getOrNull()
        }
    }
    // 默认显示缩略图，点击后在原位等比放大铺满预览区，收回时沿同一条路径缩回缩略图位置。
    var expanded by remember(document.bytes) { mutableStateOf(false) }
    var zoom by remember(document.bytes) { mutableFloatStateOf(1f) }
    var offsetX by remember(document.bytes) { mutableFloatStateOf(0f) }
    var offsetY by remember(document.bytes) { mutableFloatStateOf(0f) }
    var container by remember { mutableStateOf(IntSize.Zero) }
    val progress = remember(document.bytes) { Animatable(0f) }
    LaunchedEffect(expanded) {
        progress.animateTo(if (expanded) 1f else 0f, deskTween(if (expanded) 260 else 200))
    }
    val transform = rememberTransformableState { scale, pan, _ ->
        zoom = (zoom * scale).coerceIn(0.5f, 5f)
        offsetX += pan.x; offsetY += pan.y
    }
    val current = bitmap
    val aspect = if (current != null && current.height > 0) current.width.toFloat() / current.height else 1f
    val thumbMaxWidth = 260.dp
    val thumbMaxHeight = 200.dp
    val thumbWidth = if (aspect >= 1f) thumbMaxWidth else thumbMaxHeight * aspect
    val thumbHeight = if (aspect >= 1f) thumbMaxWidth / aspect else thumbMaxHeight
    Box(
        modifier.fillMaxSize().background(palette.lowest).onSizeChanged { container = it }.clipToBounds()
            .then(if (expanded) Modifier.transformable(transform) else Modifier.clickable(enabled = current != null) { expanded = true }),
        contentAlignment = Alignment.Center,
    ) {
        if (current != null) {
            Box(
                Modifier.size(thumbWidth, thumbHeight)
                    .then(if (!expanded) Modifier.clip(RoundedCornerShape(10.dp)) else Modifier)
                    .graphicsLayer {
                        val p = progress.value
                        // 按缩放比例整体放大缩略图，使展开过程与缩略图保持同一宽高比与中心点。
                        val margin = 0.94f
                        val fullScale = if (size.width > 0 && size.height > 0 && container.width > 0 && container.height > 0) {
                            minOf(container.width * margin / size.width, container.height * margin / size.height).coerceAtLeast(1f)
                        } else 1f
                        val scale = (1f + (fullScale - 1f) * p) * if (expanded) zoom else 1f
                        scaleX = scale; scaleY = scale
                        translationX = if (expanded) offsetX else 0f
                        translationY = if (expanded) offsetY else 0f
                    },
            ) {
                Image(bitmap = current, contentDescription = document.fileName, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
            }
        } else Text("正在解码图片…", color = palette.textMuted, fontSize = DeskType.detail)
        Text(
            "点击图片原位展开", color = palette.textMuted, fontSize = DeskType.caption,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp)
                .graphicsLayer { alpha = 1f - progress.value }.clip(RoundedCornerShape(99.dp)).background(palette.container.copy(alpha = 0.92f))
                .padding(horizontal = 12.dp, vertical = 6.dp),
        )
        Row(
            Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp)
                .graphicsLayer { alpha = progress.value }
                .clip(RoundedCornerShape(99.dp)).background(palette.container.copy(alpha = 0.92f)).padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                "收起", color = palette.textSecondary, fontSize = DeskType.caption,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(enabled = expanded) {
                    zoom = 1f; offsetX = 0f; offsetY = 0f; expanded = false
                }.padding(horizontal = 10.dp, vertical = 5.dp),
            )
            if (zoom != 1f) {
                Text(
                    "重置缩放", color = palette.textSecondary, fontSize = DeskType.caption,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(enabled = expanded) {
                        zoom = 1f; offsetX = 0f; offsetY = 0f
                    }.padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
        }
    }
}

private fun formatFileSize(bytes: Long): String = when {
    bytes < 1024L -> "$bytes B"
    bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024f)
    else -> String.format(Locale.US, "%.1f MB", bytes / 1024f / 1024f)
}
