package com.mio.ui.quote

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mio.theme.DeskType
import com.mio.theme.LocalDeskPalette
import com.mio.theme.MonoFamily
import com.mio.ui.components.DeskIconButton
import com.mio.ui.components.FileSymbol
import com.mio.ui.settings.SettingsReveal
import com.mio.ui.task.TaskAction

/** 草稿里的内容引用：来源、长度、展开预览与单项移除；插入或移除后可撤销一次。 */
@Composable
internal fun QuoteStrip(draft: String, undo: (() -> Unit)?, remove: (String) -> Unit) {
    val palette = LocalDeskPalette.current
    val quotes = remember(draft) { QuoteStore.used(draft) }
    var opened by remember { mutableStateOf<String?>(null) }
    var shown by remember { mutableStateOf(quotes) }
    if (quotes.isNotEmpty()) shown = quotes
    SettingsReveal(quotes.isNotEmpty() || undo != null) {
        Column(Modifier.padding(bottom = 6.dp)) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                (if (quotes.isEmpty() && undo != null) emptyList() else quotes.ifEmpty { shown }).forEach { quote ->
                    key(quote.id) {
                        Row(Modifier.clip(RoundedCornerShape(9.dp)).background(if (opened == quote.id) palette.accentSoft else palette.high)
                            .clickable { opened = if (opened == quote.id) null else quote.id }.padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            FileSymbol(quote.label.substringBefore(':'), 14.dp)
                            Text(quote.label, Modifier.padding(horizontal = 5.dp).widthIn(max = 170.dp), color = palette.textPrimary, fontSize = DeskType.caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(quoteSize(quote.text), color = palette.textMuted, fontSize = DeskType.micro, maxLines = 1)
                            DeskIconButton(Icons.Rounded.Close, "移除引用", { remove(quote.id) }, size = 26.dp, iconSize = 12.dp)
                        }
                    }
                }
                undo?.let { TaskAction("撤销", onClick = it) }
            }
            val current = quotes.find { it.id == opened }
            var last by remember { mutableStateOf<Quote?>(null) }
            if (current != null) last = current
            SettingsReveal(current != null) {
                last?.let { quote ->
                    Column(Modifier.padding(top = 6.dp).fillMaxWidth().heightIn(max = 170.dp).clip(RoundedCornerShape(10.dp)).background(palette.low).verticalScroll(rememberScrollState()).padding(9.dp)) {
                        Text(quote.source, color = palette.textMuted, fontSize = DeskType.caption)
                        Text(quote.text.take(6000) + if (quote.text.length > 6000) "\n…（预览到此，发送时包含全部）" else "", color = palette.textSecondary, fontSize = DeskType.caption, fontFamily = MonoFamily)
                    }
                }
            }
        }
    }
}
