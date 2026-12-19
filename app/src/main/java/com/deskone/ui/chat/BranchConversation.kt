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

internal fun editPrompt(graph: AppGraph, source: ChatThread, message: com.deskone.core.model.ChatMessage) {
    if (graph.threads.selectedThreadId.value != source.id) return
    val index = source.messages.indexOfFirst { it.id == message.id }
    if (index < 0) return
    val prior = source.messages.getOrNull(index - 1)?.let { branchDraft(source.messages, it.id) }
    val prefix = prior?.removeSuffix("接下来，")?.plus("修改后的请求\n")
    val branch = graph.threads.newInProject(source.projectId, source.backend)
    graph.threads.updateThread(branch.id) { it.copy(editContext = prefix) }
    ChatDraftMemory.put(branch.id, message.content)
    graph.threads.renameThread(branch.id, "编辑 · " + source.title.removePrefix("编辑 · "))
    graph.shell.focusComposer()
    graph.shell.showToast("已保留原对话。修改草稿后发送，后续回复未带入")
}
