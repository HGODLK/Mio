package com.mio.ui.chat

import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mio.motion.deskTween
import com.mio.notification.ReplyDraft
import com.mio.notification.ReplyDrafts
import com.mio.theme.DeskType
import com.mio.theme.LocalDeskPalette

/** 通知里没能送达的回复：由用户决定放回输入框或丢弃，不改动正在写的内容。 */
@Composable
internal fun ReplyDraftBar(thread: String, onUse: (String) -> Unit) {
    val drafts = ReplyDrafts.of(LocalContext.current)
    val all by drafts.visible.collectAsState()
    val item = all.firstOrNull { it.thread == thread }
    val retained = remember(thread) { mutableStateOf<ReplyDraft?>(null) }
    if (item != null) SideEffect { retained.value = item }
    val palette = LocalDeskPalette.current
    val shape = RoundedCornerShape(16.dp)
    AnimatedVisibility(item != null,
        enter = expandVertically(deskTween(240), expandFrom = Alignment.Bottom) + fadeIn(deskTween(180)),
        exit = shrinkVertically(deskTween(200), shrinkTowards = Alignment.Bottom) + fadeOut(deskTween(150))) {
        val shown = item ?: retained.value ?: return@AnimatedVisibility
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 3.dp).clip(shape).background(palette.base)
            .border(1.dp, palette.subtle, shape).padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("通知中的回复未发送", color = palette.textSecondary, fontSize = DeskType.caption)
                Text(shown.text, color = palette.textPrimary, fontSize = DeskType.detail, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Text("丢弃", Modifier.clip(shape).clickable(item != null) { drafts.remove(shown.id) }.padding(12.dp),
                color = palette.textMuted, fontSize = DeskType.detail)
            Text("放入输入框", Modifier.clip(shape).clickable(item != null) { onUse(shown.text); drafts.remove(shown.id) }.padding(12.dp),
                color = palette.accent, fontSize = DeskType.detail)
        }
    }
}
