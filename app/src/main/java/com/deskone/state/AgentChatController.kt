package com.deskone.state

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.deskone.core.model.AgentBackend
import com.deskone.core.model.ChatMessage
import com.deskone.core.model.ChatThread
import com.deskone.core.model.ChatHistoryMerge
import com.deskone.core.model.ThreadTitle
import com.deskone.core.model.MessageRole
import com.deskone.core.model.SendState
import com.deskone.dsh.AgentAttachment
import com.deskone.dsh.AgentApiKeys
import com.deskone.dsh.AgentBackendAuthView
import com.deskone.dsh.AgentBackendsSnapshot
import com.deskone.dsh.AgentChannel
import com.deskone.dsh.AgentChannelPush
import com.deskone.dsh.AgentChannelTestResult
import com.deskone.dsh.AgentInstallProgress
import com.deskone.dsh.AgentInputImage
import com.deskone.dsh.AgentModelChannels
import com.deskone.dsh.AgentQuestionAnswer
import com.deskone.dsh.AgentSessionCapabilities
import com.deskone.dsh.AgentTranscript
import com.deskone.dsh.AgentTurnTarget
import com.deskone.dsh.DshClient
import com.deskone.dsh.DshRemoteException
import com.deskone.engine.EngineHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * agent-host 的统一会话与设置控制器：对话只走这一条通道，不再有 DSH 引擎会话。
 * 会话属于 Host：断线只重新 attach；输入结果未知时保持“未知”，绝不自动重发。
 */
