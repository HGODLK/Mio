package com.deskone.ui.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.*
import androidx.compose.ui.unit.dp
import com.deskone.AppGraph
import com.deskone.core.model.ChatThread
import com.deskone.theme.*
import com.deskone.ui.components.AnchoredPopup

@Composable
internal fun DraftWorkspace(graph: AppGraph, thread: ChatThread, name: String) {
    val projects by graph.threads.projects.collectAsState()
    val palette = LocalDeskPalette.current
    var open by remember { mutableStateOf(false) }
    var anchor by remember { mutableStateOf(Rect.Zero) }
    Row(Modifier.padding(start=20.dp, bottom=4.dp).onGloballyPositioned { anchor = it.boundsInWindow() }
        .clip(RoundedCornerShape(12.dp)).clickable { open = true }.padding(8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(Icons.Rounded.FolderOpen, "选择工作区", Modifier.size(16.dp), tint = palette.textSecondary)
        Text(name, color = palette.textSecondary, fontSize = DeskType.detail, maxLines = 1)
        Icon(Icons.Rounded.KeyboardArrowDown, null, Modifier.size(15.dp), tint = palette.textMuted)
    }
    AnchoredPopup(open, { open = false }, anchor, Modifier.width(280.dp), alignEnd = false) {
        PopupCard {
            PopupHeading("工作区")
            projects.forEach { project ->
                PopupOption(project.name, project.guestPath, thread.projectId == project.id) {
                    if (!graph.threads.bindDraft(thread.id,project.id)) graph.shell.showToast("请在新对话中选择工作区")
                    open = false
                }
            }
        }
    }
}
