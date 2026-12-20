package com.deskone.ui.sidebar

import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.dp
import com.deskone.AppGraph
import com.deskone.core.model.ChatThread
import com.deskone.ui.chat.*
import com.deskone.ui.components.AnchoredPopup
import com.deskone.ui.components.GlassPrompt

internal class ThreadMenuState {
    var target by mutableStateOf<ChatThread?>(null)
        private set
    var anchor by mutableStateOf(Rect.Zero)
        private set
    var visible by mutableStateOf(false)
        private set

    fun open(thread: ChatThread, rect: Rect) {
        target = thread
        anchor = rect
        visible = true
    }

    fun dismiss() { visible = false }
}

@Composable
internal fun ThreadActionsMenu(
    graph: AppGraph, actions: ThreadMenuState, pinnedIds: Set<String>,
    rename: (ChatThread) -> Unit, bind: (ChatThread) -> Unit, pinned: (ChatThread) -> Unit,
) {
    val thread = actions.target ?: return
    var deleting by remember(thread.id) { mutableStateOf(false) }
    AnchoredPopup(actions.visible, actions::dismiss, actions.anchor, Modifier.width(206.dp), alignEnd = false) {
        PopupCard {
            PopupHeading(thread.title)
            PopupOption(if (thread.id in pinnedIds) "取消置顶" else "置顶", null, false) {
                actions.dismiss()
                graph.threads.togglePin(thread.id)
                pinned(thread)
            }
            PopupOption("重命名", null, false) { actions.dismiss(); rename(thread) }
            PopupOption("绑定工作区", null, false) { actions.dismiss(); bind(thread) }
            PopupOption("归档", null, false) { actions.dismiss(); graph.agent.archiveThread(thread.id) }
            PopupDivider()
            PopupOption("删除会话", null, false) { actions.dismiss(); deleting = true }
        }
    }
    if (deleting) GlassPrompt(
        onDismissRequest = { deleting = false },
        title = { Text("删除会话？") },
        text = { Text("将结束「${thread.title}」的活动任务并删除本地会话和会话专属资料。工作区文件保留，此操作无法撤销。") },
        dismissButton = { close -> TextButton(close) { Text("取消") } },
        confirmButton = { close ->
            TextButton({
                close()
                graph.agent.deleteThread(thread.id)
                graph.browserCaptures.clearThread(thread.id)
                ChatDraftMemory.put(thread.id, "")
                ChatStageFoldMemory.clearThread(thread.id)
            }) { Text("删除") }
        },
    )
}
