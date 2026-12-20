package com.mio.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.WrapText
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.size

import android.graphics.BitmapFactory
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.Crossfade
import com.mio.motion.deskTween
import androidx.compose.foundation.Image as ComposeImage
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.LinkInteractionListener
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mio.theme.DeskType
import com.mio.theme.LocalDeskPalette
import com.mio.theme.MonoFamily
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.withContext
import java.util.Collections

/** 解析缓存只保存已完成消息的不可变块；流式过程始终解析最新正文，不固定等待，稳定块由数据结构相等跳过重组。 */
internal object MarkdownParseCache {
    private val cache = Collections.synchronizedMap(object : LinkedHashMap<String, List<MdBlock>>(24, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<MdBlock>>?): Boolean = size > 96
    })
    suspend fun prepare(source: String) {
        if (get(source) != null) return
        withContext(Dispatchers.Default) {
            val blocks = try {
                MarkdownParser.parse(source)
            } catch (_: IllegalArgumentException) {
                listOf(MdBlock.Paragraph(listOf(MdInline.Literal(source))))
            }
            put(source, blocks)
        }
    }
    fun clear() = cache.clear()
    fun get(source: String): List<MdBlock>? = cache[source]
    fun put(source: String, blocks: List<MdBlock>) { cache[source] = blocks }
}

/**
 * CommonMark AST 驱动的正文渲染：标题、嵌套列表、引用、代码高亮、表格、任务列表、链接、本地图片与数学公式。
 * 不创建 WebView、不执行 HTML/JS；解析在后台调度器运行，避免流式 token 阻塞主线程。
 */
@Composable
fun MarkdownText(
    source: String,
    modifier: Modifier = Modifier,
    baseColor: Color = LocalDeskPalette.current.textPrimary,
    fontSize: Int = 16,
    streaming: Boolean = false,
    paged: Boolean = false,
    onOpenLink: (String) -> Unit = {},
    imageLoader: (suspend (String) -> ByteArray?)? = null,
) {
    val latest by androidx.compose.runtime.rememberUpdatedState(source)
    val state = remember { mutableStateOf<List<MdBlock>?>(MarkdownParseCache.get(source)) }
    // 参考 MusicOne Mio：收到新内容就后台解析最新全文，保留上一份富文本直到新结果就绪；
    // 不额外固定等待，解析期间到达的更多增量由 conflate 合并，只处理最新一份，不补跑旧帧。
    LaunchedEffect(streaming, if (streaming) null else source) {
        if (streaming) {
            androidx.compose.runtime.snapshotFlow { latest }.conflate().collect {
                val batch = latest
                state.value = withContext(Dispatchers.Default) { MarkdownParser.parse(batch) }
            }
        } else {
            state.value = MarkdownParseCache.get(source) ?: withContext(Dispatchers.Default) {
                MarkdownParser.parse(source).also { MarkdownParseCache.put(source, it) }
            }
        }
    }
    val blocks = state.value
    if (blocks == null) {
        // 首帧只占原有正文位置，不把长文档同步解析卡在主线程。
        Spacer(modifier.heightIn(min = 22.dp))
        return
    }
    if (paged) {
        androidx.compose.foundation.lazy.LazyColumn(modifier, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            items(blocks.size, contentType = { blocks[it].javaClass }) { i ->
                MarkdownBlockView(blocks[i], baseColor, fontSize, false, onOpenLink, imageLoader)
            }
        }
        return
    }
    MarkdownBlocks(
        blocks = blocks,
        modifier = modifier,
        baseColor = baseColor,
        fontSize = fontSize,
        compact = false,
        onOpenLink = onOpenLink,
        imageLoader = imageLoader,
    )
}

@Composable
private fun MarkdownBlocks(
    blocks: List<MdBlock>,
    modifier: Modifier,
    baseColor: Color,
    fontSize: Int,
    compact: Boolean,
    onOpenLink: (String) -> Unit,
    imageLoader: (suspend (String) -> ByteArray?)?,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 12.dp)) {
        blocks.forEach { block ->
            MarkdownBlockView(block, baseColor, fontSize, compact, onOpenLink, imageLoader)
        }
    }
}

