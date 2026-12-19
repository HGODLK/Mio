package com.deskone.ui.chat

import com.deskone.core.model.ApprovalBlock
import com.deskone.core.model.ChatMessage
import com.deskone.core.model.ErrorBlock
import com.deskone.core.model.MessageContentBlock
import com.deskone.core.model.MessageRole
import com.deskone.core.model.QuestionBlock
import com.deskone.core.model.ReasoningBlock
import com.deskone.core.model.SendState
import com.deskone.core.model.TextBlock
import com.deskone.core.model.ToolCallBlock
import com.deskone.data.browser.BrowserCapture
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
    private val _userToggleRevision = MutableStateFlow(0L)

    /** 折叠状态变更计数：ChatMessageList 订阅它，在手动展开/收起或首次登记运行中展开后重建 item 列表。 */
    val revision: StateFlow<Long> = _revision.asStateFlow()

    /**
     * 用户手动展开/收起计数（只由 [setOverride] 真正改变选择时递增；自动登记 everLive、清理不递增）。
     * 列表侧据此在折叠让位动画（LazyColumn animateItem 移除/位移约 240ms）期间暂缓程序化追底，
     * 避免 scrollToItem 打断移除动画留下残影；纯折叠/展开本身不会触发追底滚动。
     */
    val userToggleRevision: StateFlow<Long> = _userToggleRevision.asStateFlow()

    private fun key(threadId: String, messageId: String, stageId: String): String =
        "$threadId\u0000$messageId\u0000$stageId"

    /** 用户手动选择：null 表示没选过，由默认规则决定。 */
    fun override(threadId: String, messageId: String, stageId: String): Boolean? =
        overrides[key(threadId, messageId, stageId)]

    fun setOverride(threadId: String, messageId: String, stageId: String, expanded: Boolean) {
        val previous = overrides.put(key(threadId, messageId, stageId), expanded)
        if (previous != expanded) {
            _revision.update { it + 1 }
            _userToggleRevision.update { it + 1 }
        }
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

/*
 * 追底触发纯逻辑：只由“真实尾部变化”驱动自动跟随，纯 item 增删（折叠/展开阶段、阶段头计数、分页条变化、
 * 交付/尾栏等结构变化）不改变追底信号、不触发程序化滚动，避免 scrollToItem 打断 LazyColumn animateItem
 * 的移除/位移动画而留下 ghost item。
 */

/** 折叠让位动画保护窗口（毫秒）：覆盖 animateItem placement 240ms 并留一帧余量。 */
internal const val FollowScrollFoldGuardMillis: Long = 320L

/** 块内容指纹：同一块流式增量（文本/思考变长、工具结果/状态变化、看图等）会改变它，用来驱动追底。 */
internal fun contentBlockFingerprint(block: MessageContentBlock): String = when (block) {
    is ReasoningBlock -> "r:${block.id}:${block.text.length}:${block.running}:${block.durationMs}"
    is TextBlock -> "t:${block.id}:${block.text.length}"
    is ToolCallBlock -> "c:${block.tool.id}:${block.tool.status}:${block.tool.result.length}:" +
        "${block.tool.argumentsJson.length}:${block.tool.durationMs}:${block.tool.imageIds.size}:${block.tool.targetPath?.length ?: 0}"
    is ApprovalBlock -> "a:${block.gate.status}"
    is QuestionBlock -> "q:${block.gate.eventId}"
    is ErrorBlock -> "e:${block.message.length}"
}

/**
 * 自动追底信号：仅在“真实尾部变化”时改变——
 * - 最后一条消息的身份 / 角色、正文与思考长度、块数量与全部块指纹（新阶段、新块、流式文本/工具结果增量）、
 *   工具结果长度、发送状态、流式 / 中断状态、错误文本长度；
 * - 消息条数（发送新消息、新助手占位、撤回/窗口变化等）；
 * - 当前会话的浏览器截图列表（数量 + 最后一张 id：新截图到达、淘汰后变化）。
 *
 * 不包含任何 item 列表形态（不分页条、不取 items 数量/末尾 key、不看折叠 override/everLive）：折叠或展开阶段导致的
 * 纯 item 增删得到完全相同的信号，`LaunchedEffect(followSignal)` 不会重启，也不会调用 scrollToBottom。
 */
internal data class ChatFollowSignal(
    val messageCount: Int,
    val lastMessageId: String?,
    val lastRole: MessageRole?,
    val lastContentLength: Int,
    val lastThinkingLength: Int,
    val lastBlockCount: Int,
    /** 末条消息全部块的指纹串（任一阶段的思考/正文/工具状态/结果/看图/参数变化都会改变它）。 */
    val blocksFingerprint: String?,
    val lastToolResultLength: Int,
    val lastSendState: SendState?,
    val lastStreaming: Boolean,
    val lastInterrupted: Boolean,
    val lastErrorLength: Int,
    val captureCount: Int,
    val lastCaptureId: String?,
)

/** 由可见消息与当前会话截图计算追底信号（纯函数；[captures] 应已按 threadId 过滤去重）。 */
internal fun chatFollowSignal(
    messages: List<ChatMessage>,
    captures: List<BrowserCapture> = emptyList(),
): ChatFollowSignal {
    val last = messages.lastOrNull()
    return ChatFollowSignal(
        messageCount = messages.size,
        lastMessageId = last?.id,
        lastRole = last?.role,
        lastContentLength = last?.content?.length ?: 0,
        lastThinkingLength = last?.thinking?.length ?: 0,
        lastBlockCount = last?.blocks?.size ?: 0,
        blocksFingerprint = last?.blocks?.takeIf { it.isNotEmpty() }
            ?.joinToString(separator = ";", transform = ::contentBlockFingerprint),
        lastToolResultLength = last?.toolCalls?.lastOrNull()?.result?.length ?: 0,
        lastSendState = last?.sendState,
        lastStreaming = last?.streaming == true,
        lastInterrupted = last?.interrupted == true,
        lastErrorLength = last?.error?.length ?: 0,
        captureCount = captures.size,
        lastCaptureId = captures.lastOrNull()?.id,
    )
}

/** LazyColumn 尾部布局快照：视口高度、底部内容内边距、最后一个可见 item 的稳定 key 与其高度。 */
internal data class TailLayoutSnapshot(
    val viewportHeight: Int,
    val afterContentPadding: Int,
    val tailKey: Any?,
    val tailSize: Int?,
)

/**
 * 尾部异步排版补追底判定（用于“视口/分栏缩放、尾条自身异步变高”等非消息信号能覆盖的情况）：
 * - 只有“同一条尾部 item”自身变高，或视口高度 / 底部内边距变化，才需要重新贴底；
 * - 尾 item 身份变化（折叠收起最后的过程项使尾 item 变化、新 item 插入/删除、滚动改变首尾可见项等结构变化）
 *   一律不在这里追底：这些由 [ChatFollowSignal] 的真实内容增长负责，避免在 animateItem 动画期间打断移除/位移；
 * - 同一条尾 item 变矮（如尾项内部的折叠/展开收起）也不触发，避免把内部折叠误当成追底需求。
 * - [previous] 为 null 表示首次基线，不触发；当前没有尾部 item 时不触发。
 */
internal fun tailCatchUpNeeded(previous: TailLayoutSnapshot?, current: TailLayoutSnapshot): Boolean {
    if (previous == null) return false
    val key = current.tailKey ?: return false
    if (key != previous.tailKey) return false
    val viewportChanged = current.viewportHeight != previous.viewportHeight ||
        current.afterContentPadding != previous.afterContentPadding
    val tailGrew = current.tailSize != null && previous.tailSize != null && current.tailSize > previous.tailSize
    return viewportChanged || tailGrew
}
