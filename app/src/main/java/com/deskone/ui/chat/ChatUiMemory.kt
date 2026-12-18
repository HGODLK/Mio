package com.deskone.ui.chat

import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

/** 只存会话切换要恢复的滚动位置，不承载消息业务状态。 */
internal object ChatScrollMemory {
    data class Saved(val index: Int = 0, val offset: Int = 0, val follow: Boolean = true)
    private val values = ConcurrentHashMap<String, Saved>()
    fun get(threadId: String): Saved? = values[threadId]
    fun save(threadId: String, index: Int, offset: Int, follow: Boolean) {
        values[threadId] = Saved(index, offset, follow)
    }
}

/** 记住哪些消息已经出现过，快速返回旧会话时不重播整段历史入场动画。 */
internal object ChatAnimationMemory {
    private val seen = ConcurrentHashMap<String, MutableSet<String>>()

    fun prime(threadId: String, ids: List<String>): Boolean {
        val set = seen.computeIfAbsent(threadId) { Collections.synchronizedSet(HashSet()) }
        synchronized(set) { set.addAll(ids) }
        return true
    }

    fun isNew(threadId: String, id: String): Boolean {
        val set = seen.computeIfAbsent(threadId) { Collections.synchronizedSet(HashSet()) }
        return synchronized(set) { set.add(id) }
    }
}

/** 每个会话独立的未发送草稿，切换会话或工作台后返回不丢输入。 */
internal object ChatDraftMemory {
    private val drafts = ConcurrentHashMap<String, String>()
    fun get(threadId: String): String = drafts[threadId].orEmpty()
    fun put(threadId: String, text: String) {
        if (text.isEmpty()) drafts.remove(threadId) else drafts[threadId] = text
    }
}