@Composable
private fun MarkdownBlockView(
    block: MdBlock,
    baseColor: Color,
    fontSize: Int,
    compact: Boolean,
    onOpenLink: (String) -> Unit,
    imageLoader: (suspend (String) -> ByteArray?)?,
) {
    val palette = LocalDeskPalette.current
    when (block) {
        is MdBlock.Heading -> {
            val size = when (block.level) {
                1 -> 22; 2 -> 19; 3 -> 17; 4 -> 16; 5 -> 15; else -> 14
            }
            InlineRichText(
                inlines = block.inlines,
                color = baseColor,
                fontSize = size,
                fontWeight = FontWeight.SemiBold,
                lineHeight = (size * 1.45f).sp,
                onOpenLink = onOpenLink,
            )
        }
        is MdBlock.Paragraph -> {
            val hasText = block.inlines.any { it !is MdInline.Image && it !is MdInline.SoftBreak && it !is MdInline.HardBreak }
            if (hasText) {
                InlineRichText(
                    inlines = block.inlines,
                    color = baseColor,
                    fontSize = fontSize,
                    lineHeight = (fontSize * when (com.mio.state.Preference.LineHeight.value) { 0 -> 1.5f; 2 -> 1.9f; else -> 1.58f }).sp,
                    onOpenLink = onOpenLink,
                )
            }
            block.inlines.filterIsInstance<MdInline.Image>().forEach { image ->
                MarkdownImage(image, imageLoader, onOpenLink)
            }
        }
        is MdBlock.CodeBlock -> MarkdownCodeBlock(block.language, block.text, fontSize)
        is MdBlock.Quote -> Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(palette.low.copy(alpha = 0.45f)).padding(vertical = 8.dp),
        ) {
            Box(Modifier.width(3.dp).height(22.dp).padding(start = 0.dp).background(palette.accent.copy(alpha = 0.7f), RoundedCornerShape(2.dp)))
            Spacer(Modifier.width(10.dp))
            MarkdownBlocks(
                blocks = block.blocks,
                modifier = Modifier.weight(1f).padding(end = 10.dp),
                baseColor = palette.textSecondary,
                fontSize = (fontSize - 1).coerceAtLeast(13),
                compact = true,
                onOpenLink = onOpenLink,
                imageLoader = imageLoader,
            )
        }
        is MdBlock.ListBlock -> Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(if (compact) 3.dp else 5.dp)) {
            block.items.forEachIndexed { index, item ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                    val marker = when {
                        item.checked == true -> "☑"
                        item.checked == false -> "☐"
                        block.ordered -> "${block.start + index}."
                        else -> "•"
                    }
                    Text(
                        text = marker,
                        color = when {
                            item.checked == true -> palette.accent
                            item.checked == false -> palette.textMuted
                            else -> palette.textMuted
                        },
                        fontSize = fontSize.sp,
                        lineHeight = (fontSize * when (com.mio.state.Preference.LineHeight.value) { 0 -> 1.5f; 2 -> 1.9f; else -> 1.58f }).sp,
                        modifier = Modifier.padding(start = 5.dp).width(if (block.ordered) 30.dp else 24.dp),
                    )
                    MarkdownBlocks(
                        blocks = item.blocks,
                        modifier = Modifier.weight(1f),
                        baseColor = baseColor,
                        fontSize = fontSize,
                        compact = true,
                        onOpenLink = onOpenLink,
                        imageLoader = imageLoader,
                    )
                }
            }
        }
        is MdBlock.Table -> MarkdownTable(block.rows, fontSize, onOpenLink)
        is MdBlock.MathBlock -> Box(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(palette.low.copy(alpha = 0.7f)).padding(horizontal = 14.dp, vertical = 14.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = MathUnicode.format(block.formula),
                color = palette.textPrimary,
                fontSize = (fontSize + 1).sp,
                lineHeight = (fontSize * 1.7f).sp,
                textAlign = TextAlign.Center,
            )
        }
        is MdBlock.Html -> Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(palette.low).padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text("HTML 原文（仅作文本显示，未执行）", color = palette.textMuted, fontSize = DeskType.micro)
            SelectionContainer {
                Text(block.raw, color = palette.textSecondary, fontSize = DeskType.caption, lineHeight = 18.sp, fontFamily = MonoFamily)
            }
        }
        MdBlock.Divider -> Box(Modifier.fillMaxWidth().padding(vertical = 6.dp).height(1.dp).background(palette.subtle))
    }
}

