package com.deskone.ui.office

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.deskone.state.OfficeController
import com.deskone.state.OfficeUiState
import com.deskone.state.supportsCollabora
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import com.deskone.ui.chat.PopupCard
import com.deskone.ui.chat.PopupOption
import com.deskone.ui.components.*

@Composable
internal fun OfficeToolbar(
    controller: OfficeController, state: OfficeUiState, documents: Boolean,
    embedded: Boolean, fileReady: Boolean,
    togglePreview: () -> Unit, enterFullscreen: () -> Unit,
) {
    val palette = LocalDeskPalette.current
    val path = state.selectedPath
    val collabora = path != null && supportsCollabora(path)
    var more by remember(path) { mutableStateOf(false) }
    var anchor by remember { mutableStateOf(Rect.Zero) }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val narrow = maxWidth < 410.dp
        Row(Modifier.fillMaxWidth().height(42.dp).padding(start = 10.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(state.statusMessage ?: path?.substringAfterLast('/') ?: if (documents) "文档" else "Office",
                color = palette.textPrimary, fontSize = DeskType.detail, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (!narrow && collabora) Text(if (embedded) "快速预览" else "Collabora", color = palette.accent, fontSize = DeskType.detail,
                modifier = Modifier.clickable { togglePreview() }.padding(8.dp))
            if (!narrow && path != null) Text("用…打开", color = palette.textSecondary, fontSize = DeskType.detail,
                modifier = Modifier.clickable { controller.openWith() }.padding(8.dp))
            DeskIconButton(Icons.Rounded.Fullscreen, "完全全屏", enterFullscreen,
                enabled = state.document != null || fileReady, size = 32.dp, iconSize = 19.dp)
            DeskIconButton(Icons.Rounded.MoreHoriz, "更多文件操作", { more = true },
                modifier = BoundsReporter { anchor = it }, size = 32.dp)
        }
        AnchoredPopup(more, { more = false }, anchor, Modifier.width(192.dp)) {
            PopupCard {
                if (narrow && collabora) PopupOption(if (embedded) "快速预览" else "Collabora", null, false) {
                    more = false
                    togglePreview()
                }
                if (narrow && path != null) PopupOption("用…打开", null, false) {
                    more = false
                    controller.openWith()
                }
                PopupOption("刷新文件列表", null, false) {
                    more = false
                    controller.refresh()
                }
            }
        }
    }
}
