package com.deskone.ui.office

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 按自然行分批测量。小文件保留完整文本选择。 */
internal fun textPages(source: String): List<String> {
    if (source.length <= 4096) return listOf(source)
    return buildList {
        var from = 0
        while (source.length - from > 4096) {
            val end = source.indexOf('\n', from + 4096)
            if (end < 0) break
            add(source.substring(from, end).removeSuffix("\r"))
            from = end + 1
        }
        add(source.substring(from))
    }
}

@Composable
internal fun PlainDocument(source: String, modifier: Modifier) {
    val palette = LocalDeskPalette.current
    val pages by produceState(if (source.length <= 4096) listOf(source) else emptyList(), source) {
        if (source.length > 4096) value = withContext(Dispatchers.Default) { textPages(source) }
    }
    Box(modifier.padding(horizontal = 22.dp), contentAlignment = Alignment.TopCenter) {
        SelectionContainer {
            LazyColumn(Modifier.widthIn(max = 900.dp).fillMaxWidth(), contentPadding = PaddingValues(vertical = 22.dp)) {
                items(pages.size) { index ->
                    Text(pages[index], color = palette.textPrimary, fontSize = DeskType.reading, lineHeight = 24.sp)
                }
            }
        }
    }
}