class AgentChatController internal constructor(
    private val scope: CoroutineScope,
    private val threads: ThreadRepository,
    private val engineHost: EngineHost,
    private val choices: SessionChoices,
    private val sentImages: SentImages,
) {
    private class Runtime(val key: String, val backendId: String) {
        var capabilities = AgentSessionCapabilities()
        var turn: AgentTurnTarget? = null
        var lastClientMessageId: String? = null
        var lastOutcome: String? = null
        var closedReason: String? = null
    }

    private val _activeThreadId = MutableStateFlow<String?>(null)
    val activeThreadId: StateFlow<String?> = _activeThreadId.asStateFlow()

    /** 每个会话独立的运行状态，发送、等待工具与停止不再共用一个 activeThreadId。 */
    private val _runningThreads = MutableStateFlow<Set<String>>(emptySet())
    val runningThreads: StateFlow<Set<String>> = _runningThreads.asStateFlow()

    private val _snapshot = MutableStateFlow(AgentBackendsSnapshot())
    val snapshot: StateFlow<AgentBackendsSnapshot> = _snapshot.asStateFlow()

    private val _installProgress = MutableStateFlow<Map<String, AgentInstallProgress>>(emptyMap())
    val installProgress: StateFlow<Map<String, AgentInstallProgress>> = _installProgress.asStateFlow()

    private val _busy = MutableStateFlow<Set<String>>(emptySet())
    val busy: StateFlow<Set<String>> = _busy.asStateFlow()

    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice.asStateFlow()

    private val _authView = MutableStateFlow<AgentBackendAuthView?>(null)
    val authView: StateFlow<AgentBackendAuthView?> = _authView.asStateFlow()

    private val _apiKeys = MutableStateFlow<Map<String, AgentApiKeys>>(emptyMap())
    val apiKeys: StateFlow<Map<String, AgentApiKeys>> = _apiKeys.asStateFlow()

    private val _channels = MutableStateFlow(AgentModelChannels())
    val channels: StateFlow<AgentModelChannels> = _channels.asStateFlow()

    private val _channelTest = MutableStateFlow<AgentChannelTestResult?>(null)
    val channelTest: StateFlow<AgentChannelTestResult?> = _channelTest.asStateFlow()

    private val _threadCapabilities = MutableStateFlow<Map<String, AgentSessionCapabilities>>(emptyMap())
    val threadCapabilities: StateFlow<Map<String, AgentSessionCapabilities>> = _threadCapabilities.asStateFlow()

    private var channel: AgentChannel? = null
    private var channelJob: Job? = null
    private var loginPollJob: Job? = null
    private var activeUrl: String? = null
    private var activeToken: String? = null
    private var started = false
    private val transcripts = ConcurrentHashMap<String, AgentTranscript>()
    private val opening = Mutex()
    private val runtimes = ConcurrentHashMap<String, Runtime>()
    private val keyToThread = ConcurrentHashMap<String, String>()
    /** 工具结束或回合变化后通知工作区、Office 与 Git 同步；主线程之外由消费者自行调度。 */
    var onWorkspaceChanged: ((String) -> Unit)? = null
    var reportAction: (String) -> Unit = {}
    private val pendingReplies = mutableSetOf<Pair<String, String>>()

    fun initialize() {
        if (started) return
        started = true
        scope.launch {
            engineHost.status.collect { status ->
                if (status.ready) bindClient(status.baseUrl, status.token) else unbindClient()
            }
        }
    }

    private suspend fun bindClient(baseUrl: String?, token: String?) {
        if (baseUrl.isNullOrBlank() || token.isNullOrBlank()) { unbindClient(); return }
        if (channel != null && activeUrl == baseUrl && activeToken == token) return
        unbindClient()
        activeUrl = baseUrl
        activeToken = token
        val opened = AgentChannel(DshClient.create(baseUrl, token, scope = scope), scope)
        channel = opened
        channelJob = scope.launch { opened.pushes.collect { push -> onPush(push) } }
        runCatching { opened.list() }.onSuccess { snapshot ->
            _snapshot.value = snapshot
            threads.mergeAgentSessions(snapshot.live)
            // 恢复主机上仍在运行的会话，只订阅，不重发输入。
            snapshot.live.filter { it.running || it.turn != null }.forEach { live ->
                val thread = threads.threads.value.firstOrNull { it.remoteSessionId == live.key } ?: return@forEach
                opening.withLock {
                    if (channel !== opened || runtimes.containsKey(thread.id)) return@withLock
                    runCatching { opened.attach(live.key) }.onSuccess { attachment ->
                        if (channel === opened) register(thread, attachment)
                    }.onFailure { _notice.value = "未能恢复运行中的会话：${thread.title}" }
                }
            }
        }.onFailure { _notice.value = "读取 Agent 列表失败：${it.message ?: "未知错误"}" }
    }

    private fun unbindClient() {
        channelJob?.cancel(); channelJob = null
        channel?.let { runCatching { it.dispose() } }
        channel = null
        activeUrl = null; activeToken = null
        runtimes.clear(); keyToThread.clear(); transcripts.clear()
        _threadCapabilities.value = emptyMap()
        _runningThreads.value = emptySet()
    }

    /** ProviderController 等同一通道的使用者复用这一个带鉴权的 WebSocket。 */
    internal fun channelOrNull(): AgentChannel? = channel?.takeIf { !it.isClosed() }

    private fun ensureChannel(): AgentChannel? {
        channel?.takeIf { !it.isClosed() }?.let { return it }
        val status = engineHost.status.value
        val base = status.baseUrl
        val token = status.token
        if (!status.ready || base.isNullOrBlank() || token.isNullOrBlank()) return null
        val opened = AgentChannel(DshClient.create(base, token, scope = scope), scope)
        channel = opened
        activeUrl = base; activeToken = token
        channelJob?.cancel()
        channelJob = scope.launch { opened.pushes.collect { push -> onPush(push) } }
        return opened
    }

    private fun unavailableMessage(): String {
        val status = engineHost.status.value
        return "运行时没起来：" + (status.error ?: status.failureReason ?: "Agent 主机尚未就绪")
    }

    // ── 通道推送 ─────────────────────────────────────────────────────────────

    private suspend fun onPush(push: AgentChannelPush) {
        when (push) {
            is AgentChannelPush.Events -> {
                val threadId = keyToThread[push.key] ?: return
                val transcript = transcripts.getOrPut(threadId) { AgentTranscript() }
                transcript.apply(push.events)
                runtimes[threadId]?.turn = push.turn
                updateThread(threadId, transcript)
                val pendingLocal = threads.thread(threadId)?.messages?.any {
                    it.role == MessageRole.USER && (it.sendState == SendState.SENDING || it.sendState == SendState.ACCEPTED)
                } == true
                val nowRunning = push.turn != null || transcript.running || pendingLocal
                setThreadRunning(threadId, nowRunning)
                if (!nowRunning && _activeThreadId.value == threadId) _activeThreadId.value = null
                if (push.events.any { it.optString("type") in setOf("tool.result", "turn.end") }) {
                    threads.thread(threadId)?.let { onWorkspaceChanged?.invoke(it.projectId) }
                }
            }
            is AgentChannelPush.Closed -> {
                val threadId = keyToThread.remove(push.key) ?: return
                runtimes.remove(threadId)?.closedReason = push.reason
                setThreadRunning(threadId, false)
                val transcript = transcripts.getOrPut(threadId) { AgentTranscript() }
                transcript.applyEvent(JSONObject().put("type", "notice").put("level", "info").put("text", closedText(push.reason)))
                updateThread(threadId, transcript)
                if (_activeThreadId.value == threadId) _activeThreadId.value = null
            }
            is AgentChannelPush.InstallProgress -> {
                val progress = push.progress
                if (progress.backend.isNotEmpty()) _installProgress.update { it + (progress.backend to progress) }
            }
            AgentChannelPush.Down -> onChannelDown()
        }
    }

    private fun closedText(reason: String): String = when (reason) {
        "ended" -> "会话已结束"
        "closed" -> "会话已关闭"
        else -> "会话已结束（$reason）"
    }

    /** 通道断开：会话仍活在同一台 Host 上，重新 attach 拿回快照；不重发任何输入。 */
    private fun onChannelDown() {
        _notice.value = "Agent 通道已断开，正在重新连接…"
        val keys = runtimes.mapValues { it.value.key }
        scope.launch {
            delay(800)
            val opened = ensureChannel() ?: return@launch
            keys.forEach { (threadId, key) ->
                if (key.isEmpty()) return@forEach
                runCatching { opened.attach(key) }.onSuccess { attachment ->
                    val transcript = transcripts.getOrPut(threadId) { AgentTranscript() }
                    transcript.reset(attachment.events)
                    runtimes[threadId]?.let {
                        it.capabilities = attachment.capabilities
                        it.turn = attachment.session.turn
                        it.closedReason = null
                    }
                    publishCapabilities(threadId, attachment.capabilities)
                    updateThread(threadId, transcript)
                }.onFailure { error -> _notice.value = "重新接上会话失败：${error.message ?: "未知错误"}" }
            }
        }
    }

    private fun updateThread(threadId: String, transcript: AgentTranscript) {
        val thread = threads.thread(threadId) ?: return
        val prefix = thread.editContext
        val incoming = transcript.messages()
        val messages = mergeLocalMessages(thread.messages, if (prefix == null) incoming else incoming.map {
            if (it.role == MessageRole.USER && it.content.startsWith(prefix)) it.copy(content = it.content.removePrefix(prefix)) else it
        })
        val hostTitle = transcript.title?.takeIf { it.isNotBlank() }
        val firstUser = messages.firstOrNull { it.role == MessageRole.USER && it.content.isNotBlank() }?.content
        val derived = if (ThreadTitle.isDefault(thread.title)) firstUser?.let { ThreadTitle.fromUserMessage(it) } else null
        val title = hostTitle ?: derived ?: thread.title
        threads.updateThread(threadId) { current ->
            current.copy(messages = messages, title = title, updatedAt = System.currentTimeMillis())
        }
    }

    private fun mergeLocalMessages(existing: List<ChatMessage>, incoming: List<ChatMessage>): List<ChatMessage> =
        ChatHistoryMerge.merge(existing, incoming)

    private fun setThreadRunning(threadId: String, running: Boolean) {
        _runningThreads.update { current -> if (running) current + threadId else current - threadId }
    }

    private fun updateUserMessage(threadId: String, messageId: String, transform: (ChatMessage) -> ChatMessage): Boolean {
        val message = threads.thread(threadId)?.messages?.firstOrNull { it.id == messageId && it.role == MessageRole.USER } ?: return false
        threads.updateMessage(threadId, messageId) { current -> if (current.role == MessageRole.USER) transform(current) else current }
        return true
    }

    private fun failUserMessage(threadId: String, messageId: String, reason: String) {
        updateUserMessage(threadId, messageId) { it.copy(sendState = SendState.FAILED, error = reason) }
        setThreadRunning(threadId, false)
        if (_activeThreadId.value == threadId) _activeThreadId.value = null
    }

    private fun unknownUserMessage(threadId: String, messageId: String, reason: String) {
        updateUserMessage(threadId, messageId) { it.copy(sendState = SendState.UNKNOWN, error = reason) }
        setThreadRunning(threadId, false)
        if (_activeThreadId.value == threadId) _activeThreadId.value = null
    }

    private fun failThread(threadId: String, message: String) {
        if (_activeThreadId.value == threadId) _activeThreadId.value = null
        threads.appendMessage(
            threadId,
            ChatMessage(id = "agent-error-${System.nanoTime()}", role = MessageRole.ASSISTANT, error = message),
            persistNow = true,
        )
    }

    private fun providerOf(thread: ChatThread) = modelProfiles().firstOrNull {
        it.available && thread.backend.wire in it.bindings && !it.pending
    }

    internal fun prepareDraft(thread: ChatThread, provider: ProviderRecord?) {
        if (!thread.isDraft || threads.thread(thread.id)?.isDraft != true) return
        val preview = choices.drafts.preview(thread, provider, choices)
        _threadCapabilities.update { current ->
            current.filterKeys { !it.startsWith("draft-") || threads.thread(it) != null } + (thread.id to preview)
        }
    }

    private fun publishCapabilities(threadId: String, capabilities: AgentSessionCapabilities) {
        threads.thread(threadId)?.let { choices.drafts.store(it, providerOf(it), capabilities) }
        _threadCapabilities.update { it + (threadId to capabilities) }
    }

    // ── 对话 ─────────────────────────────────────────────────────────────────

    // 只在内存保留最近一次未确认的图片，避免重试时悄悄变成纯文本。
    private var retryImages: Pair<String, List<AgentInputImage>>? = null

    fun send(threadId: String, rawText: String, images: List<AgentInputImage> = emptyList(), replaceMessageId: String? = null): Boolean {
        if (rawText.isBlank() && images.isEmpty()) return false
        val thread = threads.thread(threadId) ?: return false
        if (thread.backend == AgentBackend.NONE) {
            _notice.value = "先到 设置 → 模型与 Agent 选择并下载一个 Agent"
            return false
        }
        val capabilities = _threadCapabilities.value[threadId]
        if (!thread.isDraft && images.isNotEmpty() && capabilities != null && capabilities.images == null) {
            _notice.value = "当前会话未开放图片输入，请确认模型支持图片后新建对话"
            return false
        }
        // 连续点击、请求还没被主机受理时直接挡住，避免同一输入提交两次。
        if (threadId in _runningThreads.value || threadId in sessionActions) return false
        if (replaceMessageId != null) threads.removeMessage(threadId, replaceMessageId)
        val clientMessageId = UUID.randomUUID().toString()
        val text = rawText.ifBlank { "请查看并描述所附图片。" }
        val prefix = if (thread.messages.none { it.role == MessageRole.USER && it.id != replaceMessageId }) thread.editContext.orEmpty() else ""
        val optimistic = ChatMessage(
            id = "u:$clientMessageId",
            role = MessageRole.USER,
            content = text,
            createdAt = System.currentTimeMillis(),
            clientMessageId = clientMessageId,
            imageIds = sentImages.stage(images),
            sendState = SendState.SENDING,
        )
        if (images.isNotEmpty()) retryImages = optimistic.id to images
        _activeThreadId.value = threadId
        setThreadRunning(threadId, true)
        threads.appendMessage(threadId, optimistic)
        if (images.isNotEmpty()) scope.launch {
            runCatching { sentImages.persist(optimistic.imageIds) }.onFailure { _notice.value = "图片未能保存到本地历史" }
        }
        scope.launch {
            val opened = ensureChannel()
            if (opened == null) {
                failUserMessage(threadId, optimistic.id, unavailableMessage())
                return@launch
            }
            val runtime = openOrAttach(opened, thread)
            if (runtime == null) {
                failUserMessage(threadId, optimistic.id, "无法打开 Agent 会话，输入已保留，可稍后重试")
                return@launch
            }
            runtime.lastClientMessageId = clientMessageId
            try {
                // 编辑分支只在首次提交时附加上下文，界面单独显示本条提示词。
                val receipt = opened.submit(runtime.key, prefix + text, clientMessageId, images = images)
                if (receipt.accepted) {
                    if (retryImages?.first == optimistic.id) retryImages = null
                    runtime.lastOutcome = "accepted"
                    updateUserMessage(threadId, optimistic.id) {
                        if (it.sendState == SendState.SENDING) it.copy(sendState = SendState.ACCEPTED) else it
                    }
                } else {
                    runtime.lastOutcome = if (receipt.dropped) "dropped" else "refused"
                    failUserMessage(threadId, optimistic.id, "后端未受理：${receipt.reason ?: "原因未知"}")
                }
            } catch (error: DshRemoteException) {
                runtime.lastOutcome = "refused"
                failUserMessage(threadId, optimistic.id, "后端未受理：${error.message ?: error.code}")
            } catch (error: Throwable) {
                runtime.lastOutcome = "unknown"
                unknownUserMessage(threadId, optimistic.id, "发送结果未知，不会自动重发：${error.message ?: error.javaClass.simpleName}")
            }
        }
        return true
    }

    /** 失败或结果未知的用户消息由用户明确触发重试；新提交使用新的 clientMessageId。 */
    fun retrySend(threadId: String, messageId: String, images: List<AgentInputImage> = emptyList()): Boolean {
        val message = threads.thread(threadId)?.messages?.firstOrNull { it.id == messageId && it.role == MessageRole.USER } ?: return false
        if (message.sendState == SendState.SENT || message.sendState == SendState.SENDING || message.sendState == SendState.ACCEPTED) return false
        val attachments = images.ifEmpty { retryImages?.takeIf { it.first == messageId }?.second.orEmpty() }
        if (attachments.isEmpty() && message.imageIds.isNotEmpty()) {
            scope.launch {
                val restored = message.imageIds.mapNotNull { id ->
                    val bytes = sentImages.read(id) ?: return@mapNotNull null
                    AgentInputImage("image/jpeg", android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP))
                }
                if (restored.size != message.imageIds.size) _notice.value = "附件已不可用，请重新选择图片"
                else if (threads.thread(threadId)?.messages?.any { it.id == messageId } == true)
                    send(threadId, message.content, restored, replaceMessageId = messageId)
            }
            return true
        }
        return send(threadId, message.content, attachments, replaceMessageId = messageId)
    }

    internal var modelProfiles: () -> List<ProviderRecord> = { emptyList() }

    private suspend fun openOrAttach(opened: AgentChannel, thread: ChatThread, preparing: Boolean = false): Runtime? = opening.withLock {
        runtimes[thread.id]?.let { return@withLock it }
        if (thread.backend == AgentBackend.DSH) runCatching { choices.exportProfiles(modelProfiles()) }
            .onFailure { _notice.value = "模型能力同步失败：" + it.message }
        suspend fun open() = thread.remoteSessionId?.takeIf { it.isNotEmpty() }
            ?.let { key -> attachOrResume(opened, thread, key) }
            ?: opened.create(thread.backend.wire, threads.project(thread.projectId)?.guestPath)
        try {
            val attachment = try {
                open()
            } catch (error: DshRemoteException) {
                if (error.code != "agent-backends/too-many-sessions") throw error
                // 仅释放本客户端空闲订阅，由主机决定能否回收，绝不关闭正在执行的会话。
                val idle = opened.list().live.filter { it.status == "idle" && it.turn == null }
                    .sortedBy { it.lastActive }.firstOrNull { session ->
                        val id = keyToThread[session.key]
                        id != null && id != thread.id && id != _activeThreadId.value &&
                            runtimes[id]?.key == session.key && runtimes[id]?.turn == null
                    } ?: throw error
                opened.detach(idle.key)
                keyToThread.remove(idle.key)?.let { runtimes.remove(it) }
                open()
            }
            val current = threads.thread(thread.id)
            if (current?.projectId != thread.projectId || current.backend != thread.backend) {
                opened.detach(attachment.session.key)
                return@withLock null
            }
            val runtime = register(thread, attachment)
            if (runtime.turn == null) {
                if (thread.remoteSessionId == null && thread.messages.isEmpty()) {
                    val model = choices.default(thread, "model")
                    val mode = choices.default(thread, "mode")
                    if (model != null && model != runtime.capabilities.model &&
                        runtime.capabilities.models.any { it.id == model }) runCatching {
                        opened.setModel(runtime.key, model)
                        runtime.capabilities = opened.capabilities(runtime.key)
                    }.onFailure { _notice.value = "未能恢复模型，沿用平台当前设置" }
                    if (mode != null && mode != runtime.capabilities.mode &&
                        runtime.capabilities.platformModes().any { it.id == mode }) runCatching {
                        opened.setMode(runtime.key, mode)
                        runtime.capabilities = opened.capabilities(runtime.key)
                    }.onFailure { _notice.value = "未能恢复权限，沿用平台当前设置" }
                    publishCapabilities(thread.id, runtime.capabilities)
                }
                restoreEffort(opened, thread, runtime)
            }
            runtime
        } catch (error: Throwable) {
            val reason = if (error is DshRemoteException && error.code == "agent-backends/too-many-sessions")
                "会话名额已满，请等待运行中的任务结束后重试" else error.message ?: "未知错误"
            if (preparing) _notice.value = "会话选项暂不可用：$reason"
            else failThread(thread.id, "打开 Agent 会话失败：$reason")
            null
        }
    }

    private suspend fun attachOrResume(opened: AgentChannel, thread: ChatThread, key: String): AgentAttachment {
        return try {
            opened.attach(key)
        } catch (error: Throwable) {
            val sessionId = key.substringAfter('/', "")
            if (sessionId.isEmpty()) throw error
            opened.resume(key.substringBefore('/'), sessionId, threads.project(thread.projectId)?.guestPath)
        }
    }

    private fun register(thread: ChatThread, attachment: AgentAttachment): Runtime {
        val key = attachment.session.key.ifEmpty { thread.remoteSessionId.orEmpty() }
        val runtime = Runtime(key, key.substringBefore('/'))
        runtime.capabilities = attachment.capabilities
        runtime.turn = attachment.session.turn
        runtimes[thread.id] = runtime
        if (key.isNotEmpty()) keyToThread[key] = thread.id
        val transcript = transcripts.getOrPut(thread.id) { AgentTranscript() }
        transcript.reset(attachment.events)
        setThreadRunning(thread.id, attachment.session.turn != null || transcript.running)
        publishCapabilities(thread.id, attachment.capabilities)
        threads.updateThread(thread.id, persistNow = true) { current ->
            current.copy(
                remoteSessionId = key.ifEmpty { current.remoteSessionId },
                title = transcript.title?.takeIf { it.isNotBlank() } ?: current.title,
                contextTrayVisible = false,
            )
        }
        updateThread(thread.id, transcript)
        return runtime
    }

    private val sessionActions = ConcurrentHashMap.newKeySet<String>()

    internal fun sessionAction(threadId: String, fork: Boolean, report: (String) -> Unit) {
        val source = threads.thread(threadId) ?: return
        if (source.remoteSessionId.isNullOrEmpty()) return report("会话尚未连接")
        if (threadId in runningThreads.value) return report("请等待当前回合结束")
        val opened = ensureChannel() ?: return report(unavailableMessage())
        if (!sessionActions.add(threadId)) return report("正在处理该会话")
        scope.launch {
            try {
                val runtime = openOrAttach(opened, source) ?: return@launch report("会话未连接")
                if (threadId in runningThreads.value) return@launch report("请等待当前回合结束")
                if (fork) {
                    if (!runtime.capabilities.fork) return@launch report("该 Agent 不支持原生分叉，可用消息下方的正文分叉")
                    val branch = threads.addBranch(source, opened.fork(runtime.key))
                    if (openOrAttach(opened, branch) == null) report("分叉已保存，尚未连接")
                    else report("已创建原生分叉，与原会话共用工作区文件")
                } else {
                    if (!runtime.capabilities.compact) return@launch report("该 Agent 不支持压缩上下文")
                    opened.compact(runtime.key)
                    report("已请求压缩上下文")
                }
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                report("会话操作未确认，请检查主机连接和会话列表")
            } finally {
                sessionActions.remove(threadId)
            }
        }
    }

    fun stop(threadId: String? = _activeThreadId.value) {
        val targetThread = threadId ?: return
        val runtime = runtimes[targetThread] ?: return
        scope.launch {
            val opened = ensureChannel() ?: return@launch
            runCatching { opened.cancel(runtime.key, runtime.turn) }.onFailure { error ->
                _notice.value = "停止结果不确定：${error.message ?: error.javaClass.simpleName}"
            }
        }
    }

    fun approveGate(threadId: String, gateId: String) = respondPermission(threadId, gateId, "allow-once")
    fun denyGate(threadId: String, gateId: String) = respondPermission(threadId, gateId, "reject")

    private fun respondPermission(threadId: String, requestId: String, decision: String) {
        submitReply(threadId, requestId, true) { opened, key ->
            val outcome = opened.permission(key, requestId, decision)
                ?: if (decision == "reject") "rejected" else "allowed"
            JSONObject().put("type", "permission.settled").put("requestId", requestId).put("outcome", outcome)
        }
    }

    private fun submitReply(
        threadId: String, requestId: String, permission: Boolean,
        submit: suspend (AgentChannel, String) -> JSONObject,
    ) {
        val runtime = runtimes[threadId] ?: return reportAction("会话未连接，请恢复连接后重试")
        val transcript = transcripts[threadId] ?: return
        val valid = if (permission) transcript.pendingApprovals.any { it.eventId == requestId }
            else transcript.pendingQuestions.any { it.eventId == requestId }
        if (!valid) return reportAction("这条请求已结束")
        val opened = channelOrNull() ?: return reportAction(unavailableMessage())
        val id = threadId to requestId
        if (!pendingReplies.add(id)) return
        scope.launch {
            try {
                val settled = submit(opened, runtime.key)
                if (channel === opened && runtimes[threadId] === runtime && transcripts[threadId] === transcript) {
                    transcript.applyEvent(settled)
                    updateThread(threadId, transcript)
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                reportAction("未收到主机确认，请核对会话状态")
            } finally {
                pendingReplies.remove(id)
            }
        }
    }

    fun answerQuestion(threadId: String, eventId: String, selected: List<String>, custom: String?) {
        val answer = AgentQuestionAnswer(selected = selected, custom = custom?.trim()?.takeIf { it.isNotEmpty() })
        answerQuestionInternal(threadId, eventId, listOf(answer))
    }

    fun rejectQuestion(threadId: String, eventId: String) = answerQuestionInternal(threadId, eventId, null)

    private fun answerQuestionInternal(threadId: String, eventId: String, answers: List<AgentQuestionAnswer>?) {
        submitReply(threadId, eventId, false) { opened, key ->
            opened.question(key, eventId, answers)
            JSONObject().put("type", "question.settled").put("requestId", eventId)
        }
    }

    fun renameThread(threadId: String, title: String) {
        val next = title.trim()
        if (next.isEmpty()) return
        threads.renameThread(threadId, next)
        val runtime = runtimes[threadId] ?: return
        scope.launch {
            val opened = ensureChannel() ?: return@launch
            runCatching { opened.rename(runtime.key, next) }.onFailure { error -> _notice.value = "改名失败：${error.message}" }
        }
    }

    fun archiveThread(threadId: String) {
        val runtime = runtimes.remove(threadId)
        val transcript = transcripts.remove(threadId)
        runtime?.let { keyToThread.remove(it.key) }
        _threadCapabilities.update { it - threadId }
        if (_activeThreadId.value == threadId) _activeThreadId.value = null
        if (runtime != null) scope.launch {
            runCatching { ensureChannel()?.close(runtime.key) }.onFailure { error -> _notice.value = "关闭会话失败：${error.message}" }
        }
        threads.archiveThread(threadId)
    }

    // ── 会话选项：权限模式、模型、思考强度全部来自 capabilities ─────────────────

    private suspend fun restoreEffort(opened: AgentChannel, thread: ChatThread, runtime: Runtime) {
        val level = choices.preferred(thread, runtime.capabilities) ?: return
        if (runtime.capabilities.effort == level) return
        runCatching {
            opened.setEffort(runtime.key, level)
            runtime.capabilities = opened.capabilities(runtime.key)
            publishCapabilities(thread.id, runtime.capabilities)
        }.onFailure { _notice.value = "未能恢复思考强度，沿用平台当前设置" }
    }

    fun setMode(threadId: String, mode: String) {
        val draft = threads.thread(threadId)
        if (draft?.isDraft == true) {
            choices.saveDefault(draft,"mode",mode)
            prepareDraft(draft, providerOf(draft))
            return
        }
        val runtime = runtimes[threadId] ?: return
        scope.launch {
            val opened = ensureChannel() ?: return@launch
            if (runtime.capabilities.platformModes().none { it.id == mode }) return@launch
            runCatching { opened.setMode(runtime.key, mode) }
                .onSuccess { (actual, synthetic) ->
                    runtime.capabilities = runtime.capabilities.copy(mode = actual, syntheticBypass = synthetic)
                    if (!synthetic && actual == mode) threads.thread(threadId)?.let { choices.saveDefault(it, "mode", mode) }
                    if (synthetic) _notice.value = "当前由主机代为确认权限"
                    publishCapabilities(threadId, runtime.capabilities)
                }
                .onFailure { _notice.value = "切换权限模式失败：${it.message}" }
        }
    }

    fun setEffort(threadId: String, effort: String, report: (String) -> Unit) {
        val thread = threads.thread(threadId) ?: return
        if (thread.isDraft) {
            val preview = _threadCapabilities.value[threadId] ?: return
            choices.remember(thread, preview.copy(effort = effort))
            prepareDraft(thread,providerOf(thread))
            return
        }
        scope.launch {
            val opened = ensureChannel() ?: return@launch report(unavailableMessage())
            val runtime = runtimes[threadId] ?: openOrAttach(opened, thread) ?: return@launch report("无法打开 Agent 会话")
            runCatching {
                val fresh = opened.capabilities(runtime.key)
                runtime.capabilities = fresh
                publishCapabilities(threadId, fresh)
                if (fresh.validEffort(effort) == null) return@launch report("当前模型不支持该档位，选项已刷新")
                opened.setEffort(runtime.key, effort)
                val confirmed = opened.capabilities(runtime.key)
                runtime.capabilities = confirmed
                publishCapabilities(threadId, confirmed)
                if (confirmed.effort == effort) choices.remember(thread, confirmed)
                else report("平台未确认该档位，已显示实际设置")
            }.onFailure { report("平台未接受此档位，已保留原设置") }
        }
    }

    suspend fun viewedImage(threadId: String, id: String): ByteArray? {
        if (id.startsWith("local-")) return sentImages.read(id)
        val key = threads.thread(threadId)?.remoteSessionId ?: return null
        return runCatching { channel?.viewedImage(key, id) }.getOrNull()
    }

    fun loadModels(threadId: String, report: (String) -> Unit) {
        val thread = threads.thread(threadId) ?: return
        if (thread.isDraft) {
            prepareDraft(thread, providerOf(thread))
            return report("发送首条消息后获取平台会话选项")
        }
        scope.launch {
            val opened = ensureChannel() ?: return@launch report(unavailableMessage())
            val runtime = openOrAttach(opened, thread, preparing = true) ?: return@launch report("无法加载可用模型")
            val caps = runCatching { opened.capabilities(runtime.key) }.getOrNull() ?: runtime.capabilities
            runtime.capabilities = caps
            publishCapabilities(threadId, caps)
            report("会话选项已更新")
        }
    }

    internal fun switchProvider(thread: ChatThread, provider: String, model: String, onDraft: (String) -> Unit, report: (String) -> Unit) {
        if (_runningThreads.value.isNotEmpty()) return report("请等待运行中的任务结束后再切换服务商")
        scope.launch {
            val opened = ensureChannel() ?: return@launch report(unavailableMessage())
            runCatching {
                opened.channelUse(provider, thread.backend.wire, true)
                _channels.value = opened.channels()
                refreshBackends()
                choices.saveDefault(thread, "model", model)
                val target = if (thread.messages.isEmpty()) {
                    runtimes.remove(thread.id)?.let { runtime ->
                        keyToThread.remove(runtime.key)
                        opened.detach(runtime.key)
                    }
                    _threadCapabilities.update { it - thread.id }
                    threads.updateThread(thread.id) { it.copy(remoteSessionId = null) }
                    threads.thread(thread.id) ?: return@launch
                } else threads.newInProject(thread.projectId, thread.backend).also { onDraft(it.id) }
                if (target.isDraft) {
                    prepareDraft(target, modelProfiles().firstOrNull { it.id == provider })
                    return@launch
                }
                val runtime = openOrAttach(opened, target) ?: return@launch
                if (runtime.capabilities.model != model) setModel(target.id, model, report)
            }.onFailure { report("切换服务商失败：" + it.message) }
        }
    }

    fun setModel(threadId: String, model: String, report: (String) -> Unit) {
        val thread = threads.thread(threadId) ?: return
        if (thread.isDraft) {
            choices.saveDefault(thread, "model", model)
            prepareDraft(thread, providerOf(thread))
            return
        }
        scope.launch {
            val opened = ensureChannel() ?: return@launch report(unavailableMessage())
            val runtime = runtimes[threadId] ?: openOrAttach(opened, thread) ?: return@launch report("无法打开 Agent 会话")
            runCatching { opened.setModel(runtime.key, model) }
                .onSuccess { switched ->
                    val caps = runCatching { opened.capabilities(runtime.key) }.getOrNull()
                    val confirmed = caps ?: if (switched) runtime.capabilities.copy(model = model) else runtime.capabilities
                    runtime.capabilities = confirmed
                    publishCapabilities(threadId, confirmed)
                    if (confirmed.model == model) {
                        choices.saveDefault(thread, "model", model)
                        restoreEffort(opened, thread, runtime)
                    }
                    if (confirmed.model != model) report("Agent 未切换到 $model，可在服务商中设为默认后新建会话")
                }
                .onFailure { report("切换模型失败：${it.message}") }
        }
    }

    // ── 后端检测、安装与登录 ─────────────────────────────────────────────────

    fun refreshBackends(refresh: Boolean = false) {
        scope.launch {
            val opened = ensureChannel()
            if (opened == null) { _notice.value = unavailableMessage(); return@launch }
            runCatching { opened.list(refresh = refresh) }
                .onSuccess { snapshot -> _snapshot.value = snapshot; threads.mergeAgentSessions(snapshot.live) }
                .onFailure { _notice.value = "读取 Agent 列表失败：${it.message ?: "未知错误"}" }
        }
    }

    fun installBackend(backend: String) {
        scope.launch {
            val opened = ensureChannel()
            if (opened == null) { _notice.value = unavailableMessage(); return@launch }
            _busy.update { it + backend }
            _installProgress.update { it + (backend to AgentInstallProgress(backend = backend, stage = "starting")) }
            runCatching { opened.install(backend) }
                .onSuccess { result ->
                    _notice.value = if (result.ok) "$backend 安装完成" else "安装失败：${result.tail.lastOrNull() ?: "未知原因"}"
                    runCatching { opened.list(refresh = true) }.onSuccess { _snapshot.value = it }
                }
                .onFailure { _notice.value = "安装失败：${it.message ?: "未知错误"}" }
                .also {
                    _installProgress.update { it - backend }
                    _busy.update { it - backend }
                }
        }
    }

    private var launchedLogin: String? = null

    fun claimLoginLink(view: AgentBackendAuthView): Boolean {
        val key = view.url?.takeIf { it.isNotBlank() } ?: return false
        if (launchedLogin == key) return false
        launchedLogin = key
        return true
    }

    /** 手动登录：Codex 轮询设备码；Claude Code / agy 等待链接后把弹窗切到粘贴码输入。 */
    fun loginBackend(backend: String, force: Boolean = false) {
        if (backend == AgentBackend.DSH.wire) {
            _notice.value = "主机不提供 DSH 账号登录，请到服务商管理绑定 API Key"
            return
        }
        launchedLogin = null
        loginPollJob?.cancel()
        scope.launch {
            val opened = ensureChannel()
            if (opened == null) { _notice.value = unavailableMessage(); return@launch }
            _busy.update { it + backend }
            _authView.value = AgentBackendAuthView(backend = backend, state = "starting", message = "正在启动登录…")
            try {
                val pending = runCatching { opened.authStatus(backend) }.getOrNull()
                val view = pending?.takeIf { it.loginId != null && !isTerminal(it.state) }
                    ?: opened.loginBackend(backend, force = force)
                if (_authView.value?.backend == backend) _authView.value = view
                if (view.loginId != null && !isTerminal(view.state) && view.error.isNullOrBlank()) {
                    pollBackendLogin(opened, backend, view.loginId)
                } else if (isTerminal(view.state) || !view.error.isNullOrBlank()) {
                    finishLogin(view)
                }
            } catch (error: Throwable) {
                _authView.update { current ->
                    (current ?: AgentBackendAuthView(backend = backend)).copy(state = "failed", error = error.message ?: "登录失败")
                }
            } finally { _busy.update { it - backend } }
        }
    }

    private suspend fun pollBackendLogin(opened: AgentChannel, backend: String, loginId: String) {
        loginPollJob?.cancel()
        loginPollJob = scope.launch {
            while (true) {
                delay(1000)
                val view = runCatching { opened.authStatus(backend, loginId) }.getOrElse { error ->
                    if (error is kotlinx.coroutines.CancellationException) throw error
                    _authView.update { if (it?.loginId == loginId) it.copy(error = error.message ?: "查询登录状态失败") else it }
                    return@launch
                }
                val prior = _authView.value?.takeIf { it.loginId == loginId && it.backend == backend } ?: return@launch
                _authView.value = view.copy(loginId = loginId, url = view.url ?: prior.url, code = view.code ?: prior.code)
                if (isTerminal(view.state) || view.error != null) { finishLogin(view); return@launch }
            }
        }
    }

    private fun isTerminal(state: String?): Boolean = state in setOf("completed", "failed", "timed-out", "cancelled", "error")

    private fun finishLogin(view: AgentBackendAuthView) {
        if (!view.error.isNullOrBlank()) _notice.value = "登录失败：${view.tail.lastOrNull() ?: view.error}"
        if (view.state == "completed") {
            _notice.value = "登录成功"
            _authView.value = view.copy(message = "登录成功")
        }
        refreshBackends(refresh = true)
    }

    /** 登录弹窗关闭：清掉界面状态，未完成的登录交给主机自行超时；用户可显式取消。 */
    fun dismissAuth() {
        loginPollJob?.cancel(); loginPollJob = null
        _authView.value = null
    }

    fun cancelLogin(backend: String, loginId: String) {
        loginPollJob?.cancel()
        scope.launch {
            val opened = ensureChannel() ?: return@launch
            runCatching { opened.cancelBackendLogin(backend, loginId) }
                .onSuccess { _authView.value = it.copy(state = it.state ?: "cancelled") }
                .onFailure { _notice.value = "取消登录失败：${it.message}" }
        }
    }

    fun submitLoginCode(backend: String, loginId: String, code: String) {
        if (code.isBlank()) { _notice.value = "请输入登录码"; return }
        loginPollJob?.cancel()
        scope.launch {
            val opened = ensureChannel() ?: return@launch
            _busy.update { it + backend }
            _authView.update { it?.copy(message = "正在提交登录码…", error = null) }
            runCatching { opened.submitBackendLoginCode(backend, loginId, code.trim()) }
                .onSuccess { view -> _authView.value = view; finishLogin(view) }
                .onFailure { error -> _authView.update { it?.copy(state = "failed", error = error.message ?: "提交失败") } }
            _busy.update { it - backend }
        }
    }

    /** 目前主机仅 acp:pi 支持登出；其他 Agent 返回 unsupported，界面不会假装成功。 */
    fun logoutProvider(backend: String, provider: String = "") {
        scope.launch {
            val opened = ensureChannel() ?: return@launch
            runCatching { opened.logoutBackendProvider(backend, provider) }
                .onSuccess { _authView.value = it; refreshBackends(refresh = true) }
                .onFailure { _notice.value = "退出登录失败：${it.message}" }
        }
    }

    // ── API Key 与模型渠道 ───────────────────────────────────────────────────

    fun refreshApiKeys(backend: String) {
        scope.launch {
            val opened = ensureChannel() ?: return@launch
            runCatching { opened.apiKeys(backend) }.onSuccess { _apiKeys.update { keys -> keys + (backend to it) } }
                .onFailure { _notice.value = "读取 API Key 失败：${it.message}" }
        }
    }

    fun refreshChannels() {
        scope.launch {
            val opened = ensureChannel() ?: return@launch
            runCatching { opened.channels() }.onSuccess { _channels.value = it }
                .onFailure { _notice.value = "读取服务商失败：${it.message}" }
        }
    }

    fun removeChannel(channelId: String) {
        scope.launch {
            val opened = ensureChannel() ?: return@launch
            runCatching { opened.channelRemove(channelId) }
                .onSuccess { _notice.value = "已删除服务商"; refreshChannels() }
                .onFailure { _notice.value = "删除服务商失败：${it.message}" }
        }
    }

    fun clearNotice() { _notice.value = null }
}
