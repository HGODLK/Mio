package com.deskone.state

import com.deskone.core.model.ChatThread

internal fun ChatThread.canRebind() = remoteSessionId.isNullOrEmpty() && messages.isEmpty() && !archived

internal fun List<ChatThread>.workspaceThread(projectId: String, lastId: String?): ChatThread? {
    val local = filter { it.projectId == projectId && !it.archived }
    return local.find { it.id == lastId } ?: local.maxByOrNull { it.updatedAt }
}
