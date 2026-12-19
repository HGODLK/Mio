package com.deskone.state

import com.deskone.core.model.AgentBackend
import com.deskone.core.model.ChatHistoryMerge
import com.deskone.core.model.ChatMessage
import com.deskone.core.model.ChatThread
import com.deskone.core.model.MessageRole
import com.deskone.core.model.ModelSource
import com.deskone.core.model.ModelSourceRef
import com.deskone.core.model.ModelLabels
import com.deskone.core.model.NativeModelRouting
import com.deskone.core.model.SendState
import com.deskone.dsh.AgentApiKeys
import com.deskone.dsh.AgentAttachment
import com.deskone.dsh.AgentBackendAuthView
import com.deskone.dsh.AgentBackendsSnapshot
import com.deskone.dsh.AgentChannel
import com.deskone.dsh.AgentChannelPush
import com.deskone.dsh.AgentChannelTestResult
import com.deskone.dsh.AgentInputImage
import com.deskone.dsh.AgentInstallProgress
import com.deskone.dsh.AgentModelChannels
import com.deskone.dsh.AgentOption
import com.deskone.dsh.AgentQuestionAnswer
import com.deskone.dsh.AgentSessionCapabilities
import com.deskone.dsh.AgentTranscript
import com.deskone.dsh.AgentTurnTarget
import com.deskone.dsh.DshClient
import com.deskone.dsh.DshRemoteException
import com.deskone.engine.EngineHost
import com.deskone.state.initialization.InitializationTimeouts
import com.deskone.state.initialization.ModelSwitchCoordinator
import com.deskone.state.initialization.PreparedSession
import com.deskone.state.initialization.PreparedSessionManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** 已发送用户消息的原地编辑会话：只针对同一线程、同一条已确认消息。 */
data class MessageEditSession(
    val threadId: String,
    val messageId: String,
    val anchor: String,
    val text: String,
    val imageIds: List<String>,
    val busy: Boolean = false,
)

/**
 * agent-host 的统一会话与设置控制器：对话只走这一条通道，不再有 DSH 引擎会话。
 * 会话属于 Host：断线只重新 attach；输入结果未知时保持“未知”，绝不自动重发。
 * 冷启动的真实初始化由 AgentInitializationController 驱动；新建草稿的预备会话由
 * PreparedSessionManager 管理，模型切换的序号/互斥/回滚由 ModelSwitchCoordinator 管理。
 */
