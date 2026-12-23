package com.mio.state

import com.mio.core.model.AgentBackend
import com.mio.core.model.ChatThread
import com.mio.core.model.MessageRole
import com.mio.core.model.TitleKind
import com.mio.engine.runtime.LogRedactor
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val PREVIEW_LENGTH = 48
private val branchSuffix = Regex("""\(\d+\)$""")

private fun ChatThread.firstPrompt(): String = messages.firstOrNull { it.role == MessageRole.USER }
    ?.content?.let(::stripPerTurnInjection)?.trim().orEmpty()

internal fun ChatThread.promptPreview(): String? =
    firstPrompt().lineSequence().firstOrNull()?.trim()?.take(PREVIEW_LENGTH)?.takeIf { it.isNotBlank() }

/** 部分后端在整理标题前会先把输入原文当标题回传，不能算作模型标题。 */
private fun ChatThread.isPromptEcho(title: String): Boolean {
    val words = { text: String -> text.trim().replace(Regex("""\s+"""), " ") }
    val prompt = words(firstPrompt())
    val value = words(title).removeSuffix("…").removeSuffix("...").trim()
    return prompt.isNotEmpty() && (value == prompt || value.length >= 20 && prompt.startsWith(value) || title == promptPreview())
}

/** 旧记录没有来源标记时，按内容推断一次。 */
internal val ChatThread.titleState: TitleKind get() = titleKind ?: when {
    nativeTitle(title) == null -> TitleKind.PLACEHOLDER
    branchSuffix.containsMatchIn(title) -> TitleKind.BRANCH
    isPromptEcho(title) -> TitleKind.PREVIEW
    else -> TitleKind.MODEL
}

internal val ChatThread.titlePending: Boolean get() = titleState == TitleKind.PLACEHOLDER || titleState == TitleKind.PREVIEW

/** 合并后端标题：手改与分支名始终优先，原文回显只作为预览。 */
internal fun ChatThread.withHostTitle(raw: String?): ChatThread {
    val host = nativeTitle(raw) ?: return this
    val state = titleState
    if (state == TitleKind.MANUAL || state == TitleKind.BRANCH) return this
    if (isPromptEcho(host)) return if (state == TitleKind.PLACEHOLDER) withPreviewTitle() else this
    return if (host == title && titleKind == TitleKind.MODEL) this else copy(title = host, titleKind = TitleKind.MODEL)
}

internal fun ChatThread.withPreviewTitle(): ChatThread {
    if (titleState != TitleKind.PLACEHOLDER) return this
    return copy(title = promptPreview() ?: return this, titleKind = TitleKind.PREVIEW)
}

/** 只取首轮可见的问答，去掉注入内容与凭据。 */
internal fun ChatThread.titleExcerpt(): String? {
    val prompt = firstPrompt().ifBlank { return null }
    val reply = messages.firstOrNull { it.role == MessageRole.ASSISTANT && it.content.isNotBlank() && it.error == null }?.content?.trim()
        ?: return null
    return LogRedactor.redact("用户：" + prompt.take(900) + "\n助手：" + reply.take(500))
}

/**
 * 首轮结束后仍没有模型标题时，用会话自己的服务与模型补一次。
 * 同一会话只有一个在途请求，每次启动最多尝试两次；失败时保留原文预览。
 */
internal class ThreadTitles(
    private val scope: CoroutineScope,
    private val threads: ThreadRepository,
    private val enabled: () -> Boolean = { true },
    private val pause: Long = 12_000,
    private val generate: suspend (key: String, excerpt: String) -> String?,
) {
    private val active = ConcurrentHashMap.newKeySet<String>()
    private val attempts = ConcurrentHashMap<String, Int>()

    fun preview(threadId: String) {
        if (threads.thread(threadId)?.titleState == TitleKind.PLACEHOLDER) {
            threads.updateThread(threadId, persistNow = true) { it.withPreviewTitle() }
        }
    }

    fun onTurnEnd(threadId: String) {
        val thread = threads.thread(threadId) ?: return
        if (!wants(thread) || !active.add(threadId)) return
        scope.launch {
            try {
                // 先等原生标题；Codex 没有异步整理，缩短等待。
                delay(if (thread.backend == AgentBackend.CODEX) pause / 4 else pause)
                val current = threads.thread(threadId) ?: return@launch
                val key = current.remoteSessionId ?: return@launch
                val excerpt = current.titleExcerpt() ?: return@launch
                if (!wants(current)) return@launch
                attempts.merge(threadId, 1, Int::plus)
                val title = generate(key, excerpt)
                threads.updateThread(threadId, persistNow = true) {
                    if (it.remoteSessionId == key && it.titlePending) it.withHostTitle(title) else it
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: UnsupportedOperationException) {
                attempts[threadId] = MAX_ATTEMPTS
            } catch (_: Exception) {
                // 保留预览，下一轮结束后再试。
            } finally { active.remove(threadId) }
        }
    }

    private fun wants(thread: ChatThread) = enabled() && !thread.archived && !thread.isDraft && thread.titlePending &&
        !thread.remoteSessionId.isNullOrEmpty() && (attempts[thread.id] ?: 0) < MAX_ATTEMPTS

    private companion object { const val MAX_ATTEMPTS = 2 }
}
