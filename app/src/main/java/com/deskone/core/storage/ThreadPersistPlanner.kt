package com.deskone.core.storage

import com.deskone.core.model.ChatThread

/** 按线程分片落盘时的增量计划：只列出需要写入或删除的分片，未变化的其它线程不参与。 */
internal data class ThreadPersistPlan(
    /** 需要写入分片的线程：相对上次成功落盘有变化，或从未落盘。 */
    val writes: List<ChatThread>,
    /** 已不在当前线程列表里的旧线程 ID：对应分片需要删除。 */
    val deletes: List<String>,
)

internal object ThreadPersistPlanner {
    /**
     * 草稿不落盘：与旧版保存过滤规则完全一致，未发送的新建/预备草稿（draft- 前缀且仍是草稿）不写入；
     * 正式会话、已归档记录以及发送过消息的线程照常保存。
     */
    fun persistable(threads: List<ChatThread>): List<ChatThread> =
        threads.filterNot { it.isDraft && it.id.startsWith("draft-") }

    /**
     * 对比上次成功落盘的基线，只挑出变化的线程。未变化的线程在内存里是同一实例时 equals 立即命中，
     * 不会触发重新序列化，也不会重写它的分片文件。
     */
    fun plan(baseline: Map<String, ChatThread>, threads: List<ChatThread>): ThreadPersistPlan {
        val current = persistable(threads)
        val currentIds = current.mapTo(HashSet()) { it.id }
        val writes = current.filter { thread ->
            val saved = baseline[thread.id]
            saved == null || (saved !== thread && saved != thread)
        }
        val deletes = baseline.keys.filter { it !in currentIds }
        return ThreadPersistPlan(writes, deletes)
    }
}
