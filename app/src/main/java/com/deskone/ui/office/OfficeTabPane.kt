package com.deskone.ui.office

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deskone.AppGraph
import com.deskone.core.model.DocxBlock
import com.deskone.core.model.OfficeDocument
import com.deskone.theme.LocalDeskPalette
import com.deskone.ui.components.DeskDivider
import com.deskone.ui.components.EmptyHint
import com.deskone.ui.components.MarkdownText
import com.deskone.theme.DeskType

@Composable
fun OfficeTabPane(graph: AppGraph, modifier: Modifier = Modifier) {
    val palette = LocalDeskPalette.current
    val state by graph.office.state.collectAsState()
    Column(modifier.background(palette.base)) {
        Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).fillMaxHeight().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    state.selectedPath ?: "Office 预览",
                    color = palette.textPrimary,
                    fontSize = DeskType.detail,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                state.statusMessage?.let {
                    Text(it, color = palette.textMuted, fontSize = DeskType.caption, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(190.dp))
                    Spacer(Modifier.width(8.dp))
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(palette.accentSoft)
                        .clickable { graph.office.openInAdjacentWindow() }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Text("↗ 分屏精修", color = palette.accent, fontSize = DeskType.caption, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        DeskDivider()
        Row(Modifier.weight(1f).fillMaxWidth()) {
            Column(
                modifier = Modifier.width(184.dp).fillMaxHeight().background(palette.low).verticalScroll(rememberScrollState()).padding(7.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text("Office 文件", color = palette.textMuted, fontSize = DeskType.caption, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 5.dp, vertical = 4.dp))
                state.files.forEach { file ->
                    val selected = file.relativePath == state.selectedPath
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (selected) palette.high else Color.Transparent)
                            .clickable { graph.office.selectFile(file.relativePath) }
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val ext = file.relativePath.substringAfterLast('.', "").uppercase()
                        Box(Modifier.clip(RoundedCornerShape(8.dp)).background(palette.container).padding(horizontal = 5.dp, vertical = 2.dp)) {
                            Text(ext.take(4), color = palette.accent, fontSize = DeskType.micro, fontWeight = FontWeight.Bold)
                        }
                        Spacer(Modifier.width(7.dp))
                        Text(file.relativePath.substringAfterLast('/'), color = if (selected) palette.textPrimary else palette.textSecondary, fontSize = DeskType.caption, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    }
                }
            }
            Box(Modifier.width(1.dp).fillMaxHeight().background(palette.subtle))
            Box(Modifier.weight(1f).fillMaxHeight()) {
                when {
                    state.loading -> EmptyHint("正在解析文档…", Modifier.fillMaxSize())
                    state.document == null -> EmptyHint(if (state.files.isEmpty()) "当前工作区没有 Office 文件" else "选择文件开始预览", Modifier.fillMaxSize())
                    else -> DocumentPreview(state.document!!, Modifier.fillMaxSize(), state.selectedPath.orEmpty())
                }
            }
        }
    }
}