class AgentChatController internal constructor(
    private val scope: CoroutineScope,
    private val threads: ThreadRepository,
    private val engineHost: EngineHost,
    private val choices: SessionChoices,
    private val sentImages: SentImages,
    val modelSources: ModelSourceStore,
    val preparedManager: PreparedSessionManager,
    val modelSwitch: ModelSwitchCoordinator,
) {
    enum class HostPhase { DISCONNECTED, CONNECTING, CONNECTED, FAILED }
    data class HostState(val phase: HostPhase = HostPhase.DISCONNECTED, val error: String? = null)

    private val _hostState = MutableStateFlow(HostState())
    val hostState: StateFlow<HostState> = _hostState.asStateFlow()

    private val _preparingThreads = MutableStateFlow<Set<String>>(emptySet())
    val preparingThreads: StateFlow<Set<String>> = _preparingThreads.asStateFlow()

    @Volatile private var initializationReady = false

    private class Runtime(val key: String, val backendId: String, val source: ModelSourceRef?) {
        var capabilities = AgentSessionCapabilities()
        var turn: AgentTurnTarget? = null
        var lastClientMessageId: String? = null
        var lastOutcome: String? = null
        var closedReason: String? = null
        var prepared: Boolean = false
        /** 最近一次后端确认的请求模型 ID（Claude 渠道可能是槽位）。 */
        var confirmedRequestModel: String? = null
    }

    private val _activeThreadId = MutableStateFlow<String?>(null)
    val activeThreadId: StateFlow<String?> = _activeThreadId.asStateFlow()

    /** 每个会话独立的运行状态，发送、等待工具与停止不再共用一个 activeThreadId。 */
    private val _runningThreads = MutableStateFlow<Set<String>>(emptySet())
    val runningThreads: StateFlow<Set<String>> = _runningThreads.asStateFlow()

    private val _editing = MutableStateFlow<MessageEditSession?>(null)
    val editing: StateFlow<MessageEditSession?> = _editing.asStateFlow()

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

    private val _sourceModels = MutableStateFlow<Map<String, List<AgentOption>>>(emptyMap())
    val sourceModels: StateFlow<Map<String, List<AgentOption>>> = _sourceModels.asStateFlow()

    private var channel: AgentChannel? = null
    private var channelJob: Job? = null
    private var loginPollJob: Job? = null
    private var activeUrl: String? = null
    private var activeToken: String? = null
    private var started = false
    private val transcripts = ConcurrentHashMap<String, AgentTranscript>()
    private val opening = Mutex()
    private val prepareMutex = Mutex()
    private val probeMutex = Mutex()
    private val runtimes = ConcurrentHashMap<String, Runtime>()
    private val keyToThread = ConcurrentHashMap<String, String>()
    /** 工具结束或回合变化后通知工作区、Office 与 Git 同步；主线程之外由消费者自行调度。 */
    var onWorkspaceChanged: ((String) -> Unit)? = null
    var reportAction: (String) -> Unit = {}
    private val pendingReplies = mutableSetOf<Pair<String, String>>()
    internal var modelProfiles: () -> List<ProviderRecord> = { emptyList() }

    fun initialize() {
        if (started) return
        started = true
        scope.launch {
            engineHost.status.collect { status ->
                if (status.ready) bindClient(status.baseUrl, status.token) else unbindClient()
            }
        }
        // 初始化完成后，新建/切换草稿自动准备真实会话；切工作区、后端或来源时旧预备会话按所属关系释放。
        scope.launch {
            combine(threads.selectedThreadId, threads.threads, _hostState) { id, list, host ->
                Triple(id, list.firstOrNull { it.id == id }, host)
            }.collect { (id, thread, host) ->
                if (!initializationReady || host.phase != HostPhase.CONNECTED || thread == null || !thread.isDraft) return@collect
                if (modelSwitch.isSwitching(id) || id in _preparingThreads.value) return@collect
                val desired = sourceForThread(thread)
                val existing = preparedManager.currentFor(id)
                if (existing?.remoteKey != null && existing.source == desired && runtimes.containsKey(id)) return@collect
                scope.launch {
                    runCatching { prepareDraftSession(id, desired) }
                        .onFailure { _notice.value = "会话选项暂不可用：${it.message ?: "未知错误"}" }
                }
            }
        }
    }

    /** 冷启动就绪后开启草稿自动准备；初始化阶段由 AgentInitializationController 显式驱动。 */
    internal fun setInitializationReady(ready: Boolean) {
        initializationReady = ready
        if (ready) scope.launch {
            val id = threads.selectedThreadId.value
            val thread = threads.thread(id) ?: return@launch
            if (thread.isDraft && !preparedManager.hasRemote(id)) {
                val existing = preparedManager.snapshot()
                if (existing != null && existing.threadId != id) releasePrepared(existing)
                runCatching { prepareDraftSession(id, sourceForThread(thread)) }
                    .onFailure { _notice.value = "会话选项暂不可用：${it.message ?: "未知错误"}" }
            }
        }
    }

    private val _snapshotReady = MutableStateFlow(false)
    val snapshotReady: StateFlow<Boolean> = _snapshotReady.asStateFlow()

    private val _officialAuth = MutableStateFlow<Map<String, AgentBackendAuthView>>(emptyMap())
    val officialAuth: StateFlow<Map<String, AgentBackendAuthView>> = _officialAuth.asStateFlow()

    private fun bindClient(baseUrl: String?, token: String?) {
        if (baseUrl.isNullOrBlank() || token.isNullOrBlank()) { unbindClient(); return }
        if (channel != null && activeUrl == baseUrl && activeToken == token) return
        unbindClient()
        activeUrl = baseUrl
        activeToken = token
        val opened = AgentChannel(DshClient.create(baseUrl, token, scope = scope), scope)
        channel = opened
        _hostState.value = HostState(HostPhase.CONNECTED)
        channelJob = scope.launch { opened.pushes.collect { push -> onPush(push) } }
        scope.launch {
            runCatching {
                withTimeout(InitializationTimeouts.BACKEND_STATUS_MS) { opened.list(timeoutMs = InitializationTimeouts.BACKEND_STATUS_MS) }
            }.onSuccess { snapshot ->
                if (channel !== opened) return@onSuccess
                _snapshot.value = snapshot
                threads.mergeAgentSessions(mergeableLive(snapshot.live))
                restoreSourceFields(snapshot.live)
                cleanupStalePrepared(opened)
                // 恢复主机上仍在运行的会话，只订阅，不重发输入；预备会话不在此列。
                snapshot.live.filter { (it.running || it.turn != null) && !it.prepared && it.key !in preparedManager.excludedKeys() }.forEach { live ->
                    val thread = threads.threads.value.firstOrNull { it.remoteSessionId == live.key } ?: return@forEach
                    scope.launch {
                        opening.withLock {
                            if (channel !== opened || runtimes.containsKey(thread.id)) return@withLock
                            runCatching { opened.attach(live.key) }.onSuccess { attachment ->
                                if (channel === opened) register(thread, attachment, prepared = false)
                            }.onFailure { _notice.value = "未能恢复运行中的会话：${thread.title}" }
                        }
                    }
                }
                _snapshotReady.value = true
            }.onFailure { error ->
                if (channel !== opened) return@onFailure
                _hostState.value = HostState(HostPhase.FAILED, error.message ?: "读取 Agent 列表失败")
                _snapshotReady.value = true
                _notice.value = "读取 Agent 列表失败：${error.message ?: "未知错误"}"
            }
        }
    }

    /** 初始化阶段读取主机真实服务商/兼容能力；失败时保留上一份快照供设置页使用。 */
    internal suspend fun loadChannels(timeoutMs: Long = 5_000L): Result<AgentModelChannels> {
        val opened = channelOrNull() ?: return Result.failure(IllegalStateException(unavailableMessage()))
        val result = withTimeoutOrNull(timeoutMs) { runCatching { opened.channels() } }
            ?: return Result.failure(IllegalStateException("读取服务商列表超时"))
        result.onSuccess { _channels.value = it }
        return result
    }

    /** 官方登录状态来自 CLI 自身的 auth status，不受全局服务商绑定影响。 */
    internal suspend fun officialAuthStatus(backend: String, timeoutMs: Long = 15_000L): AgentBackendAuthView? {
        val opened = channelOrNull() ?: return null
        val view = withTimeoutOrNull(timeoutMs) { runCatching { opened.authStatus(backend) }.getOrNull() } ?: return null
        _officialAuth.update { current -> current + (backend to view) }
        return view
    }

    /**
     * 设置页读取某个来源真实可用的模型列表：开一个预备会话取 capabilities 后立即安全回收，
     * 不改动任何对话线程，也不提交模型请求。结果按 后端+来源 缓存。
     */
    suspend fun probeSourceModels(backend: AgentBackend, source: ModelSourceRef?, timeoutMs: Long = 45_000L): Result<List<AgentOption>> {
        if (backend == AgentBackend.NONE) return Result.failure(IllegalStateException("还没有选择 Agent 后端"))
        val key = backend.wire + "/" + (source?.storageKey ?: "legacy")
        _sourceModels.value[key]?.let { return Result.success(it) }
        return probeMutex.withLock {
            _sourceModels.value[key]?.let { return@withLock Result.success(it) }
            probeSourceModelsLocked(backend, source, key, timeoutMs)
        }
    }

    private suspend fun probeSourceModelsLocked(backend: AgentBackend, source: ModelSourceRef?, key: String, timeoutMs: Long): Result<List<AgentOption>> {
        val opened = ensureChannel() ?: return Result.failure(IllegalStateException(unavailableMessage()))
        return try {
            if (backend == AgentBackend.DSH) runCatching { choices.exportProfiles(modelProfiles()) }
            val attachment = withTimeout(timeoutMs) { opened.create(backend.wire, null, source = source, prepared = true, timeoutMs = timeoutMs) }
            val remoteKey = attachment.session.key
            try {
                val caps = withTimeoutOrNull(InitializationTimeouts.CAPABILITIES_MS) { runCatching { opened.capabilities(remoteKey) }.getOrNull() } ?: attachment.capabilities
                _sourceModels.update { it + (key to caps.models) }
                Result.success(caps.models)
            } finally {
                withTimeoutOrNull(5_000L) { runCatching { opened.discardPrepared(remoteKey) } }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            Result.failure(IllegalStateException(error.message ?: "无法读取账号可用模型"))
        }
    }

    private fun mergeableLive(live: List<com.deskone.dsh.AgentLiveSession>): List<com.deskone.dsh.AgentLiveSession> {
        val excluded = preparedManager.excludedKeys()
        return live.filterNot { it.prepared || it.key in excluded }
    }

    /** 主机上的旧会话没有本地来源字段时，把主机报告的来源补回线程，避免刷新后被新设置覆盖。 */
    private fun restoreSourceFields(live: List<com.deskone.dsh.AgentLiveSession>) {
        for (session in live) {
            val source = session.source ?: continue
            val sourceEnum = ModelSource.fromWire(source.source.wire) ?: continue
            threads.threads.value.firstOrNull { it.remoteSessionId == session.key }?.let { thread ->
                if (thread.modelSource == null) {
                    threads.updateThread(thread.id) {
                        it.copy(modelSource = sourceEnum, modelChannelId = source.channelId, modelChannelName = source.channelName)
                    }
                }
            }
        }
    }

    private suspend fun cleanupStalePrepared(opened: AgentChannel) {
        val activeKey = preparedManager.snapshot()?.remoteKey
        for (key in preparedManager.staleKeys()) {
            if (key == activeKey) continue
            val responded = withTimeoutOrNull(5_000L) { runCatching { opened.discardPrepared(key) }.isSuccess } ?: false
            if (responded) preparedManager.forgetKey(key)
        }
    }

    private fun unbindClient() {
        channelJob?.cancel(); channelJob = null
        channel?.let { runCatching { it.dispose() } }
        channel = null
        activeUrl = null; activeToken = null
        runtimes.clear(); keyToThread.clear(); transcripts.clear()
        preparedManager.clearActive()
        _threadCapabilities.value = emptyMap()
        _runningThreads.value = emptySet()
        _snapshotReady.value = false
        _hostState.value = HostState(HostPhase.DISCONNECTED)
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
        _hostState.value = HostState(HostPhase.CONNECTING)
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
        _hostState.value = HostState(HostPhase.CONNECTING)
        val keys = runtimes.mapValues { it.value.key }
        scope.launch {
            delay(800)
            val opened = ensureChannel() ?: return@launch
            var failed: String? = null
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
                }.onFailure { error ->
                    failed = error.message ?: "未知错误"
                    _notice.value = "重新接上会话失败：$failed"
                }
            }
            _hostState.value = if (failed == null) HostState(HostPhase.CONNECTED) else HostState(HostPhase.FAILED, failed)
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
        // 标题只采用 Agent 整理后通过 session.title / session.ready 回传的标题；不再用首条用户消息本地截断生成。
        val title = hostTitle ?: thread.title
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

    private fun publishCapabilities(threadId: String, capabilities: AgentSessionCapabilities) {
        threads.thread(threadId)?.let { choices.drafts.store(it, capabilities) }
        _threadCapabilities.update { it + (threadId to capabilities) }
    }

    // ── 来源与预备会话 ───────────────────────────────────────────────────────

    /** 当前草稿的有效来源；显式服务商失效时退回有效默认，官方登录始终有效。 */
    internal fun sourceForThread(thread: ChatThread): ModelSourceRef? {
        if (!ModelSourceCatalog.supportsSource(thread.backend)) return null
        val candidates = ModelSourceCatalog.candidatesFor(thread.backend, _channels.value.channels, modelProfiles())
        val explicit = ModelSourceRef.fromThread(thread)
        if (explicit != null) {
            if (explicit.source == ModelSource.OFFICIAL_LOGIN) return explicit
            val channel = candidates.firstOrNull { it.id == explicit.channelId }
            if (channel != null) return explicit.copy(channelName = channel.name)
        }
        return ModelSourceCatalog.effectiveRef(
            thread.backend,
            modelSources.storedSource(thread.backend),
            modelSources.selectedChannel(thread.backend),
            _channels.value.channels,
            modelProfiles(),
        )
    }

    internal fun channelModelsFor(thread: ChatThread): List<String> {
        val channelId = thread.modelChannelId
        if (channelId != null) {
            val host = _channels.value.channels.firstOrNull { it.id == channelId }?.models
            if (!host.isNullOrEmpty()) return host
            val local = modelProfiles().firstOrNull { it.id == channelId }?.models?.map { it.id.trim() }
            if (!local.isNullOrEmpty()) return local
        }
        return emptyList()
    }

    private suspend fun releasePrepared(session: PreparedSession, unregister: Boolean = true) {
        val key = session.remoteKey
        if (key != null) {
            val opened = channelOrNull()
            if (opened != null) {
                val responded = withTimeoutOrNull(6_000L) { runCatching { opened.discardPrepared(key) }.isSuccess } ?: false
                if (responded) preparedManager.forgetKey(key)
            }
            val runtime = runtimes[session.threadId]
            if (runtime != null && runtime.key == key) {
                runtimes.remove(session.threadId)
                keyToThread.remove(key)
                _threadCapabilities.update { it - session.threadId }
            }
        }
        if (unregister) preparedManager.remove(session.threadId)
        threads.thread(session.threadId)?.takeIf { it.isDraft }?.let { thread ->
            threads.updateThread(thread.id) { it.copy(prepared = false, remoteSessionId = null) }
        }
    }

    /** 释放指定草稿的预备会话（切换工作区、后端、服务商或来源前调用）。 */
    internal suspend fun releasePreparedFor(threadId: String) {
        preparedManager.currentFor(threadId)?.let { releasePrepared(it) }
        runtimes.remove(threadId)?.takeIf { it.prepared }?.let { keyToThread.remove(it.key) }
    }

    /** 草稿来源切换：保存选择后释放旧预备会话并按新来源重新初始化，不改动登录凭据或服务商记录。 */
    fun setModelSource(backend: AgentBackend, source: ModelSource, channelId: String? = null, report: (String) -> Unit = {}) {
        if (!ModelSourceCatalog.supportsSource(backend)) return
        val requestedChannel = channelId ?: modelSources.selectedChannel(backend)
        val ref = ModelSourceCatalog.effectiveRef(backend, source, requestedChannel, _channels.value.channels, modelProfiles())
        if (source == ModelSource.PROVIDER && ref == null) {
            _notice.value = "当前没有可用的服务商，请先在设置中配置"
            return
        }
        val id = threads.selectedThreadId.value
        val thread = threads.thread(id)
        scope.launch {
            val previousStored = modelSources.storedSource(backend)
            val previousChannel = modelSources.selectedChannel(backend)
            modelSources.setSource(backend, source)
            if (source == ModelSource.PROVIDER && ref?.channelId != null) modelSources.selectChannel(backend, ref.channelId)
            if (thread == null || !thread.isDraft || thread.backend != backend) {
                if (thread != null && thread.backend == backend && !thread.isDraft) {
                    _notice.value = "已切换新对话的模型来源；当前已有对话仍保持原来源"
                }
                // 其它尚未发送的同后端草稿不应继续沿用旧的显式来源，下一次选中时按新设置重新解析。
                threads.threads.value.filter { it.isDraft && it.backend == backend && it.id != id }.forEach { stale ->
                    releasePreparedFor(stale.id)
                    threads.updateThread(stale.id) { it.copy(prepared = false, remoteSessionId = null, modelSource = null, modelChannelId = null, modelChannelName = null) }
                }
                return@launch
            }
            val previous = preparedManager.currentFor(id)
            releasePreparedFor(id)
            threads.threads.value.filter { it.isDraft && it.backend == backend && it.id != id }.forEach { stale ->
                releasePreparedFor(stale.id)
                threads.updateThread(stale.id) { it.copy(prepared = false, remoteSessionId = null, modelSource = null, modelChannelId = null, modelChannelName = null) }
            }
            threads.updateThread(id) {
                it.copy(prepared = false, remoteSessionId = null, modelSource = ref?.source, modelChannelId = ref?.channelId, modelChannelName = ref?.channelName)
            }
            val result = prepareDraftSession(id, ref)
            result.onFailure { error ->
                _notice.value = "切换模型来源失败：${error.message ?: "无法准备会话"}"
                // 回滚保存的选择，避免界面来源与实际不一致。
                modelSources.restore(backend, previousStored, previousChannel)
                previous?.let { old ->
                    threads.updateThread(id) {
                        it.copy(modelSource = old.source?.source, modelChannelId = old.source?.channelId, modelChannelName = old.source?.channelName)
                    }
                    runCatching { prepareDraftSession(id, old.source) }
                }
            }
        }
    }

    /**
     * 模型弹窗里切换服务商：未发送的草稿原地重建预备会话；已有消息的会话保持原来源和聊天记录，
     * 在相同工作区创建新的预备草稿并选中，由界面把未发送文字带过去。
     */
    fun switchProvider(thread: ChatThread, providerId: String, modelId: String?, onDraft: (String) -> Unit = {}, report: (String) -> Unit = {}) {
        scope.launch {
            val backend = thread.backend
            if (!ModelSourceCatalog.supportsSource(backend)) { report("当前后端不支持切换来源"); return@launch }
            val choice = ModelSourceCatalog.candidatesFor(backend, _channels.value.channels, modelProfiles()).firstOrNull { it.id == providerId }
                ?: run { report("该服务商与当前后端不兼容或没有可用密钥"); return@launch }
            if (!thread.isDraft && _runningThreads.value.isNotEmpty()) { report("请等待运行中的任务结束后再切换服务商"); return@launch }
            val previousStored = modelSources.storedSource(backend)
            val previousChannel = modelSources.selectedChannel(backend)
            val previousPrepared = if (thread.isDraft) preparedManager.currentFor(thread.id) else null
            var targetId = thread.id
            suspend fun rollbackFailedSwitch() {
                releasePreparedFor(targetId)
                if (!thread.isDraft) {
                    threads.archiveThread(targetId)
                    threads.selectThread(thread.id)
                }
                modelSources.restore(backend, previousStored, previousChannel)
                if (thread.isDraft) {
                    val oldRef = previousPrepared?.source ?: ModelSourceRef.fromThread(thread)
                        ?: ModelSourceCatalog.effectiveRef(backend, previousStored, previousChannel, _channels.value.channels, modelProfiles())
                    threads.updateThread(targetId) {
                        it.copy(prepared = false, remoteSessionId = null, modelSource = oldRef?.source, modelChannelId = oldRef?.channelId, modelChannelName = oldRef?.channelName)
                    }
                    if (oldRef != null) runCatching { prepareDraftSession(targetId, oldRef) }
                }
            }
            modelSources.setSource(backend, ModelSource.PROVIDER)
            modelSources.selectChannel(backend, choice.id)
            val ref = ModelSourceRef(ModelSource.PROVIDER, choice.id, choice.name)
            if (thread.isDraft) {
                releasePreparedFor(thread.id)
                threads.updateThread(thread.id) {
                    it.copy(prepared = false, remoteSessionId = null, modelSource = ref.source, modelChannelId = ref.channelId, modelChannelName = ref.channelName)
                }
            } else {
                // 新草稿会顶掉同项目旧的未使用草稿，先释放其预备会话。
                threads.threads.value.filter { it.projectId == thread.projectId && it.isDraft }.forEach { releasePreparedFor(it.id) }
                val created = threads.newInProject(thread.projectId, backend)
                targetId = created.id
                threads.updateThread(created.id) {
                    it.copy(prepared = false, remoteSessionId = null, modelSource = ref.source, modelChannelId = ref.channelId, modelChannelName = ref.channelName)
                }
                onDraft(created.id)
            }
            val target = threads.thread(targetId) ?: run {
                modelSources.restore(backend, previousStored, previousChannel)
                report("切换服务商失败：对话不存在")
                return@launch
            }
            val prepared = prepareDraftSession(targetId, ref)
            prepared.onFailure {
                report("切换服务商失败：${it.message ?: "无法准备会话"}，已恢复原来源")
                rollbackFailedSwitch()
                return@launch
            }
            val preparedCaps = prepared.getOrNull()
            if (!modelId.isNullOrBlank() && preparedCaps != null && !equivalentModel(target, preparedCaps, modelId)) {
                val switched = modelSwitch.switchModel(targetId, modelId) { performModelSwitch(targetId, modelId) }
                if (switched?.isFailure == true) {
                    val reason = switched.exceptionOrNull()?.message ?: "目标模型未确认"
                    report("切换服务商失败：$reason，已恢复原来源")
                    rollbackFailedSwitch()
                }
            }
        }
    }

    /**
     * 为草稿建立真实预备会话并恢复该来源的模型/权限/推理默认值。
     * 整个过程只读取 capabilities 和切换选项，不提交任何模型请求。
     */
    internal suspend fun prepareDraftSession(
        threadId: String,
        sourceOverride: ModelSourceRef? = null,
        timeoutMs: Long = InitializationTimeouts.SESSION_PREPARE_MS,
    ): Result<AgentSessionCapabilities> {
        _preparingThreads.update { it + threadId }
        try {
            return prepareMutex.withLock {
                val thread = threads.thread(threadId) ?: return@withLock Result.failure(IllegalStateException("对话不存在"))
                if (!thread.isDraft) return@withLock Result.failure(IllegalStateException("当前会话已发送消息，不能作为预备会话"))
                if (thread.backend == AgentBackend.NONE) return@withLock Result.failure(IllegalStateException("还没有选择 Agent 后端"))
                val opened = ensureChannel() ?: return@withLock Result.failure(IllegalStateException(unavailableMessage()))
                val source = if (ModelSourceCatalog.supportsSource(thread.backend)) sourceOverride ?: sourceForThread(thread) else null
                preparedManager.snapshot()?.let { existing ->
                    if (existing.threadId != threadId || existing.source != source || existing.backend != thread.backend) releasePrepared(existing)
                }
                val runtimeNow = runtimes[threadId]
                val registered = preparedManager.currentFor(threadId)
                if (runtimeNow != null && runtimeNow.prepared && registered?.remoteKey == runtimeNow.key && registered.source == source && registered.backend == thread.backend) {
                    val caps = withTimeoutOrNull(InitializationTimeouts.CAPABILITIES_MS) { runCatching { opened.capabilities(runtimeNow.key) }.getOrNull() }
                    if (caps != null && sourceMatches(source, caps) && sourceModelConfirmed(thread, caps)) {
                        runtimeNow.capabilities = caps
                        runtimeNow.confirmedRequestModel = requestModelFor(thread, caps)
                        publishCapabilities(threadId, caps)
                        return@withLock Result.success(caps)
                    }
                }
                // 清理同一草稿上可能残留的旧 runtime（不触碰正式会话）。
                runtimeNow?.let { old ->
                    if (old.prepared) runCatching { withTimeoutOrNull(4_000L) { opened.discardPrepared(old.key) } }
                    runtimes.remove(threadId)
                    keyToThread.remove(old.key)
                }
                transcripts.remove(threadId)
                threads.updateThread(threadId) { cur ->
                    if (!cur.isDraft) cur else cur.copy(
                        prepared = false,
                        remoteSessionId = null,
                        modelSource = source?.source,
                        modelChannelId = source?.channelId,
                        modelChannelName = source?.channelName,
                    )
                }
                val current = threads.thread(threadId) ?: return@withLock Result.failure(IllegalStateException("对话不存在"))
                if (current.backend == AgentBackend.DSH) {
                    runCatching { choices.exportProfiles(modelProfiles()) }.onFailure { _notice.value = "模型能力同步失败：" + it.message }
                }
                val cwd = threads.project(current.projectId)?.guestPath
                val attachment = try {
                    withTimeout(timeoutMs) {
                        opened.create(current.backend.wire, cwd, source = source, prepared = true, timeoutMs = timeoutMs)
                    }
                } catch (error: TimeoutCancellationException) {
                    return@withLock Result.failure(IllegalStateException("准备会话超时（${timeoutMs / 1000} 秒）"))
                } catch (error: Throwable) {
                    if (error is CancellationException) throw error
                    return@withLock Result.failure(IllegalStateException(error.message ?: "无法打开 Agent 会话"))
                }
                val key = attachment.session.key
                if (key.isBlank()) return@withLock Result.failure(IllegalStateException("主机没有返回会话标识"))
                if (!sourceMatches(source, attachment.capabilities)) {
                    withTimeoutOrNull(5_000L) { runCatching { opened.discardPrepared(key) } }
                    return@withLock Result.failure(IllegalStateException("后端未确认会话的模型来源，预备会话已释放"))
                }
                if (source?.source == ModelSource.PROVIDER && !sourceModelConfirmed(threads.thread(threadId) ?: thread, attachment.capabilities)) {
                    withTimeoutOrNull(5_000L) { runCatching { opened.discardPrepared(key) } }
                    return@withLock Result.failure(IllegalStateException("后端当前模型不属于所选服务商渠道，预备会话已释放"))
                }
                val latest = threads.thread(threadId)
                if (latest == null || !latest.isDraft || latest.projectId != current.projectId || latest.backend != current.backend) {
                    withTimeoutOrNull(5_000L) { runCatching { opened.discardPrepared(key) } }
                    return@withLock Result.failure(IllegalStateException("对话已切换，预备会话已释放"))
                }
                val replaced = preparedManager.put(PreparedSession(threadId, current.projectId, current.backend, source, key))
                replaced?.let { if (it.remoteKey != key) releasePrepared(it, unregister = false) }
                val runtime = register(latest, attachment, prepared = true)
                runtime.prepared = true
                val verified = applyDraftPreferences(opened, threads.thread(threadId) ?: latest, runtime)
                Result.success(verified)
            }
        } finally {
            _preparingThreads.update { it - threadId }
        }
    }

    /** 已有正式会话在冷启动时恢复真实能力：只 attach/resume，不改写它的模型和权限。 */
    internal suspend fun attachFormalSession(threadId: String, timeoutMs: Long = InitializationTimeouts.SESSION_PREPARE_MS): Result<AgentSessionCapabilities> {
        return runCatching {
            val thread = threads.thread(threadId) ?: error("对话不存在")
            if (thread.isDraft) error("不是正式会话")
            val opened = ensureChannel() ?: error(unavailableMessage())
            val runtime = withTimeout(timeoutMs) { openOrAttach(opened, thread, preparing = true) } ?: error("无法打开 Agent 会话")
            val caps = withTimeout(InitializationTimeouts.CAPABILITIES_MS) { opened.capabilities(runtime.key) }
            val expected = sourceForOpen(thread)
            if (!sourceMatches(expected, caps)) error("后端未确认该会话的模型来源")
            if (expected?.source == ModelSource.PROVIDER && !sourceModelConfirmed(thread, caps)) {
                error("后端当前模型不属于所选服务商渠道")
            }
            runtime.capabilities = caps
            runtime.confirmedRequestModel = requestModelFor(thread, caps)
            publishCapabilities(threadId, caps)
            caps
        }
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
        if (threadId in _preparingThreads.value || modelSwitch.isSwitching(threadId)) return false
        val capabilities = _threadCapabilities.value[threadId]
        if (thread.isDraft && capabilities == null) { _notice.value = "会话仍在初始化，请稍候"; return false }
        if (!thread.isDraft && images.isNotEmpty() && capabilities != null && capabilities.images == null) {
            _notice.value = "当前会话未开放图片输入，请确认模型支持图片后新建对话"
            return false
        }
        // 连续点击、请求还没被主机受理时直接挡住，避免同一输入提交两次。
        if (threadId in _runningThreads.value || threadId in sessionActions) return false
        if (replaceMessageId != null) threads.removeMessage(threadId, replaceMessageId)
        // 首条消息：预备会话原地提升为正式会话，复用同一个远端 session，不重复创建。
        val promoted = if (thread.isDraft) preparedManager.promote(threadId) else null
        if (thread.isDraft) {
            runtimes[threadId]?.let { if (it.prepared) { it.prepared = false; it.confirmedRequestModel = it.confirmedRequestModel ?: requestModelFor(thread, it.capabilities) } }
            threads.updateThread(threadId, persistNow = true) { it.copy(prepared = false) }
            if (promoted == null) {
                // 没赶上自动准备时，为这条新会话固定当前来源再创建。
                sourceForThread(thread)?.let { ref ->
                    threads.updateThread(threadId) { it.copy(modelSource = ref.source, modelChannelId = ref.channelId, modelChannelName = ref.channelName) }
                }
            }
        }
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

    private fun sourceForOpen(thread: ChatThread): ModelSourceRef? {
        if (!ModelSourceCatalog.supportsSource(thread.backend)) return null
        if (thread.isDraft) return sourceForThread(thread)
        return ModelSourceRef.fromThread(thread)
    }

    private suspend fun openOrAttach(opened: AgentChannel, thread: ChatThread, preparing: Boolean = false): Runtime? = opening.withLock {
        runtimes[thread.id]?.let { return@withLock it }
        val source = sourceForOpen(thread)
        if (thread.backend == AgentBackend.DSH) runCatching { choices.exportProfiles(modelProfiles()) }
            .onFailure { _notice.value = "模型能力同步失败：" + it.message }
        suspend fun open() = thread.remoteSessionId?.takeIf { it.isNotEmpty() }
            ?.let { key -> attachOrResume(opened, thread, key, source) }
            ?: opened.create(thread.backend.wire, threads.project(thread.projectId)?.guestPath, source = source)
        try {
            val attachment = try {
                open()
            } catch (error: DshRemoteException) {
                if (error.code != "agent-backends/too-many-sessions") throw error
                // 仅释放本客户端空闲订阅，由主机决定能否回收，绝不关闭正在执行的会话。
                val idle = opened.list().live.filter { it.status == "idle" && it.turn == null && !it.prepared }
                    .sortedBy { it.lastActive }.firstOrNull { session ->
                        val id = keyToThread[session.key]
                        id != null && id != thread.id && id != _activeThreadId.value &&
                            runtimes[id]?.key == session.key && runtimes[id]?.turn == null && runtimes[id]?.prepared != true
                    } ?: throw error
                opened.detach(idle.key)
                keyToThread.remove(idle.key)?.let { runtimes.remove(it) }
                open()
            }
            val current = threads.thread(thread.id)
            if (current?.projectId != thread.projectId || current.backend != thread.backend) {
                if (attachment.session.prepared) opened.discardPrepared(attachment.session.key) else opened.detach(attachment.session.key)
                return@withLock null
            }
            val runtime = register(current, attachment, prepared = attachment.session.prepared)
            if (!sourceMatches(source, attachment.capabilities)) {
                if (attachment.session.prepared) opened.discardPrepared(attachment.session.key) else opened.detach(attachment.session.key)
                runtimes.remove(thread.id)
                keyToThread.remove(runtime.key)
                error("后端未确认会话的模型来源")
            }
            if (source?.source == ModelSource.PROVIDER && !sourceModelConfirmed(current, attachment.capabilities)) {
                if (attachment.session.prepared) opened.discardPrepared(attachment.session.key) else opened.detach(attachment.session.key)
                runtimes.remove(thread.id)
                keyToThread.remove(runtime.key)
                error("后端当前模型不属于所选服务商渠道")
            }
            val latest = threads.thread(thread.id) ?: current
            if (runtime.turn == null) {
                if (latest.isDraft && !runtime.prepared) {
                    // 兜底：未预初始化就发送时也按该来源的默认值先对齐再提交。
                    applyDraftPreferences(opened, latest, runtime)
                } else if (!runtime.prepared) {
                    restoreEffort(opened, latest, runtime)
                }
            }
            runtime
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            val reason = if (error is DshRemoteException && error.code == "agent-backends/too-many-sessions")
                "会话名额已满，请等待运行中的任务结束后重试" else error.message ?: "未知错误"
            if (preparing) _notice.value = "会话选项暂不可用：$reason"
            else failThread(thread.id, "打开 Agent 会话失败：$reason")
            null
        }
    }

    private suspend fun attachOrResume(opened: AgentChannel, thread: ChatThread, key: String, source: ModelSourceRef?): AgentAttachment {
        return try {
            opened.attach(key)
        } catch (error: Throwable) {
            val sessionId = key.substringAfter('/', "")
            if (sessionId.isEmpty()) throw error
            opened.resume(key.substringBefore('/'), sessionId, threads.project(thread.projectId)?.guestPath, source = source)
        }
    }

    private fun register(thread: ChatThread, attachment: AgentAttachment, prepared: Boolean = false): Runtime {
        val key = attachment.session.key.ifEmpty { thread.remoteSessionId.orEmpty() }
        val source = attachment.capabilities.source ?: attachment.session.source ?: ModelSourceRef.fromThread(thread)
        val runtime = Runtime(key, key.substringBefore('/'), source)
        runtime.capabilities = attachment.capabilities
        runtime.turn = attachment.session.turn
        runtime.prepared = prepared
        runtime.confirmedRequestModel = requestModelFor(thread, attachment.capabilities)
        runtimes[thread.id] = runtime
        if (key.isNotEmpty()) keyToThread[key] = thread.id
        val transcript = transcripts.getOrPut(thread.id) { AgentTranscript() }
        transcript.reset(attachment.events)
        setThreadRunning(thread.id, attachment.session.turn != null || transcript.running)
        publishCapabilities(thread.id, attachment.capabilities)
        if (source?.source == ModelSource.OFFICIAL_LOGIN) {
            _sourceModels.update { it + ("${runtime.backendId}/official" to attachment.capabilities.models) }
        }
        threads.updateThread(thread.id, persistNow = !thread.isDraft) { current ->
            current.copy(
                remoteSessionId = key.ifEmpty { current.remoteSessionId },
                prepared = prepared,
                modelSource = source?.source ?: current.modelSource,
                modelChannelId = source?.channelId ?: current.modelChannelId,
                modelChannelName = source?.channelName ?: current.modelChannelName,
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
                    if (legacySourceUnknown(source)) return@launch report("旧会话没有记录模型来源，不能保证分叉沿用原服务商；请新建对话")
                    if (!runtime.capabilities.fork) return@launch report("该 Agent 不支持原生分叉；不会把聊天记录转成文本草稿")
                    val branch = threads.addBranch(source, opened.fork(runtime.key))
                    if (openOrAttach(opened, branch) == null) report("分叉已保存，尚未连接")
                    else {
                        threads.flushPersist()
                        report("已创建原生分叉，原对话保持不变，共用工作区文件")
                    }
                } else {
                    if (!runtime.capabilities.compact) return@launch report("该 Agent 不支持压缩上下文")
                    opened.compact(runtime.key)
                    report("已请求压缩上下文")
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                report("会话操作未确认，请检查主机连接和会话列表")
            } finally {
                sessionActions.remove(threadId)
            }
        }
    }

    /** 旧会话没有记录来源时，禁止原生分叉/回退到默认来源，避免跨来源串流。 */
    private fun legacySourceUnknown(thread: ChatThread): Boolean =
        ModelSourceCatalog.supportsSource(thread.backend) && ModelSourceRef.fromThread(thread) == null

    private fun sessionCaps(threadId: String): AgentSessionCapabilities? =
        _threadCapabilities.value[threadId] ?: runtimes[threadId]?.capabilities

    /**
     * 开始编辑一条已发送的用户消息：只允许当前线程内原地重来。
     * 需要后端原生 rewind 能力与该消息的原生锚点；不新建线程、不拼接历史文本。
     */
    fun startEdit(threadId: String, messageId: String, report: (String) -> Unit): Boolean {
        val thread = threads.thread(threadId) ?: return false
        val message = thread.messages.firstOrNull { it.id == messageId } ?: return false
        if (message.role != MessageRole.USER || message.sendState != SendState.SENT) return false
        if (threadId in runningThreads.value || threadId in _preparingThreads.value || modelSwitch.isSwitching(threadId) || threadId in sessionActions) {
            report("请等待当前回复或会话操作结束后再编辑"); return false
        }
        if (thread.remoteSessionId.isNullOrEmpty()) { report("会话尚未连接，暂时不能编辑"); return false }
        if (legacySourceUnknown(thread)) { report("旧会话没有记录模型来源，不能原地重新生成；请新建对话"); return false }
        if (sessionCaps(threadId)?.rewind != true) { report("当前 Agent 不支持原生回退，已发送消息不能原地编辑"); return false }
        val anchor = message.nativeAnchor?.takeIf { it.isNotBlank() }
        if (anchor == null) {
            report("这条消息缺少后端定位信息，无法原地编辑；请新建对话继续")
            return false
        }
        _editing.value = MessageEditSession(threadId, messageId, anchor, message.content, message.imageIds)
        return true
    }

    fun cancelEdit(threadId: String) {
        val current = _editing.value ?: return
        if (current.threadId == threadId && !current.busy) _editing.value = null
    }

    fun cancelEditingOutside(threadId: String?) {
        val current = _editing.value ?: return
        if (!current.busy && current.threadId != threadId) _editing.value = null
    }

    /**
     * 提交原地编辑：后端先回退到这条消息之前，成功后在同一个线程 ID 内切换到回退会话并重发。
     * 原消息图片保留，用户新附加的图片一并发送；失败恢复编辑草稿，不产生第二个对话。
     */
    fun sendEdited(threadId: String, text: String, newImages: List<AgentInputImage> = emptyList(), report: (String) -> Unit = {}): Boolean {
        val session = _editing.value?.takeIf { it.threadId == threadId } ?: return false
        if (session.busy) return false
        if (text.isBlank() && session.imageIds.isEmpty() && newImages.isEmpty()) return false
        val thread = threads.thread(threadId) ?: return false
        if (thread.messages.none { it.id == session.messageId }) { _editing.value = null; return false }
        if (threadId in runningThreads.value || threadId in _preparingThreads.value || modelSwitch.isSwitching(threadId) || threadId in sessionActions) {
            report("请等待当前回复或会话操作结束后再编辑"); return false
        }
        val opened = channelOrNull()
        if (opened == null) {
            report(unavailableMessage())
            return false
        }
        _editing.value = session.copy(text = text, busy = true)
        scope.launch {
            var before: ChatThread? = null
            var rewound = false
            try {
                val images = ArrayList<AgentInputImage>()
                for (id in session.imageIds) {
                    val bytes = sentImages.read(id) ?: error("原消息的图片已不可用，无法保留原图")
                    images += AgentInputImage(mediaTypeOf(bytes), android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP), id)
                }
                images += newImages
                val runtime = runtimes[threadId] ?: openOrAttach(opened, thread) ?: error("会话未连接")
                if (threadId in runningThreads.value) error("请等待当前回复结束后再编辑")
                if (!runtime.capabilities.rewind) error("当前 Agent 不支持原生回退")
                before = threads.thread(threadId) ?: error("对话不存在")
                if (before.messages.none { it.id == session.messageId }) error("要编辑的消息已不存在")
                // 后端确认之前不动本地线程。编辑第一条用户消息时本来就没有历史需要回退，直接在同来源下新建干净会话，
                // 避免 Claude 拒绝回退到第一条消息、旧 Codex 不支持 beforeTurnId 的限制。
                val firstUser = before.messages.none { it.role == MessageRole.USER && it.sendState == SendState.SENT && it.id != session.messageId }
                val rewoundKey = if (firstUser) {
                    val fresh = withTimeout(60_000L) {
                        opened.create(before.backend.wire, threads.project(before.projectId)?.guestPath, source = sourceForOpen(before), prepared = false)
                    }
                    fresh.session.key.ifBlank { error("后端没有返回新会话标识") }
                } else {
                    withTimeout(90_000L) { opened.rewind(runtime.key, session.anchor) }
                }
                rewound = true
                runCatching { opened.detach(runtime.key) }
                runtimes.remove(threadId, runtime)
                keyToThread.remove(runtime.key)
                transcripts.remove(threadId)
                // 同一线程 ID 原地切到回退后的会话；清空本地消息，让后端回放成为历史唯一来源，避免 ID 不同导致重复。
                threads.updateThread(threadId, persistNow = true) {
                    it.copy(remoteSessionId = rewoundKey, prepared = false, messages = emptyList())
                }
                val updated = threads.thread(threadId) ?: error("对话不存在")
                val attached = openOrAttach(opened, updated) ?: error("无法重新连接回退后的会话")
                if (attached.key != rewoundKey) error("回退会话未确认")
                if (!send(threadId, text, images)) error("无法提交修改后的消息")
                _editing.value = null
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                val snapshot = before
                if (rewound && snapshot != null) {
                    // 回退已发生但重连/发送失败：恢复原线程指向与消息快照，编辑草稿仍可重试。
                    runtimes.remove(threadId)?.let { old -> keyToThread.remove(old.key) }
                    transcripts.remove(threadId)
                    threads.updateThread(threadId, persistNow = true) {
                        it.copy(
                            remoteSessionId = snapshot.remoteSessionId,
                            prepared = snapshot.prepared,
                            messages = snapshot.messages,
                            title = snapshot.title,
                        )
                    }
                }
                if (_editing.value?.threadId == threadId) _editing.value = session.copy(text = text, busy = false)
                report("编辑消息失败：${error.message ?: "后端未确认"}")
            }
        }
        return true
    }

    /** 从指定消息处原生分叉：后端 fork(anchor) 创建保留真实历史的新会话，不把聊天记录塞进输入框。 */
    fun branchFromMessage(threadId: String, messageId: String, report: (String) -> Unit) {
        val source = threads.thread(threadId) ?: return
        if (source.remoteSessionId.isNullOrEmpty()) return report("会话尚未连接")
        if (threadId in runningThreads.value || threadId in _preparingThreads.value || modelSwitch.isSwitching(threadId)) return report("请等待当前回复或会话操作结束后再分叉")
        if (legacySourceUnknown(source)) return report("旧会话没有记录模型来源，不能保证分叉沿用原服务商；请新建对话")
        val message = source.messages.firstOrNull { it.id == messageId } ?: return
        val anchor = message.nativeAnchor?.takeIf { it.isNotBlank() } ?: return report("这条消息缺少后端定位信息，无法原生分叉")
        if (sessionCaps(threadId)?.fork != true) return report("当前 Agent 不支持原生分叉；不会把聊天记录转成文本草稿")
        val opened = ensureChannel() ?: return report(unavailableMessage())
        if (!sessionActions.add(threadId)) return report("正在处理该会话")
        scope.launch {
            try {
                val runtime = openOrAttach(opened, source) ?: return@launch report("会话未连接")
                if (threadId in runningThreads.value) return@launch report("请等待当前回合结束")
                if (!runtime.capabilities.fork) return@launch report("当前 Agent 不支持原生分叉")
                val key = opened.fork(runtime.key, anchor)
                val branch = threads.addBranch(source, key)
                if (openOrAttach(opened, branch) == null) report("分叉已创建，尚未连接")
                else {
                    threads.flushPersist()
                    report("已创建分叉对话，原对话保持不变")
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                report("分叉失败：${error.message ?: "后端未确认"}")
            } finally {
                sessionActions.remove(threadId)
            }
        }
    }

    private fun mediaTypeOf(bytes: ByteArray): String = when {
        bytes.size >= 8 && bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() && bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte() -> "image/png"
        bytes.size >= 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte() -> "image/jpeg"
        bytes.size >= 6 && bytes.copyOfRange(0, 4).decodeToString() == "GIF8" -> "image/gif"
        bytes.size >= 12 && bytes.copyOfRange(8, 12).decodeToString() == "WEBP" -> "image/webp"
        else -> "image/jpeg"
    }

    /** 在其他工作区继续：由后端原生分叉整段对话，保留全部真实消息；不在输入框写转录文本。 */
    fun branchToProject(threadId: String, projectId: String, report: (String) -> Unit) {
        val source = threads.thread(threadId) ?: return
        if (threads.project(projectId) == null) return report("目标工作区不存在")
        if (projectId == source.projectId) return
        if (source.isDraft) { report("空对话请直接绑定到目标工作区"); return }
        if (source.remoteSessionId.isNullOrEmpty()) return report("会话尚未连接")
        if (threadId in runningThreads.value || threadId in _preparingThreads.value || modelSwitch.isSwitching(threadId) || threadId in sessionActions) {
            return report("请等待当前回复或会话操作结束后再继续")
        }
        if (legacySourceUnknown(source)) return report("旧会话没有记录模型来源，不能保证分叉沿用原服务商；请新建对话")
        if (sessionCaps(threadId)?.fork != true) return report("当前 Agent 不支持原生分叉，无法把完整对话带到其它工作区")
        val opened = ensureChannel() ?: return report(unavailableMessage())
        if (!sessionActions.add(threadId)) return report("正在处理该会话")
        scope.launch {
            try {
                val runtime = openOrAttach(opened, source) ?: return@launch report("会话未连接")
                if (threadId in runningThreads.value) return@launch report("请等待当前回合结束")
                if (!runtime.capabilities.fork) return@launch report("当前 Agent 不支持原生分叉")
                val key = opened.fork(runtime.key)
                val branch = threads.addBranch(source, key, projectId)
                if (openOrAttach(opened, branch) == null) report("已在目标工作区创建分叉，尚未连接")
                else {
                    threads.flushPersist()
                    report("已在目标工作区创建分叉，原对话保持不变")
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                report("在其它工作区继续失败：${error.message ?: "后端未确认"}")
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
                if (e is CancellationException) throw e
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
        preparedManager.currentFor(threadId)?.let { prepared ->
            preparedManager.remove(threadId)
            prepared.remoteKey?.let { key ->
                scope.launch {
                    val opened = ensureChannel()
                    val responded = opened != null && withTimeoutOrNull(5_000L) { runCatching { opened.discardPrepared(key) }.isSuccess } == true
                    if (responded) preparedManager.forgetKey(key)
                }
            }
        }
        modelSwitch.clearThread(threadId)
        if (_activeThreadId.value == threadId) _activeThreadId.value = null
        if (runtime != null) scope.launch {
            runCatching { ensureChannel()?.close(runtime.key) }.onFailure { error -> _notice.value = "关闭会话失败：${error.message}" }
        }
        threads.archiveThread(threadId)
    }

    // ── 会话选项：权限模式、模型、思考强度全部来自 capabilities ─────────────────

    private suspend fun applyDraftPreferences(opened: AgentChannel, thread: ChatThread, runtime: Runtime): AgentSessionCapabilities {
        suspend fun refresh(): AgentSessionCapabilities =
            withTimeout(InitializationTimeouts.CAPABILITIES_MS) { opened.capabilities(runtime.key) }

        val expected = sourceForOpen(thread)
        fun verified(candidate: AgentSessionCapabilities): AgentSessionCapabilities {
            check(sourceMatches(expected, candidate)) { "后端未确认所选模型来源，已停止初始化" }
            if (expected?.source == ModelSource.PROVIDER) {
                check(sourceModelConfirmed(thread, candidate)) { "后端当前模型不属于所选服务商渠道，已停止初始化" }
            }
            return candidate
        }

        var caps = runtime.capabilities
        runCatching { refresh() }.getOrNull()?.let { fresh ->
            caps = verified(fresh)
            runtime.capabilities = caps
        }
        val savedModel = choices.default(thread, "model")?.takeIf { saved -> caps.models.any { it.id == saved } }
        if (!savedModel.isNullOrBlank() && !equivalentModel(thread, caps, savedModel)) {
            runCatching {
                withTimeout(InitializationTimeouts.MODEL_SWITCH_MS) { opened.setModel(runtime.key, savedModel) }
                val fresh = verified(refresh())
                check(equivalentModel(thread, fresh, savedModel)) { "后端未确认切换到 $savedModel" }
                fresh
            }.onSuccess { fresh ->
                caps = fresh
                runtime.capabilities = fresh
                runtime.confirmedRequestModel = savedModel
            }.onFailure {
                // 恢复保存的模型失败时只接受来源内当前有效的能力；服务商来源下若仍不是渠道模型，verified 会终止初始化。
                _notice.value = "未能恢复上次模型，按该来源当前确认的模型初始化"
                val fresh = runCatching { verified(refresh()) }.getOrNull()
                if (fresh != null) {
                    caps = fresh
                    runtime.capabilities = fresh
                } else throw it
            }
        } else {
            runCatching { verified(refresh()) }.getOrNull()?.let { fresh ->
                caps = fresh
                runtime.capabilities = fresh
            }
        }
        val savedMode = choices.default(thread, "mode")
        val modes = caps.platformModes()
        if (!savedMode.isNullOrBlank() && savedMode != caps.mode && modes.any { it.id == savedMode }) {
            runCatching {
                withTimeout(InitializationTimeouts.CAPABILITIES_MS) { opened.setMode(runtime.key, savedMode) }
                verified(refresh())
            }.onSuccess { fresh ->
                caps = fresh
                runtime.capabilities = fresh
            }
                .onFailure { _notice.value = "未能恢复权限模式，沿用平台当前设置" }
        }
        val preferred = choices.preferred(thread, caps)
        if (preferred != null && preferred != caps.effort) {
            runCatching {
                withTimeout(InitializationTimeouts.CAPABILITIES_MS) { opened.setEffort(runtime.key, preferred) }
                verified(refresh())
            }.onSuccess { fresh ->
                caps = fresh
                runtime.capabilities = fresh
            }
                .onFailure { _notice.value = "未能恢复思考等级，沿用平台当前设置" }
        }
        // 最终以模型确定后的真实能力为准再核对一次。
        withTimeoutOrNull(InitializationTimeouts.CAPABILITIES_MS) { runCatching { opened.capabilities(runtime.key) }.getOrNull() }?.let { fresh ->
            val checked = verified(fresh)
            caps = checked
            runtime.capabilities = checked
        }
        verified(caps)
        runtime.confirmedRequestModel = requestModelFor(thread, caps, savedModel)
        publishCapabilities(thread.id, caps)
        (runtime.confirmedRequestModel ?: caps.model)?.takeIf { it.isNotBlank() }?.let { choices.saveDefault(thread, "model", runtime.confirmedRequestModel ?: it) }
        caps.mode?.takeIf { it.isNotBlank() && caps.platformModes().any { mode -> mode.id == it } }?.let { choices.saveDefault(thread, "mode", it) }
        if (caps.validEffort(caps.effort) != null) choices.remember(thread, caps)
        return caps
    }

    private fun requestModelFor(thread: ChatThread, caps: AgentSessionCapabilities, preferredRequest: String? = null): String? {
        val models = caps.models
        val actual = caps.model ?: return preferredRequest
        val actualId = ModelLabels.extractModelId(actual)
        if (preferredRequest != null && models.any { it.id == preferredRequest } && equivalentModel(thread, caps, preferredRequest)) return preferredRequest
        if (models.any { it.id == actual }) return actual
        // 主机按来源裁剪后，选项 id 是请求值（Claude 为槽位），label 是真实模型 ID。
        models.firstOrNull { it.label == actual || ModelLabels.extractModelId(it.label) == actualId }?.let { return it.id }
        if (thread.backend == AgentBackend.CLAUDE_CODE) {
            val channelModels = channelModelsFor(thread)
            if (channelModels.isNotEmpty()) {
                NativeModelRouting.claudeSlotMap(channelModels).entries
                    .firstOrNull { it.value == actualId || it.value == actual }?.key
                    ?.takeIf { slot -> models.any { it.id == slot } }?.let { return it }
            }
        }
        return actual
    }

    /** 目标请求值必须在当前来源能力选项内，且后端回报的生效模型与该选项的真实模型一致。 */
    private fun equivalentModel(thread: ChatThread, caps: AgentSessionCapabilities, request: String): Boolean {
        val actual = caps.model ?: return false
        if (actual == request) return true
        val option = caps.models.firstOrNull { it.id == request }
        if (option != null) {
            val label = option.label
            if (label == actual || ModelLabels.extractModelId(label) == ModelLabels.extractModelId(actual)) return true
        }
        if (thread.backend != AgentBackend.CLAUDE_CODE) return false
        // 官方登录下 Claude SDK 会把别名槽位解析为规范模型 ID；此时只信任官方能力选项仍存在。
        if (ModelSourceRef.fromThread(thread)?.source != ModelSource.PROVIDER && caps.models.any { it.id == request }) return true
        val channelModels = channelModelsFor(thread)
        if (channelModels.isEmpty()) return false
        val slotMap = NativeModelRouting.claudeSlotMap(channelModels)
        val mapped = slotMap[request] ?: return false
        return mapped == ModelLabels.extractModelId(actual) || mapped == actual
    }

    private fun sourceMatches(expected: ModelSourceRef?, caps: AgentSessionCapabilities): Boolean {
        if (expected == null) return true
        val got = caps.source ?: return false
        if (got.source != expected.source) return false
        if (expected.source == ModelSource.OFFICIAL_LOGIN) return true
        return got.channelId != null && got.channelId == expected.channelId
    }

    /** 服务商来源下，后端当前生效模型必须真实属于所选渠道的允许列表。 */
    private fun sourceModelConfirmed(thread: ChatThread, caps: AgentSessionCapabilities): Boolean {
        if (caps.models.isEmpty()) return false
        val actual = ModelLabels.extractModelId(caps.model.orEmpty())
        if (actual.isBlank()) return false
        val fromOption = caps.models.any { option ->
            val label = ModelLabels.extractModelId(option.label)
            label == actual || (option.id == actual && option.label.isBlank())
        }
        if (fromOption) return true
        // 主机异常或旧主机未裁剪时，用当前渠道模型列表再核一层：内置模型 ID 不得被当作渠道模型。
        return channelModelsFor(thread).any { ModelLabels.extractModelId(it) == actual }
    }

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
        val thread = threads.thread(threadId) ?: return
        scope.launch {
            val opened = ensureChannel() ?: return@launch reportAction(unavailableMessage())
            val runtime = runtimes[threadId] ?: run { reportAction("会话尚未就绪，请稍候"); return@launch }
            if (runtime.capabilities.platformModes().none { it.id == mode }) return@launch
            runCatching {
                val result = opened.setMode(runtime.key, mode)
                val fresh = opened.capabilities(runtime.key)
                runtime.capabilities = fresh
                publishCapabilities(threadId, fresh)
                val actual = result.first
                if (!result.second && fresh.mode == mode) choices.saveDefault(thread, "mode", mode)
                if (result.second) _notice.value = "当前由主机代为确认权限"
                if (fresh.mode != mode && !result.second) _notice.value = "平台未确认该权限模式，已显示实际设置"
            }.onFailure { _notice.value = "切换权限模式失败：${it.message}" }
        }
    }

    fun setEffort(threadId: String, effort: String, report: (String) -> Unit) {
        val thread = threads.thread(threadId) ?: return
        scope.launch {
            val opened = ensureChannel() ?: return@launch report(unavailableMessage())
            val runtime = runtimes[threadId] ?: run { report("会话尚未就绪，请稍候"); return@launch }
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
            }.onFailure {
                val actual = withTimeoutOrNull(InitializationTimeouts.CAPABILITIES_MS) { runCatching { opened.capabilities(runtime.key) }.getOrNull() }
                if (actual != null) { runtime.capabilities = actual; publishCapabilities(threadId, actual) }
                report("平台未接受此档位，已保留原设置")
            }
        }
    }

    suspend fun viewedImage(threadId: String, id: String): ByteArray? {
        if (id.startsWith("local-")) return sentImages.read(id)
        val key = threads.thread(threadId)?.remoteSessionId ?: return null
        return runCatching { channel?.viewedImage(key, id) }.getOrNull()
    }

    fun loadModels(threadId: String, report: (String) -> Unit) {
        val thread = threads.thread(threadId) ?: return
        scope.launch {
            if (thread.isDraft) {
                prepareDraftSession(threadId, sourceForThread(thread))
                    .onSuccess { report("会话选项已更新") }
                    .onFailure { report("无法加载会话选项：${it.message ?: "未知错误"}") }
                return@launch
            }
            val opened = ensureChannel() ?: return@launch report(unavailableMessage())
            val runtime = openOrAttach(opened, thread, preparing = true) ?: return@launch report("无法加载可用模型")
            val caps = runCatching { opened.capabilities(runtime.key) }.getOrNull() ?: runtime.capabilities
            runtime.capabilities = caps
            runtime.confirmedRequestModel = requestModelFor(thread, caps)
            publishCapabilities(threadId, caps)
            report("会话选项已更新")
        }
    }

    /** 切换模型：全部走后端确认、能力刷新与推理等级恢复；失败回滚到最近一次确认成功的模型。 */
    fun setModel(threadId: String, model: String, report: (String) -> Unit) {
        val thread = threads.thread(threadId) ?: return
        if (thread.backend == AgentBackend.NONE) return report("先选择并下载一个 Agent")
        scope.launch {
            val result = modelSwitch.switchModel(threadId, model) { performModelSwitch(threadId, model) }
            result?.onFailure { error -> report(error.message ?: "切换模型失败，已恢复原模型") }
        }
    }

    private suspend fun performModelSwitch(threadId: String, target: String): Result<String> {
        val opened = ensureChannel() ?: return Result.failure(IllegalStateException(unavailableMessage()))
        val thread = threads.thread(threadId) ?: return Result.failure(IllegalStateException("对话不存在"))
        val runtime = runtimes[threadId] ?: run { reportAction("会话尚未就绪，请稍候"); return Result.failure(IllegalStateException("会话尚未就绪")) }
        val expected = sourceForOpen(thread)
        val previousRequest = runtime.confirmedRequestModel ?: requestModelFor(thread, runtime.capabilities)
        suspend fun refresh(): AgentSessionCapabilities =
            withTimeout(InitializationTimeouts.CAPABILITIES_MS) { opened.capabilities(runtime.key) }
        fun verifySource(candidate: AgentSessionCapabilities): AgentSessionCapabilities {
            if (!sourceMatches(expected, candidate)) error("后端未确认当前会话的模型来源，已取消切换")
            if (expected?.source == ModelSource.PROVIDER && !sourceModelConfirmed(thread, candidate)) {
                error("后端当前生效模型不属于所选服务商渠道")
            }
            return candidate
        }
        var caps = runtime.capabilities
        try {
            caps = verifySource(refresh())
            if (expected != null && caps.models.none { it.id == target }) {
                error("该模型不属于当前会话的模型来源")
            }
            if (!equivalentModel(thread, caps, target)) {
                val switched = withTimeout(InitializationTimeouts.MODEL_SWITCH_MS) { opened.setModel(runtime.key, target) }
                if (!switched) error("后端拒绝了模型切换")
                caps = verifySource(refresh())
                if (!equivalentModel(thread, caps, target)) error("后端未确认切换到 $target")
            }
            runtime.capabilities = caps
            runtime.confirmedRequestModel = target
            // 模型确定后恢复该模型对应的推理等级，再以最终能力确认权限模式和图片能力。
            val preferred = choices.preferred(thread, caps)
            if (preferred != null && preferred != caps.effort && caps.validEffort(preferred) != null) {
                runCatching {
                    withTimeout(InitializationTimeouts.CAPABILITIES_MS) { opened.setEffort(runtime.key, preferred) }
                    caps = verifySource(refresh())
                    runtime.capabilities = caps
                }.onFailure { _notice.value = "未能恢复该模型的推理等级，已显示平台当前档位" }
            }
            // 权限模式与图片能力以最终能力为准；若后端因模型变化调整了模式，不虚构仍生效。
            caps = verifySource(caps)
            if (!equivalentModel(thread, caps, target)) error("后端未确认 $target 仍在当前来源生效")
            publishCapabilities(threadId, caps)
            choices.saveDefault(thread, "model", target)
            if (caps.validEffort(caps.effort) != null) choices.remember(thread, caps)
            return Result.success(target)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            // 回滚到最近一次确认成功的请求；无论回滚是否成功都重新读取真实能力并更新界面。
            var rollbackNote = "已恢复原模型"
            if (previousRequest != null) {
                val rolled = runCatching {
                    withTimeout(InitializationTimeouts.MODEL_SWITCH_MS) { opened.setModel(runtime.key, previousRequest) }
                    refresh()
                }
                rolled.onSuccess { actual ->
                    runtime.capabilities = actual
                    runtime.confirmedRequestModel = previousRequest
                    publishCapabilities(threadId, actual)
                }.onFailure {
                    rollbackNote = "回滚结果未确认，已显示后端实际配置"
                    withTimeoutOrNull(InitializationTimeouts.CAPABILITIES_MS) { runCatching { opened.capabilities(runtime.key) }.getOrNull() }?.let { actual ->
                        runtime.capabilities = actual
                        runtime.confirmedRequestModel = requestModelFor(thread, actual)
                        publishCapabilities(threadId, actual)
                    }
                }
            }
            return Result.failure(IllegalStateException("${error.message ?: "切换模型失败"}，$rollbackNote"))
        }
    }

    // ── 后端检测、安装与登录 ─────────────────────────────────────────────────

    fun refreshBackends(refresh: Boolean = false) {
        scope.launch {
            val opened = ensureChannel()
            if (opened == null) { _notice.value = unavailableMessage(); return@launch }
            runCatching { opened.list(refresh = refresh) }
                .onSuccess { snapshot -> _snapshot.value = snapshot; threads.mergeAgentSessions(mergeableLive(snapshot.live)) }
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
                if (error is CancellationException) throw error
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
                    if (error is CancellationException) throw error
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
        _sourceModels.update { current -> current.filterKeys { !it.startsWith(view.backend + "/") } }
        if (view.backend.isNotBlank()) refreshOfficialAuth(view.backend)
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

    /** Claude Code / Codex 退出官方登录；其他 Agent 返回 unsupported，界面不会假装成功。 */
    fun logoutProvider(backend: String, provider: String = "") {
        scope.launch {
            val opened = ensureChannel() ?: return@launch
            runCatching { opened.logoutBackendProvider(backend, provider) }
                .onSuccess { view ->
                    _sourceModels.update { current -> current.filterKeys { !it.startsWith(backend + "/") } }
                    _authView.value = view.copy(state = "completed", message = if (view.error == null) "已退出登录" else "退出登录失败")
                    _notice.value = if (view.error == null) "已退出登录" else "退出登录未确认，请检查官方登录状态"
                    refreshBackends(refresh = true)
                    refreshOfficialAuth(backend)
                }
                .onFailure { _notice.value = "退出登录失败：${it.message}" }
        }
    }

    /** 读取官方登录状态（不受全局服务商绑定影响）。 */
    fun refreshOfficialAuth(backend: String) {
        scope.launch {
            val opened = ensureChannel() ?: return@launch
            runCatching { opened.authStatus(backend) }
                .onSuccess { view -> _officialAuth.update { current -> current + (backend to view) } }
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
