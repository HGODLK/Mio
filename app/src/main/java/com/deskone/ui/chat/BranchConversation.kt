package com.deskone.ui.chat

import com.deskone.AppGraph
import com.deskone.core.model.ChatThread
import com.deskone.core.model.branchDraft

internal fun branchConversation(graph: AppGraph, source: ChatThread, messageId: String) {
    if (graph.threads.selectedThreadId.value != source.id) return
    val draft = branchDraft(source.messages, messageId) ?: return
    val branch = graph.threads.newThread(source.backend)
    ChatDraftMemory.put(branch.id, draft)
    graph.threads.renameThread(branch.id, "分叉 · " + source.title.removePrefix("分叉 · "))
    graph.shell.focusComposer()
    graph.shell.showToast("已引用对话正文，未发送。与原对话共用工作区文件")
}
