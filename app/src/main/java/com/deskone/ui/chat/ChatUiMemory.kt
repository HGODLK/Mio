package com.deskone.ui.chat

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

/**
 * 只存会话切换要恢复的滚动位置，不承载消息业务状态。
 * 按阶段拆 LazyColumn item 后 item 下标不再是消息下标，因此同时记住首个可见 item 的稳定 key，
 * 切回会话时按 key 重新定位到当前 item 列表中的下标，找不到才回退到旧下标。
 */
internal object ChatScrollMemory {
    data class Saved(
        val key: String? = null,
        val index: Int = 0,
        val offset: Int = 0,
        val follow: Boolean = true,
    )
    private val values = ConcurrentHashMap<String, Saved>()
    fun get(threadId: String): Saved? = values[threadId]
    fun save(threadId: String, key: String?, index: Int, offset: Int, follow: Boolean) {
        values[threadId] = Saved(key, index, offset, follow)
    }
}

/** 记住哪些消息已经出现过，快速返回旧会话时不重播整段历史入场动画。 */
internal object ChatAnimationMemory {
    private val seen = ConcurrentHashMap<String, MutableSet<String>>()

    /** 已见过的阶段头 / 块单元 key，按“会话 + 消息”隔离，只在进程内记忆，不落盘。 */
    private val seenUnits = ConcurrentHashMap<String, MutableSet<String>>()

    fun prime(threadId: String, ids: List<String>): Boolean {
        val set = seen.computeIfAbsent(threadId) { Collections.synchronizedSet(HashSet()) }
        synchronized(set) { set.addAll(ids) }
        return true
    }

    fun isNew(threadId: String, id: String): Boolean {
        val set = seen.computeIfAbsent(threadId) { Collections.synchronizedSet(HashSet()) }
        return synchronized(set) { set.add(id) }
    }

    /** 历史消息首次组合时登记其中已有单元：之后展开折叠或滑回屏幕都不重播入场动画。 */
    fun primeUnits(threadId: String, messageId: String, keys: Collection<String>) {
        val set = unitSet(threadId, messageId)
        synchronized(set) { set.addAll(keys) }
    }

    /**
     * 首次出现的阶段 / 块单元返回 true 并登记；沿用同一稳定 key 再次查询返回 false。
     * 流式增量更新的是同一个块，因此不会反复重播入场；之后追加的新块 key 仍是首次，正常入场。
     */
    fun claimUnit(threadId: String, messageId: String, key: String): Boolean {
        val set = unitSet(threadId, messageId)
        return synchronized(set) { set.add(key) }
    }

    private fun unitSet(threadId: String, messageId: String): MutableSet<String> =
        seenUnits.computeIfAbsent("$threadId\u0000$messageId") { Collections.synchronizedSet(HashSet()) }
}

/** 每个会话独立的未发送草稿，切换会话或工作台后返回不丢输入。 */
internal object ChatDraftMemory {
    private val drafts = ConcurrentHashMap<String, String>()
    fun get(threadId: String): String = drafts[threadId].orEmpty()
    fun put(threadId: String, text: String) {
        if (text.isEmpty()) drafts.remove(threadId) else drafts[threadId] = text
    }
}

/**
 * 逐阶段折叠状态（进程内、可观察）：按“会话 + 消息 + 稳定阶段 id”记录用户手动展开/收起，
 * 以及“运行中曾自动展开过”（完成后保持展开，避免运行→完成收起高度造成闪跳）。
 *
 * 列表按阶段拆 item 后，阶段头 item 会被滑出回收、切换会话后重建；状态放在 item 之外，
 * 回收或切回都不丢，也不会跨阶段、跨消息、跨会话串状态。只保存在内存，不落盘。
 *
 * 存储用普通并发 Map，变更通过 [revision]（StateFlow）通知 Compose 列表重建 item；
 * 这样本对象不依赖 Compose 运行时，纯 JVM 单测可直接验证隔离与持久性。
 */
internal object ChatStageFoldMemory {
    private val overrides = ConcurrentHashMap<String, Boolean>()
    private val everLive = ConcurrentHashMap<String, Boolean>()
    private val _revision = MutableStateFlow(0L)

    /** 折叠状态变更计数：ChatMessageList 订阅它，在手动展开/收起或首次登记运行中展开后重建 item 列表。 */
    val revision: StateFlow<Long> = _revision.asStateFlow()

    private fun key(threadId: String, messageId: String, stageId: String): String =
        "$threadId\u0000$messageId\u0000$stageId"

    /** 用户手动选择：null 表示没选过，由默认规则决定。 */
    fun override(threadId: String, messageId: String, stageId: String): Boolean? =
        overrides[key(threadId, messageId, stageId)]

    fun setOverride(threadId: String, messageId: String, stageId: String, expanded: Boolean) {
        val previous = overrides.put(key(threadId, messageId, stageId), expanded)
        if (previous != expanded) _revision.update { it + 1 }
    }

    /** 该阶段是否曾在运行中自动展开过。 */
    fun everLive(threadId: String, messageId: String, stageId: String): Boolean =
        everLive[key(threadId, messageId, stageId)] == true

    /** 登记运行中曾展开；已登记时不重复写入，避免无意义的重组。 */
    fun markLive(threadId: String, messageId: String, stageId: String) {
        val previous = everLive.put(key(threadId, messageId, stageId), true)
        if (previous != true) _revision.update { it + 1 }
    }

    /** 丢弃某个会话的全部阶段折叠记忆（线程被删除等清理场景可选调用）。 */
    fun clearThread(threadId: String) {
        val prefix = "$threadId\u0000"
        var changed = false
        overrides.keys.toList().filter { it.startsWith(prefix) }.forEach { if (overrides.remove(it) != null) changed = true }
        everLive.keys.toList().filter { it.startsWith(prefix) }.forEach { if (everLive.remove(it) != null) changed = true }
        if (changed) _revision.update { it + 1 }
    }
}