@Composable
private fun InlineRichText(
    inlines: List<MdInline>,
    color: Color,
    fontSize: Int,
    lineHeight: androidx.compose.ui.unit.TextUnit,
    onOpenLink: (String) -> Unit,
    fontWeight: FontWeight = FontWeight.Normal,
) {
    val palette = LocalDeskPalette.current
    val linkStyles = remember(palette.accent) {
        TextLinkStyles(style = SpanStyle(color = palette.accent, fontWeight = FontWeight.Medium, textDecoration = TextDecoration.Underline))
    }
    val listener = remember(onOpenLink) {
        object : LinkInteractionListener {
            override fun onClick(link: LinkAnnotation) {
                when (link) {
                    is LinkAnnotation.Clickable -> onOpenLink(link.tag)
                    is LinkAnnotation.Url -> onOpenLink(link.url)
                }
            }
        }
    }
    val annotated = remember(inlines, palette, linkStyles, listener) {
        buildAnnotatedString { appendInlines(inlines, palette, linkStyles, listener) }
    }
    val codeLayout = remember { mutableStateOf<androidx.compose.ui.text.TextLayoutResult?>(null) }
    Text(
        text = annotated,
        modifier = Modifier.inlineCodeBackground(codeLayout, palette.textPrimary.copy(alpha = 0.065f)),
        onTextLayout = { codeLayout.value = it },
        style = androidx.compose.material3.LocalTextStyle.current.copy(
            lineBreak = if (annotated.getStringAnnotations("desk-code", 0, annotated.length).isEmpty())
                androidx.compose.ui.text.style.LineBreak.Simple else androidx.compose.ui.text.style.LineBreak.Paragraph,
        ),
        color = color,
        fontSize = fontSize.sp,
        lineHeight = lineHeight,
        fontWeight = fontWeight,
    )
}

private val localPathPattern = Regex("""(?:(?:/root/workspaces?/)|(?:[A-Za-z0-9._\-\u4e00-\u9fff]+/))[A-Za-z0-9._\-\u4e00-\u9fff/]+\.[A-Za-z0-9]{1,8}""")

private fun AnnotatedString.Builder.appendInlines(
    inlines: List<MdInline>,
    palette: com.mio.theme.DeskPalette,
    linkStyles: TextLinkStyles,
    listener: LinkInteractionListener,
) {
    fun appendText(value: String) {
        var cursor = 0
        for (match in localPathPattern.findAll(value)) {
            if (match.range.first > cursor) append(value.substring(cursor, match.range.first))
            withLink(LinkAnnotation.Clickable(match.value, linkStyles, listener)) { append(match.value) }
            cursor = match.range.last + 1
        }
        if (cursor < value.length) append(value.substring(cursor))
    }
    inlines.forEach { inline ->
        when (inline) {
            is MdInline.Literal -> appendText(inline.text.replace("\\$", "$"))
            is MdInline.Strong -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                appendInlines(inline.children, palette, linkStyles, listener)
            }
            is MdInline.Emphasis -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                appendInlines(inline.children, palette, linkStyles, listener)
            }
            is MdInline.Strike -> withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough, color = palette.textMuted)) {
                appendInlines(inline.children, palette, linkStyles, listener)
            }
            is MdInline.Code -> withStyle(SpanStyle(fontFamily = MonoFamily, color = palette.textPrimary, fontSize = 0.91f.em)) {
                pushStringAnnotation("desk-code", "")
                append(inline.text)
                pop()
            }
            is MdInline.Math -> withStyle(SpanStyle(color = palette.textEmph, fontStyle = FontStyle.Italic)) {
                append(MathUnicode.format(inline.formula))
            }
            is MdInline.Link -> {
                val dest = inline.destination
                val link = if (dest.startsWith("http://") || dest.startsWith("https://") || dest.startsWith("mailto:")) {
                    LinkAnnotation.Url(dest, linkStyles)
                } else LinkAnnotation.Clickable(dest, linkStyles, listener)
                withLink(link) { appendInlines(inline.children, palette, linkStyles, listener) }
            }
            is MdInline.Image -> withLink(LinkAnnotation.Clickable(inline.destination, linkStyles, listener)) {
                append("[图片：${inline.alt.ifBlank { inline.destination }}]")
            }
            MdInline.SoftBreak -> append("\n")
            MdInline.HardBreak -> append("\n")
        }
    }
}