@Composable
private fun DocumentPreview(document: OfficeDocument, modifier: Modifier, path: String) {
    val palette = LocalDeskPalette.current
    when (document) {
        is OfficeDocument.Markdown -> Box(modifier.verticalScroll(rememberScrollState()).padding(22.dp), contentAlignment = Alignment.TopCenter) {
            MarkdownText(document.source, modifier = Modifier.widthIn(max = 840.dp).fillMaxWidth())
        }
        is OfficeDocument.Csv -> TablePreview(document.rows, palette, modifier, headerRow = true)
        is OfficeDocument.Spreadsheet -> {
            var sheetIndex by remember(document) { mutableIntStateOf(0) }
            val sheet = document.sheets.getOrNull(sheetIndex.coerceIn(0, document.sheets.lastIndex))
            Column(modifier) {
                if (document.sheets.size > 1) {
                    Row(Modifier.fillMaxWidth().background(palette.low).padding(horizontal = 8.dp, vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        document.sheets.forEachIndexed { index, item ->
                            Text(item.name, color = if (index == sheetIndex) palette.accent else palette.textMuted, fontSize = DeskType.caption, modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(if (index == sheetIndex) palette.accentSoft else Color.Transparent).clickable { sheetIndex = index }.padding(horizontal = 8.dp, vertical = 4.dp))
                        }
                    }
                    DeskDivider()
                }
                if (sheet != null) TablePreview(sheet.rows, palette, Modifier.weight(1f).fillMaxWidth(), headerRow = true) else EmptyHint("空工作表", Modifier.weight(1f).fillMaxWidth())
            }
        }
        is OfficeDocument.Docx -> DocxPreview(document.blocks, modifier)
        is OfficeDocument.Unsupported -> EmptyHint(document.message + " · " + document.fileName, modifier)
    }
}

@Composable
private fun TablePreview(rows: List<List<String>>, palette: com.deskone.theme.DeskPalette, modifier: Modifier, headerRow: Boolean) {
    if (rows.isEmpty()) {
        EmptyHint("表格为空", modifier)
        return
    }
    val columns = rows.maxOfOrNull { it.size }?.coerceAtLeast(1) ?: 1
    Box(modifier.verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState()).padding(12.dp)) {
        Column(Modifier.clip(RoundedCornerShape(8.dp)).border(1.dp, palette.subtle, RoundedCornerShape(8.dp))) {
            rows.forEachIndexed { rowIndex, row ->
                Row {
                    for (column in 0 until columns) {
                        Box(
                            modifier = Modifier
                                .width(152.dp)
                                .background(if (headerRow && rowIndex == 0) palette.high else if (rowIndex % 2 == 1) palette.low.copy(alpha = 0.45f) else Color.Transparent)
                                .border(0.5.dp, palette.subtle)
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                        ) {
                            Text(
                                text = row.getOrNull(column).orEmpty(),
                                color = palette.textPrimary,
                                fontSize = DeskType.detail,
                                fontWeight = if (headerRow && rowIndex == 0) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DocxPreview(blocks: List<DocxBlock>, modifier: Modifier) {
    val palette = LocalDeskPalette.current
    val paper = Color(0xFFF6F4EE)
    val ink = Color(0xFF232323)
    val border = Color(0xFFD6D2C7)
    Box(modifier.fillMaxSize().background(palette.lowest).verticalScroll(rememberScrollState()).padding(18.dp), contentAlignment = Alignment.TopCenter) {
        Surface(
            modifier = Modifier.widthIn(max = 760.dp).fillMaxWidth(),
            color = paper,
            shape = RoundedCornerShape(8.dp),
            shadowElevation = 14.dp,
        ) {
            Column(Modifier.padding(horizontal = 34.dp, vertical = 30.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
                if (blocks.isEmpty()) Text("文档正文为空", color = ink.copy(alpha = 0.6f), fontSize = DeskType.detail)
                blocks.forEach { block ->
                    when (block) {
                        is DocxBlock.Paragraph -> Text(
                            block.text,
                            color = ink,
                            fontSize = if (block.heading) 18.sp else 12.5.sp,
                            lineHeight = if (block.heading) 26.sp else 20.sp,
                            fontWeight = if (block.heading) FontWeight.Bold else FontWeight.Normal,
                        )
                        is DocxBlock.Table -> {
                            val columns = block.rows.maxOfOrNull { it.size }?.coerceAtLeast(1) ?: 1
                            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(3.dp)).border(1.dp, border)) {
                                block.rows.forEachIndexed { rowIndex, row ->
                                    Row(Modifier.fillMaxWidth()) {
                                        for (column in 0 until columns) {
                                            Box(
                                                Modifier.weight(1f).background(if (rowIndex == 0) Color(0xFFEAE7DF) else paper).border(0.5.dp, border).padding(horizontal = 7.dp, vertical = 6.dp),
                                            ) {
                                                Text(row.getOrNull(column).orEmpty(), color = ink, fontSize = DeskType.caption, fontWeight = if (rowIndex == 0) FontWeight.SemiBold else FontWeight.Normal)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}