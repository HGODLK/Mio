package com.mio.state

import com.mio.core.model.ChatThread
import com.mio.core.model.Project
import com.mio.core.model.MessageRole

internal fun ChatThread.canRebind() = remoteSessionId.isNullOrEmpty() && messages.isEmpty() && !archived

internal fun List<ChatThread>.workspaceThread(projectId: String, lastId: String?): ChatThread? {
    val local = filter { it.projectId == projectId && !it.archived }
    return local.find { it.id == lastId } ?: local.maxByOrNull { it.updatedAt }
}

// 仅用于本地没有会话标识的主机记录。同一目录有多个工作区时，不能靠列表顺序推断归属。
internal fun List<Project>.importProjectId(cwd: String?, fallback: String): String? {
    if (cwd.isNullOrBlank()) return fallback
    val path = cwd.trimEnd('/')
    val matches = mapNotNull { project ->
        val root = project.guestPath?.takeIf { it.isNotBlank() }?.trimEnd('/') ?: return@mapNotNull null
        if (path == root || path.startsWith("$root/")) project.id to root.length else null
    }
    val longest = matches.maxOfOrNull { it.second } ?: return fallback
    return matches.singleOrNull { it.second == longest }?.first
}

internal fun List<ChatThread>.hasOtherOwner(key: String, threadId: String) =
    any { it.id != threadId && it.remoteSessionId == key }

internal fun ChatThread.releaseDraftKey(key: String): ChatThread =
    if (prepared && remoteSessionId == key && messages.isEmpty()) copy(prepared = false, remoteSessionId = null)
    else this

// 旧版可能把预备会话的关闭通知持久化成唯一消息，导致空草稿被当成正式会话。
internal fun ChatThread.restoreClosedDraft(): ChatThread {
    if (!prepared || archived || !id.startsWith("draft-")) return this
    val notice = messages.singleOrNull() ?: return this
    if (notice.role != MessageRole.ASSISTANT || notice.content != "会话已关闭" ||
        notice.createdAt != 0L || !notice.id.startsWith("n") || notice.id.drop(1).toLongOrNull() == null ||
        notice.toolCalls.isNotEmpty() || notice.thinking.isNotEmpty()) return this
    return copy(messages = emptyList(), prepared = false, remoteSessionId = null)
}