@Composable
private fun MarkdownCodeBlock(language: String, text: String, fontSize: Int) {
    val palette = LocalDeskPalette.current
    val clipboard = LocalClipboardManager.current
    var expanded by remember { mutableStateOf(false) }
    val lines = remember(text) { text.count { it == '\n' } + 1 }
    val defaultWrap = com.mio.state.Preference.Wrap.enabled
    var wrap by remember(defaultWrap) { mutableStateOf(defaultWrap) }
    var copied by remember(text) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) { delay(1300); copied = false }
    }
    var highlighted by remember(text, language, palette) { mutableStateOf(AnnotatedString(text)) }
    LaunchedEffect(text, language, palette) {
        if (text.length <= 100_000) {
            highlighted = withContext(Dispatchers.Default) { CodeHighlighter.highlight(text, language, palette) }
        }
    }
    Column(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(palette.low)
            .border(1.dp, palette.subtle, RoundedCornerShape(12.dp)),
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 6.dp, top = 5.dp, bottom = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Code, null, tint = palette.textSecondary, modifier = Modifier.size(17.dp))
            Text(
                text = when (language.lowercase()) {
                    "md", "markdown" -> "Markdown"
                    "json", "html", "css", "sql", "xml" -> language.uppercase()
                    "js", "javascript" -> "JavaScript"
                    "ts", "typescript" -> "TypeScript"
                    else -> language.ifBlank { "代码" }.replaceFirstChar { it.uppercase() }
                },
                color = palette.textPrimary, fontWeight = FontWeight.Medium,
                fontSize = DeskType.detail,
                modifier = Modifier.weight(1f).padding(start = 8.dp),
            )
            DeskIconButton(Icons.AutoMirrored.Rounded.WrapText, if (wrap) "禁用自动换行" else "启用自动换行",
                { wrap = !wrap }, selected = wrap, size = 34.dp, iconSize = 17.dp)
            Crossfade(copied, animationSpec = deskTween(150), label = "复制代码") { done ->
                DeskIconButton(if (done) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                    if (done) "已复制" else "复制代码", {
                        clipboard.setText(AnnotatedString(text))
                        copied = true
                    }, size = 34.dp, iconSize = 16.dp)
            }
        }
        Box(Modifier.fillMaxWidth()
            .then(if (lines > 80) Modifier.animateContentSize(deskTween(220)) else Modifier)
            .then(if (wrap) Modifier else Modifier.horizontalScroll(rememberScrollState()))) {
            SelectionContainer {
                Text(
                    text = highlighted,
                    color = palette.textPrimary,
                    fontFamily = MonoFamily,
                    fontSize = (fontSize - 2).coerceAtLeast(13).sp,
                    lineHeight = (fontSize + 7).sp,
                    softWrap = wrap,
                    maxLines = if (expanded) Int.MAX_VALUE else 80,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp, top = 8.dp),
                )
            }
        }
        if (lines > 80) {
            Text(
                text = if (expanded) "收起代码" else "展开全部代码（$lines 行）",
                color = palette.accent,
                fontSize = DeskType.caption,
                modifier = Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(horizontal = 12.dp, vertical = 7.dp),
            )
        }
    }
}

