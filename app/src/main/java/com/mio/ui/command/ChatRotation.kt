package com.mio.ui

import com.mio.core.model.ChatThread

// 空白的预备会话不参与轮换，已有输入的草稿必须可以切回。
internal fun nextChat(
    threads: List<ChatThread>,
    project: String,
    selected: String,
    hasDraft: (String) -> Boolean,
): String? {
    val ids = threads.filter {
        it.projectId == project && !it.archived && (!it.isDraft || it.id == selected || hasDraft(it.id))
    }.map { it.id }
    return if (ids.isEmpty()) null else ids[(ids.indexOf(selected) + 1) % ids.size]
}