@Composable
private fun MarkdownTable(rows: List<MdTableRow>, fontSize: Int, onOpenLink: (String) -> Unit) {
    if (rows.isEmpty()) return
    val palette = LocalDeskPalette.current
    val columnCount = rows.maxOfOrNull { it.cells.size }?.coerceAtLeast(1) ?: 1
    val limit = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.height.coerceAtLeast(1) * 2
    var expanded by remember(rows) { mutableStateOf(false) }
    var fullHeight by remember(rows) { mutableIntStateOf(0) }
    val cap = with(androidx.compose.ui.platform.LocalDensity.current) { limit.toDp() }
    Column(Modifier.fillMaxWidth()) {
        BoxWithConstraints(Modifier.fillMaxWidth().then(if (expanded) Modifier else Modifier.heightIn(max = cap))
            .clip(RoundedCornerShape(8.dp)).border(1.dp, palette.subtle, RoundedCornerShape(8.dp))) {
            val width = maxOf(maxWidth / columnCount, 124.dp)
            Column(Modifier.horizontalScroll(rememberScrollState())
                .wrapContentHeight(align = Alignment.Top, unbounded = true).onSizeChanged { fullHeight = it.height }) {
                rows.forEachIndexed { rowIndex, row ->
                    Row(Modifier.height(IntrinsicSize.Min)) {
                        for (column in 0 until columnCount) {
                            val cell = row.cells.getOrNull(column)
                            val align = when (cell?.align) {
                                MdAlign.CENTER -> TextAlign.Center
                                MdAlign.END -> TextAlign.End
                                else -> TextAlign.Start
                            }
                            Box(
                                Modifier.width(width).fillMaxHeight()
                                    .background(if (row.header) palette.high else if (rowIndex % 2 == 1) palette.low.copy(alpha = 0.45f) else Color.Transparent)
                                    .border(0.5.dp, palette.subtle)
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                            ) {
                                if (cell != null) {
                                    InlineRichText(
                                        inlines = cell.inlines,
                                        color = palette.textPrimary,
                                        fontSize = (fontSize - 1).coerceAtLeast(13),
                                        lineHeight = ((fontSize + 4)).sp,
                                        onOpenLink = onOpenLink,
                                        fontWeight = if (row.header) FontWeight.SemiBold else FontWeight.Normal,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        if (fullHeight > limit) Text(if (expanded) "收起表格" else "展开完整表格", color = palette.accent,
            fontSize = DeskType.caption, modifier = Modifier.clickable { expanded = !expanded }.padding(8.dp))
    }
}

@Composable
private fun MarkdownImage(image: MdInline.Image, imageLoader: (suspend (String) -> ByteArray?)?, onOpenLink: (String) -> Unit) {
    val palette = LocalDeskPalette.current
    val bitmapState = remember(image.destination) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(image.destination, imageLoader) {
        val bytes = runCatching { imageLoader?.invoke(image.destination) }.getOrNull()
        bitmapState.value = if (bytes != null) {
            withContext(Dispatchers.Default) { runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull() }
        } else null
    }
    val bitmap = bitmapState.value
    if (bitmap != null) {
        ComposeImage(
            bitmap = bitmap,
            contentDescription = image.alt,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp).clip(RoundedCornerShape(10.dp)).clickable { onOpenLink(image.destination) },
        )
    } else {
        Text(
            text = "图片：${image.alt.ifBlank { image.destination }}（点击打开）",
            color = palette.textMuted,
            fontSize = DeskType.caption,
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(palette.low).clickable { onOpenLink(image.destination) }
                .padding(horizontal = 10.dp, vertical = 7.dp),
        )
    }
}
