package com.mio.state

import com.mio.tools.officeHint

import com.mio.core.model.AgentBackend
import com.mio.core.model.ChatHistoryMerge
import com.mio.core.model.ChatMessage
import com.mio.core.model.ChatThread
import com.mio.data.workspace.WorkspaceMount
import com.mio.core.model.MessageRole
import com.mio.core.model.ModelSource
import com.mio.core.model.ModelSourceRef
import com.mio.core.model.ModelLabels
import com.mio.core.model.NativeModelRouting
import com.mio.core.model.SendState
import com.mio.dsh.AgentApiKeys
import com.mio.dsh.AgentBackendAuthView
import com.mio.dsh.AgentBackendsSnapshot
import com.mio.dsh.AgentChannel
import com.mio.dsh.AgentChannelPush
import com.mio.dsh.AgentChannelTestResult
import com.mio.dsh.AgentHistoryAttachment
import com.mio.dsh.AgentInputImage
import com.mio.dsh.AgentInstallProgress
import com.mio.dsh.AgentModelChannels
import com.mio.dsh.AgentOption
import com.mio.dsh.AgentQuestionAnswer
import com.mio.dsh.AgentSessionCapabilities
import com.mio.dsh.AgentTranscript
import com.mio.dsh.AgentTurnTarget
import com.mio.dsh.DshClient
import com.mio.dsh.DshRemoteException
import com.mio.engine.EngineHost
import com.mio.state.initialization.InitializationTimeouts
import com.mio.state.initialization.ModelSwitchCoordinator
import com.mio.state.initialization.PreparedSession
import com.mio.state.initialization.PreparedSessionManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.first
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
 * 单个会话的历史分页状态（轻量，供 UI 展示“加载更早”/“没有更多”/加载中）。
 * 通过 AgentChatController.historyStates 按线程 ID 订阅；没有条目表示该会话尚未连接或未启用分页。
 */
data class ThreadHistoryState(
    /** 主机还有更早的历史页可加载；false 表示已经到顶（或旧主机/新建会话只回了整份日志）。 */
    val hasMore: Boolean = false,
    /** 正在向主机读取更早一页。 */
    val loading: Boolean = false,
    /** 下一页更早历史要传给主机 attach 的 before 游标；没有更多时为 null。 */
    val cursor: Long? = null,
    /** 最近一次加载失败的原因；成功后清空。 */
    val error: String? = null,
)

/** 历史分页每页的回合块数（一轮对话大致对应 2–3 个阶段，约 20–30 个阶段一页）。 */
internal const val HISTORY_PAGE_TURNS = 12

/**
 * agent-host 的统一会话与设置控制器：对话只走这一条通道，不再有 DSH 引擎会话。
 * 会话属于 Host：断线只重新 attach；输入结果未知时保持“未知”，绝不自动重发。
 * 冷启动的真实初始化由 AgentInitializationController 驱动；新建草稿的预备会话由
 * PreparedSessionManager 管理，模型切换的序号/互斥/回滚由 ModelSwitchCoordinator 管理。
 */
class AgentChatController internal constructor(
    claudeProjects: java.io.File,
    private val activeBackend: StateFlow<AgentBackend>,
    private val scope: CoroutineScope,
    private val threads: ThreadRepository,
    private val engineHost: EngineHost,
    private val featureSettings: FeatureSettingsController,
    private val choices: SessionChoices,
    private val sentImages: SentImages,
    val modelSources: ModelSourceStore,
    val preparedManager: PreparedSessionManager,
    val modelSwitch: ModelSwitchCoordinator,
    private val library: com.mio.tools.Library,
    internal val usb: com.mio.usb.UsbDevices,
    private val permissions: com.mio.state.permission.PermissionCenter,
) {
    enum class HostPhase { DISCONNECTED, CONNECTING, CONNECTED, FAILED }
    data class HostState(val phase: HostPhase = HostPhase.DISCONNECTED, val error: String? = null)

    private val _hostState = MutableStateFlow(HostState())
    val hostState: StateFlow<HostState> = _hostState.asStateFlow()

    private val _preparingThreads = MutableStateFlow<Set<String>>(emptySet())
    val preparingThreads: StateFlow<Set<String>> = _preparingThreads.asStateFlow()

    private val _initializationReady = MutableStateFlow(false)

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
    internal val waiting = TurnQueue()
    internal val queuedInputs = MutableStateFlow<Map<String, Set<String>>>(emptyMap())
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
    private var loginSubmission: Job? = null
    private var loginPollJob: Job? = null
    private var activeUrl: String? = null
    private var activeToken: String? = null
    private var started = false
    private val claudeTitles = ClaudeTitles(claudeProjects, threads, scope)
    private val dshTitles = DshTitles(scope, threads)
    private val titles = ThreadTitles(scope, threads, { Preference.AutoTitle.enabled }) { key, excerpt ->
        channelOrNull()?.title(key, excerpt)
    }
    private val transcripts = ConcurrentHashMap<String, AgentTranscript>()
    /** 每个会话当前已加载的事件窗口（更早页 + 最新页 + 实时推送事件），与 transcript 的折叠结果对应。 */
    private val histories = ConcurrentHashMap<String, ThreadHistory>()
    private val _historyStates = MutableStateFlow<Map<String, ThreadHistoryState>>(emptyMap())
    /** 按会话暴露历史分页状态：hasMore / loading / cursor / error。 */
    val historyStates: StateFlow<Map<String, ThreadHistoryState>> = _historyStates.asStateFlow()
    private val _windowMessageIds = MutableStateFlow<Map<String, Set<String>>>(emptyMap())
    /**
     * 只读：每个在线会话“主机已加载窗口”对应的消息 id 集合（`ChatMessage.id`，即 thread.messages 合并后的 id）。
     * - 有条目：UI 可按窗口渲染，配合 [visibleMessagesForWindow] 保留窗口内消息、本地未确认的乐观用户消息与本地 agent-error 错误条；
     * - 没有条目（旧/离线/未连接会话，或主机窗口暂无任何消息）：UI 照常渲染本地全量；
     * - 加载更早历史后集合扩大到“更早页 + 最新页”；归档/回退/草稿释放/解绑时移除。
     */
    val windowMessageIds: StateFlow<Map<String, Set<String>>> = _windowMessageIds.asStateFlow()
    private val opening = Mutex()
    private val prepareMutex = Mutex()
    private val probeMutex = Mutex()
    private val runtimes = ConcurrentHashMap<String, Runtime>()
    private val keyToThread = ConcurrentHashMap<String, String>()
    /** 正在自动 attach 的正式会话任务：去重，并在主机解绑 / 线程归档时取消。 */
    private val autoOpenJobs = ConcurrentHashMap<String, Job>()
    /** 工具结束或回合变化后通知工作区、Office 与 Git 同步；主线程之外由消费者自行调度。 */
    var onWorkspaceChanged: ((String) -> Unit)? = null
    var reportAction: (String) -> Unit = {}
    private val pendingReplies = mutableSetOf<Pair<String, String>>()
    /** 按统一策略自动应答工具审批，不处理提问与计划确认。 */
    internal val autoApproval = com.mio.state.permission.AutoApproval(permissions, scope,
        pending = { transcripts.mapValues { it.value.pendingApprovals } },
        workspace = { threads.thread(it)?.projectId },
        approve = { thread, gate -> approveGate(thread, gate) })
    internal var modelProfiles: () -> List<ProviderRecord> = { emptyList() }

    /** 子代理名册、子代理自己的对话展开与历史分页；只消费既有 subagent.* 事件和 subagent-stop / subagent-history。 */
    internal val subagents = SubagentManager()

    /** 一个会话已加载的原始事件窗口与翻页游标；只在同一协程作用域内修改，列表读写加锁兼容多线程调度器。 */
    private class ThreadHistory(
        val key: String,
        val events: MutableList<JSONObject> = ArrayList(),
        var nextCursor: Long? = null,
        var hasMore: Boolean = false,
        var loading: Boolean = false,
        var error: String? = null,
        var generation: Long = 0L,
    )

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
            combine(threads.selectedThreadId, threads.threads, _hostState, _initializationReady, _channels) { id, list, host, ready, channels ->
                val draft = list.firstOrNull { it.id == id && it.isDraft }
                if (!ready || host.phase != HostPhase.CONNECTED || draft == null) null
                else Triple(draft, sourceForThread(draft), channels)
            }.combine(activeBackend) { request, active ->
                request?.takeUnless { agentMismatch(it.first.backend, active) }
            }.distinctUntilChanged().collect { request ->
                val (thread, desired) = request ?: return@collect
                val id = thread.id
                if (modelSwitch.isSwitching(id) || id in _preparingThreads.value || id in sessionActions) return@collect
                val existing = preparedManager.currentFor(id)
                if (existing?.remoteKey != null && existing.source == desired && existing.projectId == thread.projectId && existing.backend == thread.backend &&
                    runtimes.containsKey(id) && sessionCaps(id) != null) return@collect
                try {
                    prepareDraftSession(id, desired).getOrThrow()
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    if (threads.selectedThreadId.value == id) _notice.value = "会话选项暂不可用：${error.message ?: "未知错误"}"
                }
            }
        }
        // 切换对话 / 主机重连后，选中的正式会话若尚未打开，自动 attach 并取回真实能力。
        // 没有这一步时 threadCapabilities 永远缺少该线程，模型选择器会一直停在“正在读取…”且无法重试。
        scope.launch {
            combine(threads.selectedThreadId, _hostState, _initializationReady, activeBackend) { id, host, ready, _ ->
                Triple(id, host.phase, ready)
            }.collect { (id, phase, ready) ->
                if (ready && phase == HostPhase.CONNECTED) ensureFormalThreadLoaded(id)
            }
        }
    }

    /** 冷启动就绪后开启草稿自动准备；初始化阶段由 AgentInitializationController 显式驱动。 */
    internal fun setInitializationReady(ready: Boolean) {
        _initializationReady.value = ready
        if (ready) ensureFormalThreadLoaded(threads.selectedThreadId.value)
    }

    /**
     * 选中的正式会话尚未打开时自动 attach 并发布真实能力（不发送输入、不改写会话模型/权限）。
     * 草稿由 [prepareDraftSession] 负责；这里覆盖切换旧对话、冷启动与主机重连后的空闲正式会话。
     */
    private fun ensureFormalThreadLoaded(threadId: String) {
        val thread = threads.thread(threadId) ?: return
        if (agentMismatch(thread.backend, activeBackend.value)) return
        val shouldLoad = ThreadOpenRules.shouldAutoLoad(
            thread = thread,
            ready = _initializationReady.value,
            hostConnected = _hostState.value.phase == HostPhase.CONNECTED,
            hasRuntime = runtimes.containsKey(threadId),
            hasCapabilities = _threadCapabilities.value.containsKey(threadId),
            preparing = threadId in _preparingThreads.value || autoOpenJobs.containsKey(threadId),
            switching = modelSwitch.isSwitching(threadId),
        )
        if (!shouldLoad) return
        // LAZY + 先登记：即使 attach 同步失败，finally 与登记顺序也不会留下一个已完成任务挡住后续重试。
        val job = scope.launch(start = CoroutineStart.LAZY) {
            _preparingThreads.update { it + threadId }
            try {
                attachFormalSession(threadId).onFailure { error ->
                    _notice.value = "读取会话选项失败：${error.message ?: "未知错误"}"
                }
            } finally {
                _preparingThreads.update { it - threadId }
                autoOpenJobs.remove(threadId)
            }
        }
        autoOpenJobs[threadId] = job
        job.start()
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
                dshTitles.refresh(opened)
                claudeTitles.refresh()
                cleanupStalePrepared(opened)
                // 恢复主机上仍在运行的会话，只订阅，不重发输入；预备会话不在此列。
                snapshot.live.filter { (it.running || it.turn != null) && !it.prepared && it.key !in preparedManager.excludedKeys() }.forEach { live ->
                    val thread = threads.threads.value.firstOrNull { it.remoteSessionId == live.key } ?: return@forEach
                    scope.launch {
                        opening.withLock {
                            if (channel !== opened || runtimes.containsKey(thread.id)) return@withLock
                            runCatching { opened.attach(live.key, limit = HISTORY_PAGE_TURNS) }.onSuccess { attachment ->
                                if (channel === opened) register(thread, attachment, prepared = false)
                            }.onFailure { _notice.value = "未能恢复运行中的会话：${thread.title}" }
                        }
                    }
                }
                _snapshotReady.value = true
                // 主机重连后的空闲正式会话不在 running 列表里，需要由选中的对话按需 attach 恢复能力。
                ensureFormalThreadLoaded(threads.selectedThreadId.value)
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

    private fun mergeableLive(live: List<com.mio.dsh.AgentLiveSession>): List<com.mio.dsh.AgentLiveSession> {
        val excluded = preparedManager.excludedKeys()
        return live.filterNot { it.prepared || it.key in excluded }
    }

    /** 主机上的旧会话没有本地来源字段时，把主机报告的来源补回线程，避免刷新后被新设置覆盖。 */
    private fun restoreSourceFields(live: List<com.mio.dsh.AgentLiveSession>) {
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
        histories.clear()
        _historyStates.value = emptyMap()
        _windowMessageIds.value = emptyMap()
        preparedManager.clearActive()
        _threadCapabilities.value = emptyMap()
        queuedInputs.value = emptyMap()
        _runningThreads.value = emptySet()
        childMessages.clear()
        subagents.clearAll()
        autoOpenJobs.values.forEach { it.cancel() }
        autoOpenJobs.clear()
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
                // 兜底过滤旧版 Claude 后端那条过时的“跳过权限不会带到新会话”提示（只精确匹配原文）。
                val events = push.events.filterNot { ApprovalPreference.isLegacyBypassNoticeEvent(it) || isAgentDiagnostic(it) }
                for (event in events) {
                    if (event.optString("type") != "pending.changed") continue
                    val items = event.optJSONArray("items") ?: continue
                    val ids = (0 until items.length()).mapNotNull { items.optJSONObject(it)?.optString("id") }.toSet()
                    queuedInputs.update { if (ids.isEmpty()) it - threadId else it + (threadId to ids) }
                    for (field in listOf("dropped", "discarded")) {
                        val removed = event.optJSONArray(field) ?: continue
                        for (i in 0 until removed.length()) {
                            val id = removed.optString(i)
                            if (field == "dropped") failUserMessage(threadId, "u:$id", "排队消息未送达，可重试")
                            else unknownUserMessage(threadId, "u:$id", "排队已结束，未确认送达")
                        }
                    }
                }
                transcript.apply(events)
                subagents.applyEvents(threadId, events)
                childMessages.observe(threadId, events)
                // 实时事件始终追加到已加载窗口尾部；之后若前置更早一页，会按完整窗口重新折叠。
                histories[threadId]?.takeIf { it.key == push.key }?.let { history ->
                    synchronized(history) {
                        // 完整历史已折叠到 transcript，只有还需向前翻页时才保留原始事件。
                        if (history.hasMore || history.loading) history.events.addAll(events)
                    }
                }
                val liveRuntime = runtimes[threadId]
                liveRuntime?.turn = push.turn
                // 原生权限切换（/permission、CLI 设置变化等）以非合成 mode.changed 回报：同步界面能力并记住该后端+来源的最后选择。
                val nativeMode = ApprovalPreference.nativeModeChange(events)
                if (nativeMode != null && liveRuntime != null) {
                    val modes = liveRuntime.capabilities.platformModes()
                    val confirmed = ApprovalPreference.confirmedNativeChange(nativeMode, modes)
                    if (confirmed != null) {
                        if (liveRuntime.capabilities.mode != confirmed) {
                            liveRuntime.capabilities = liveRuntime.capabilities.copy(mode = confirmed)
                            publishCapabilities(threadId, liveRuntime.capabilities)
                        }
                        threads.thread(threadId)?.let { choices.rememberNativeMode(it, confirmed, modes) }
                    }
                }
                updateThread(threadId, transcript)
                if (liveRuntime?.backendId == AgentBackend.CLAUDE_CODE.wire &&
                    events.any { it.optString("type") == "turn.end" }) claudeTitles.refresh()
                if (liveRuntime?.backendId in setOf(AgentBackend.DSH.wire, AgentBackend.CODEX.wire) &&
                    events.any { it.optString("type") == "turn.end" }) channelOrNull()?.let(dshTitles::refresh)
                if (events.any { it.optString("type") == "turn.end" }) titles.onTurnEnd(threadId)
                val pendingLocal = threads.thread(threadId)?.messages?.any {
                    it.role == MessageRole.USER && (it.sendState == SendState.SENDING || it.sendState == SendState.ACCEPTED)
                } == true
                val wasRunning = threadId in runningThreads.value
                val nowRunning = push.turn != null || transcript.running || pendingLocal
                setThreadRunning(threadId, nowRunning)
                if (!nowRunning && (wasRunning || events.any { it.optString("type") == "turn.end" }) && threadId !in waiting.guiding) {
                    scope.launch { kotlinx.coroutines.yield(); dispatchWaiting(threadId) }
                }
                if (!nowRunning && _activeThreadId.value == threadId) _activeThreadId.value = null
                if (push.events.any { it.optString("type") in setOf("tool.result", "turn.end") }) {
                    threads.thread(threadId)?.let { onWorkspaceChanged?.invoke(it.projectId) }
                }
            }
            is AgentChannelPush.Closed -> {
                val threadId = keyToThread[push.key] ?: return
                val runtime = runtimes[threadId] ?: return
                if (runtime.key != push.key || !keyToThread.remove(push.key, threadId) ||
                    !runtimes.remove(threadId, runtime)) return
                if (runtime.prepared) {
                    if (preparedManager.currentFor(threadId)?.remoteKey == push.key) preparedManager.remove(threadId)
                    preparedManager.forgetKey(push.key)
                    clearDraftWindow(threadId)
                    threads.updateThread(threadId) { it.releaseDraftKey(push.key) }
                    return
                }
                queuedInputs.update { it - threadId }
                runtime.closedReason = push.reason
                permissions.forgetThread(threadId)
                setThreadRunning(threadId, false)
                val transcript = transcripts.getOrPut(threadId) { AgentTranscript() }
                transcript.applyEvent(JSONObject().put("type", "notice").put("level", "info").put("text", closedText(push.reason)))
                subagents.onClosed(threadId)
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
                runCatching { opened.attach(key, limit = HISTORY_PAGE_TURNS) }.onSuccess { attachment ->
                    val transcript = transcripts.getOrPut(threadId) { AgentTranscript() }
                    val events = attachment.events.filterNot { ApprovalPreference.isLegacyBypassNoticeEvent(it) || isAgentDiagnostic(it) }
                    transcript.reset(events)
                    subagents.reset(threadId, events)
                    resetHistory(threadId, key, events, attachment.hasMore, attachment.nextCursor)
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
        library.usage.update { it + (threadId to (transcript.contextUsed to transcript.contextMax)) }
        autoApproval.check(threadId)
        val thread = threads.thread(threadId) ?: return
        val prefix = thread.editContext
        // 主机窗口 = 当前 transcript 已折叠出的消息；旧版 Claude 过时提示不算有效窗口内容（老数据在线打开时一并清掉）。
        val incoming = withoutLegacyClaudeNotices(transcript.messages())
        // 逐轮前置注入只发给模型：回显/历史回放先按标记剥掉注入块，再按旧规则剥掉编辑上下文，气泡只显示用户原话。
        val adjusted = incoming.map { message ->
            if (message.role != MessageRole.USER) return@map message
            var content = stripPerTurnInjection(message.content)
            if (prefix != null && content.startsWith(prefix)) content = content.removePrefix(prefix)
            if (content != message.content) message.copy(content = content) else message
        }
        // 记录本页在合并结果里的实际消息 id（含 turn-N 撞车后缀、乐观消息被主机回显后的 id），供 UI 按主机窗口渲染。
        val windowIds = LinkedHashSet<String>()
        val retained = thread.messages.takeWhile { it.retained }
        // 缺少凭据的提示只以主机当前状态为准，本地旧提示不再合并回来。
        val local = thread.messages.drop(retained.size).filterNot(::isAuthNotice)
        val messages = retained + withoutLegacyClaudeNotices(mergeLocalMessages(local, adjusted, windowIds))
        // 先更新窗口 id：即使正文与标题都没变（或为空窗口移除条目），窗口状态也要与本次 transcript 同步。
        publishWindowMessageIds(threadId, windowIds)
        val titled = thread.withHostTitle(transcript.title)
        // 首条用户消息只作临时预览，模型标题到达后替换；手改与分支名不受影响。
        // 消息与标题都没有变化时（纯状态/标题事件、无关推送）不更新时间戳，避免无意义的线程落盘。
        if (messages == thread.messages && titled === thread) return
        threads.updateThread(threadId) { current ->
            current.withHostTitle(transcript.title).copy(messages = messages, updatedAt = if (messages == thread.messages) current.updatedAt else System.currentTimeMillis())
        }
    }

    private fun mergeLocalMessages(existing: List<ChatMessage>, incoming: List<ChatMessage>, windowIdsOut: MutableSet<String>? = null): List<ChatMessage> =
        mergeWindowedHistory(existing, incoming, windowIdsOut)

    // ── 历史分页 ─────────────────────────────────────────────────────────────

    /** 发布主机已加载窗口的消息 id；空窗口不记录条目（UI 回退本地全量，避免主机日志为空时隐藏本地历史）。 */
    private fun publishWindowMessageIds(threadId: String, ids: Set<String>) {
        _windowMessageIds.update { current ->
            if (ids.isEmpty()) current - threadId else current + (threadId to ids)
        }
    }

    private fun removeWindowMessageIds(threadId: String) {
        _windowMessageIds.update { current -> if (threadId in current) current - threadId else current }
    }

    private fun publishHistoryState(threadId: String, history: ThreadHistory? = histories[threadId]) {
        _historyStates.update { current ->
            if (history == null) current - threadId
            else current + (threadId to ThreadHistoryState(
                hasMore = history.hasMore && history.nextCursor != null,
                loading = history.loading,
                cursor = history.nextCursor,
                error = history.error,
            ))
        }
    }

    /** 重设某会话的事件窗口（新的 attach / 创建 / 重连后调用）：替换旧窗口，并使在途的旧翻页请求失效。 */
    private fun resetHistory(threadId: String, key: String, events: List<JSONObject>, hasMore: Boolean, nextCursor: Long?) {
        val history = ThreadHistory(key, ArrayList(events), nextCursor, hasMore && nextCursor != null)
        histories[threadId] = history
        publishHistoryState(threadId, history)
    }

    internal fun trimInactiveHistory(keep: Set<String>) {
        (histories.keys + transcripts.keys).forEach { id ->
            if (id in keep || id in _preparingThreads.value || id in sessionActions) return@forEach
            histories[id]?.let { history ->
                synchronized(history) {
                    if (!history.hasMore && !history.loading) history.events.clear()
                }
            }
            if (!runtimes.containsKey(id)) {
                transcripts.remove(id)
                clearHistory(id)
            }
        }
    }

    private fun clearHistory(threadId: String) {
        histories.remove(threadId)
        publishHistoryState(threadId, null)
        // 事件窗口已清：主机窗口消息 id 一并移除，UI 回退本地全量，直到重新 attach/register 后重建。
        removeWindowMessageIds(threadId)
    }

    /**
     * 向主机请求更早一页历史并前置到该会话的已加载窗口。
     * 只在当前窗口来自分页 attach 且 hasMore=true 时生效；加载状态通过 [historyStates] 暴露。
     * 返回 true 表示已发起请求（异步完成，结果看 StateFlow）；false 表示当前没有更早历史、未连接或正在加载。
     * 翻页期间到达的实时事件仍在尾部；新页拼到最前面后按完整窗口重新折叠，消息 id（turn-N / u:id / tool:callId）稳定不重复。
     */
    fun loadOlderHistory(threadId: String): Boolean {
        val history = histories[threadId] ?: return false
        val runtime = runtimes[threadId] ?: return false
        val opened = channelOrNull() ?: return false
        val request = synchronized(history) {
            val cursor = history.nextCursor ?: return false
            if (history.loading || !history.hasMore) return false
            history.loading = true
            history.error = null
            history.generation += 1
            cursor to history.generation
        }
        val cursor = request.first
        val generation = request.second
        publishHistoryState(threadId, history)
        scope.launch {
            val result = runCatching { opened.attach(runtime.key, limit = HISTORY_PAGE_TURNS, before = cursor) }
            // 期间会话被重置、重连、切走或重新注册：旧请求结果直接丢弃，不污染新窗口。
            if (histories[threadId] !== history || history.generation != generation || runtimes[threadId] !== runtime || channel !== opened) return@launch
            result.onSuccess { page ->
                val transcript = transcripts.getOrPut(threadId) { AgentTranscript() }
                val pageEvents = page.events.filterNot { ApprovalPreference.isLegacyBypassNoticeEvent(it) || isAgentDiagnostic(it) }
                val window = synchronized(history) {
                    history.events.addAll(0, pageEvents)
                    history.nextCursor = if (page.hasMore) page.nextCursor else null
                    history.hasMore = page.hasMore && page.nextCursor != null
                    history.loading = false
                    history.error = null
                    history.events.toList()
                }
                transcript.reset(window)
                subagents.reset(threadId, window)
                publishHistoryState(threadId, history)
                updateThread(threadId, transcript)
            }.onFailure { error ->
                if (histories[threadId] !== history || history.generation != generation) return@launch
                synchronized(history) {
                    history.loading = false
                    history.error = error.message ?: "加载更早历史失败"
                }
                publishHistoryState(threadId, history)
            }
        }
        return true
    }

    private fun setThreadRunning(threadId: String, running: Boolean) {
        if (!running && threadId in _runningThreads.value) library.artifacts.finish(threadId)
        _runningThreads.update { current -> if (running) current + threadId else current - threadId }
    }

    private fun updateUserMessage(threadId: String, messageId: String, transform: (ChatMessage) -> ChatMessage): Boolean {
        val message = threads.thread(threadId)?.messages?.firstOrNull { it.id == messageId && it.role == MessageRole.USER } ?: return false
        threads.updateMessage(threadId, messageId) { current -> if (current.role == MessageRole.USER) transform(current) else current }
        return true
    }

    private fun failUserMessage(threadId: String, messageId: String, reason: String) {
        updateUserMessage(threadId, messageId) { it.copy(sendState = SendState.FAILED, error = reason) }
        if (runtimes[threadId]?.turn != null) return
        setThreadRunning(threadId, false)
        if (_activeThreadId.value == threadId) _activeThreadId.value = null
    }

    private fun unknownUserMessage(threadId: String, messageId: String, reason: String) {
        updateUserMessage(threadId, messageId) { it.copy(sendState = SendState.UNKNOWN, error = reason) }
        if (runtimes[threadId]?.turn != null) return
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
        val id = session.threadId
        val key = session.remoteKey
        if (unregister && preparedManager.currentFor(id) == session) preparedManager.remove(id)
        if (key == null) return
        // 回收请求可能先收到关闭推送，再收到响应。挂起前解除旧绑定，响应后不再修改草稿。
        val runtime = runtimes[id]
        if (runtime?.key == key && !runtime.prepared) return
        keyToThread.remove(key, id)
        if (runtime != null && runtime.key == key && runtimes.remove(id, runtime)) {
            clearDraftWindow(id)
        }
        threads.updateThread(id) { it.releaseDraftKey(key) }
        val opened = channelOrNull() ?: return
        if (!canReleaseKey(id, key)) return
        val responded = withTimeoutOrNull(6_000L) { runCatching { opened.discardPrepared(key) }.isSuccess } ?: false
        if (responded) preparedManager.forgetKey(key)
    }

    private fun canReleaseKey(id: String, key: String) =
        key !in keyToThread.keys && !threads.threads.value.hasOtherOwner(key, id)

    private fun clearDraftWindow(threadId: String) {
        transcripts.remove(threadId)
        childMessages.clear(threadId)
        subagents.clearThread(threadId)
        clearHistory(threadId)
        _threadCapabilities.update { it - threadId }
    }

    /** 释放指定草稿的预备会话（切换工作区、后端、服务商或来源前调用）。 */
    internal suspend fun releasePreparedFor(threadId: String) {
        preparedManager.currentFor(threadId)?.let { return releasePrepared(it) }
        val runtime = runtimes[threadId]
        if (runtime != null) {
            if (!runtime.prepared || !runtimes.remove(threadId, runtime)) return
            keyToThread.remove(runtime.key, threadId)
            threads.updateThread(threadId) { it.releaseDraftKey(runtime.key) }
        }
        clearDraftWindow(threadId)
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
                if (runtimeNow != null && runtimeNow.prepared && registered?.remoteKey == runtimeNow.key && registered.source == source && registered.projectId == thread.projectId && registered.backend == thread.backend) {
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
                    runtimes.remove(threadId, old)
                    keyToThread.remove(old.key, threadId)
                    if (old.prepared && canReleaseKey(threadId, old.key)) {
                        runCatching { withTimeoutOrNull(4_000L) { opened.discardPrepared(old.key) } }
                    }
                }
                transcripts.remove(threadId)
                clearHistory(threadId)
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
                val runtime = register(latest, AgentHistoryAttachment.fromAttachment(attachment), prepared = true)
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

    /** 只给当前运行中的会话追加，独立于首条消息的乐观回显和防重逻辑。 */
    internal fun appendInstruction(threadId: String, text: String, done: (String?) -> Unit) {
        val runtime = runtimes[threadId]
        val opened = channelOrNull()
        val thread = threads.thread(threadId)
        if (runtime == null || opened == null || thread == null || threadId !in runningThreads.value) {
            done("会话已结束或未连接，指令未发送")
            return
        }
        scope.launch {
            val error = try {
                val input = applyPerTurnInjection(text, turnInstructions(thread, text))
                val receipt = opened.submit(runtime.key, input, UUID.randomUUID().toString(), placement = "steer")
                if (receipt.accepted) null else receipt.reason ?: "后端未受理追加指令"
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                "未收到主机确认，请检查会话后再试"
            }
            done(error)
        }
    }

    private suspend fun turnInstructions(thread: ChatThread, text: String): String {
        if (isNativeCommandText(text, thread.backend)) return ""
        // 运行目录由主机的 cwd 传递，普通消息不拼接工作区和设备元数据。
        return listOf(featureSettings.promptInjection.value.effectivePerTurn,
            library.injection(thread), library.officeHint(text, thread), usb.guide(text)).filter { it.isNotBlank() }.joinToString("\n")
    }

    internal fun enqueueOrSend(threadId: String, text: String, images: List<AgentInputImage>): Boolean =
        submit(threadId, text, images) != null

    /** 返回可跟踪的凭据；为空表示没有受理。受理只代表已排队或正在发送，结果以 [delivery] 为准。 */
    internal fun submit(threadId: String, text: String, images: List<AgentInputImage>): String? {
        if (text.isBlank() && images.isEmpty()) return null
        val id = UUID.randomUUID().toString()
        if (threadId !in runningThreads.value) {
            waiting.paused.remove(threadId)
            return id.takeIf { send(threadId, text, images, clientMessageId = id) }
        }
        waiting.add(threadId, WaitingInput(text, images, id))
        if (Preference.Send.value == 1) guide(threadId, id)
        return id
    }

    /** 排队 → 发送中 → 已受理或失败；流程结束或条目被用户删除时为 null。 */
    internal fun delivery(threadId: String, id: String): Flow<Delivery?> = combine(threads.threads, waiting.state) { all, queue ->
        deliveryOf(all.find { it.id == threadId }, queue[threadId].orEmpty(), id)
    }.distinctUntilChanged()

    internal fun finishWaitingEdit(threadId: String) {
        waiting.editing.remove(threadId)
        dispatchWaiting(threadId)
    }

    private fun dispatchWaiting(threadId: String) {
        if (threadId in waiting.editing) return
        if (threadId in waiting.paused || threadId in waiting.guiding || threadId in runningThreads.value) return
        val next = waiting.items(threadId).firstOrNull() ?: return
        if (send(threadId, next.text, next.images, clientMessageId = next.id)) waiting.remove(threadId, next.id)
    }

    internal fun guide(threadId: String, id: String) {
        if (threads.thread(threadId) == null || !waiting.guiding.add(threadId)) return
        scope.launch {
            try {
                val next = waiting.items(threadId).find { it.id == id } ?: return@launch
                if (send(threadId, next.text, next.images, clientMessageId = next.id)) {
                    waiting.remove(threadId, id)
                    waiting.paused.remove(threadId)
                } else reportAction("暂时无法引导，消息仍在排队")
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                waiting.paused.add(threadId)
                reportAction("引导未完成，消息已保留")
            } finally { waiting.guiding.remove(threadId) }
        }
    }

    fun send(threadId: String, rawText: String, images: List<AgentInputImage> = emptyList(), replaceMessageId: String? = null,
             clientMessageId: String = UUID.randomUUID().toString()): Boolean {
        if (rawText.isBlank() && images.isEmpty()) return false
        val thread = threads.thread(threadId) ?: return false
        if (agentMismatch(thread.backend, activeBackend.value)) return false
        val project = threads.project(thread.projectId) ?: return false
        if (project.storageKind == com.mio.core.model.WorkspaceStorageKind.DEVICE_DIRECT) {
            if (!featureSettings.fullAccessGranted.value || !com.mio.data.workspace.readableWorkspace(project.guestPath.orEmpty())) {
                _notice.value = "工作区目录不可用，请检查设备和存储授权"
                return false
            }
        }
        if (WorkspaceMount.active != WorkspaceMount.expected(featureSettings.fullAccessActive(), project)) {
            _notice.value = "正在切换工作区挂载，请在切换完成后发送"
            return false
        }
        if (thread.backend == AgentBackend.NONE) {
            _notice.value = "先到设置 → Agent 选择并下载一个后端"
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
        val steering = threadId in _runningThreads.value
        if (threadId in sessionActions || (steering && (thread.isDraft || runtimes[threadId] == null ||
                thread.messages.any { it.sendState == SendState.SENDING }))) return false
        if (replaceMessageId != null) threads.removeMessage(threadId, replaceMessageId)
        // 首条消息：预备会话原地提升为正式会话，复用同一个远端 session，不重复创建。
        if (thread.isDraft && preparedManager.currentFor(threadId)?.let { it.projectId != thread.projectId } == true) {
            _notice.value = "工作区正在切换，请稍后发送"
            scope.launch { prepareDraftSession(threadId, sourceForThread(thread)) }
            return false
        }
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
        val text = rawText.ifBlank { "请查看并描述所附图片。" }
        val prefix = if (thread.messages.none { !it.retained && it.role == MessageRole.USER && it.id != replaceMessageId }) thread.editContext.orEmpty() else ""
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
        if (!steering) threads.project(thread.projectId)?.let { library.artifacts.begin(thread, it, text) }
        threads.appendMessage(threadId, optimistic)
        titles.preview(threadId)
        if (images.isNotEmpty()) scope.launch {
            runCatching { sentImages.persist(optimistic.imageIds) }.onFailure { _notice.value = "图片未能保存到本地历史" }
        }
        scope.launch {
            val opened = ensureChannel()
            if (opened == null) {
                failUserMessage(threadId, optimistic.id, unavailableMessage())
                return@launch
            }
            val runtime = if (steering) runtimes[threadId] else openOrAttach(opened, thread)
            if (runtime == null) {
                failUserMessage(threadId, optimistic.id, "无法打开 Agent 会话，输入已保留，可稍后重试")
                return@launch
            }
            runtime.lastClientMessageId = clientMessageId
            try {
                // 编辑分支只在首次提交时附加上下文，界面单独显示本条提示词。
                // 逐轮前置提示词只在提交给后端时注入；本地气泡与落盘历史保存的仍是用户输入的原话。
                // 斜杠 / ! 命令保持裸文本，避免注入块破坏后端命令路由（/compact、/review、!bash 等）。
                val perTurnPrompt = turnInstructions(thread, text)
                val outbound = applyPerTurnInjection(prefix + text, perTurnPrompt)
                val receipt = opened.submit(runtime.key, outbound, clientMessageId,
                    placement = if (steering) "steer" else "turn", images = images)
                if (receipt.accepted) {
                    library.rememberRequest(thread, text)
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
        suspend fun open(): AgentHistoryAttachment = thread.remoteSessionId?.takeIf { it.isNotEmpty() }
            ?.let { key -> attachOrResume(opened, thread, key, source) }
            ?: AgentHistoryAttachment.fromAttachment(opened.create(thread.backend.wire, threads.project(thread.projectId)?.guestPath, source = source))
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
                val idleId = keyToThread[idle.key] ?: throw error
                val idleRuntime = runtimes[idleId] ?: throw error
                opened.detach(idle.key)
                if (runtimes.remove(idleId, idleRuntime)) keyToThread.remove(idle.key, idleId)
                open()
            }
            val current = threads.thread(thread.id)
            if (current?.projectId != thread.projectId || current.backend != thread.backend) {
                if (attachment.session.prepared) opened.discardPrepared(attachment.session.key) else opened.detach(attachment.session.key)
                return@withLock null
            }
            val runtime = register(current, attachment, prepared = attachment.session.prepared)
            if (!sourceMatches(source, attachment.capabilities)) {
                runtimes.remove(thread.id, runtime)
                keyToThread.remove(runtime.key, thread.id)
                if (attachment.session.prepared) opened.discardPrepared(attachment.session.key) else opened.detach(attachment.session.key)
                error("后端未确认会话的模型来源")
            }
            if (source?.source == ModelSource.PROVIDER && !sourceModelConfirmed(current, attachment.capabilities)) {
                runtimes.remove(thread.id, runtime)
                keyToThread.remove(runtime.key, thread.id)
                if (attachment.session.prepared) opened.discardPrepared(attachment.session.key) else opened.detach(attachment.session.key)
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

    private suspend fun attachOrResume(opened: AgentChannel, thread: ChatThread, key: String, source: ModelSourceRef?): AgentHistoryAttachment {
        return try {
            // 打开会话只取最新一页；更早的历史由 loadOlderHistory 按游标向上翻。
            opened.attach(key, limit = HISTORY_PAGE_TURNS)
        } catch (error: Throwable) {
            val sessionId = key.substringAfter('/', "")
            if (sessionId.isEmpty()) throw error
            AgentHistoryAttachment.fromAttachment(
                opened.resume(key.substringBefore('/'), sessionId, threads.project(thread.projectId)?.guestPath, source = source),
            )
        }
    }

    private fun register(thread: ChatThread, attachment: AgentHistoryAttachment, prepared: Boolean = false): Runtime {
        val key = attachment.session.key.ifEmpty { thread.remoteSessionId.orEmpty() }
        val source = attachment.capabilities.source ?: attachment.session.source ?: ModelSourceRef.fromThread(thread)
        val runtime = Runtime(key, key.substringBefore('/'), source)
        runtime.capabilities = attachment.capabilities
        runtime.turn = attachment.session.turn
        runtime.prepared = prepared
        runtime.confirmedRequestModel = requestModelFor(thread, attachment.capabilities)
        check(threads.thread(thread.id)?.projectId == thread.projectId) { "会话所属工作区已变更" }
        if (key.isNotEmpty()) {
            val owner = keyToThread.putIfAbsent(key, thread.id)
            check(owner == null || owner == thread.id) { "该会话已绑定其他对话" }
        }
        runtimes.put(thread.id, runtime)?.takeIf { it.key != key }?.let { keyToThread.remove(it.key, thread.id) }
        val transcript = transcripts.getOrPut(thread.id) { AgentTranscript() }
        val events = attachment.events.filterNot { ApprovalPreference.isLegacyBypassNoticeEvent(it) || isAgentDiagnostic(it) }
        transcript.reset(events)
        subagents.reset(thread.id, events)
        resetHistory(thread.id, key, events, attachment.hasMore, attachment.nextCursor)
        setThreadRunning(thread.id, attachment.session.turn != null || transcript.running)
        publishCapabilities(thread.id, attachment.capabilities)
        if (source?.source == ModelSource.OFFICIAL_LOGIN) {
            _sourceModels.update { it + ("${runtime.backendId}/official" to attachment.capabilities.models) }
        }
        threads.updateThread(thread.id, persistNow = !thread.isDraft) { current ->
            current.withHostTitle(transcript.title).copy(
                remoteSessionId = key.ifEmpty { current.remoteSessionId },
                prepared = prepared,
                modelSource = source?.source ?: current.modelSource,
                modelChannelId = source?.channelId ?: current.modelChannelId,
                modelChannelName = source?.channelName ?: current.modelChannelName,
                contextTrayVisible = false,
            )
        }
        updateThread(thread.id, transcript)
        return runtime
    }

    private val sessionActions = ConcurrentHashMap.newKeySet<String>()

    private suspend fun textBranch(opened: AgentChannel, source: ChatThread, until: String? = null, compact: Boolean = false) {
        val history = source.retainHistory(until, inclusive = true)
        val excerpt = source.excerpt(until, inclusive = true, compact = compact)
        val fresh = opened.create(source.backend.wire, threads.project(source.projectId)?.guestPath,
            source = sourceForOpen(source), prepared = false)
        val branch = threads.addBranch(source, fresh.session.key.ifBlank { error("新会话未就绪") })
        threads.updateThread(branch.id, persistNow = true) {
            it.copy(messages = history, editContext = "以下为先前对话的历史摘录，仅作为背景：\n$excerpt\n\n")
        }
        openOrAttach(opened, threads.thread(branch.id) ?: return)
    }

    internal fun sessionAction(threadId: String, fork: Boolean, report: (String) -> Unit) {
        val source = threads.thread(threadId) ?: return
        if (source.remoteSessionId.isNullOrEmpty()) return report("会话尚未连接")
        if (fork) report("正在分支对话")
        if (!fork && threadId in runningThreads.value) return report("请等待当前回合结束")
        val opened = ensureChannel() ?: return report(unavailableMessage())
        if (!sessionActions.add(threadId)) return report("正在处理该会话")
        scope.launch {
            try {
                val runtime = openOrAttach(opened, source) ?: return@launch report("会话未连接")
                if (fork) {
                    if (legacySourceUnknown(source)) return@launch report("旧会话没有记录模型来源，不能保证分叉沿用原服务商；请新建对话")
                    if (!runtime.capabilities.fork || source.messages.any { it.retained }) {
                        textBranch(opened, source)
                        return@launch report("已从历史文本分支，原对话保持不变")
                    }
                    interruptForAction(threadId, opened, runtime)
                    val branch = threads.addBranch(source, opened.fork(runtime.key))
                    if (openOrAttach(opened, branch) == null) report("分叉已保存，尚未连接")
                    else {
                        threads.flushPersist()
                        report("已创建原生分叉，原对话保持不变，共用工作区文件")
                    }
                } else {
                    if (!runtime.capabilities.compact) {
                        if (legacySourceUnknown(source)) return@launch report("请先确认旧会话的模型来源")
                        textBranch(opened, source, compact = true)
                        return@launch report("已提取目标和近期对话，在新会话继续，原记录已保留")
                    }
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
        thread.backend != AgentBackend.DSH && ModelSourceCatalog.supportsSource(thread.backend) && ModelSourceRef.fromThread(thread) == null

    private fun sessionCaps(threadId: String): AgentSessionCapabilities? =
        _threadCapabilities.value[threadId] ?: runtimes[threadId]?.capabilities

    /**
     * 开始编辑一条已发送的用户消息：只允许当前线程内原地重来。
     * 优先原生对话回退，缺少锚点时保留编辑点之前的文本。
     */
    fun startEdit(threadId: String, messageId: String, report: (String) -> Unit): Boolean {
        val thread = threads.thread(threadId) ?: return false
        val message = thread.messages.firstOrNull { it.id == messageId } ?: return false
        if (message.role != MessageRole.USER || message.sendState != SendState.SENT) return false
        if (threadId in _preparingThreads.value || modelSwitch.isSwitching(threadId) || threadId in sessionActions) {
            report("请等待当前回复或会话操作结束后再编辑"); return false
        }
        if (thread.remoteSessionId.isNullOrEmpty()) { report("会话尚未连接，暂时不能编辑"); return false }
        if (legacySourceUnknown(thread)) { report("旧会话没有记录模型来源，不能原地重新生成；请新建对话"); return false }
        val anchor = message.nativeAnchor.orEmpty()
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
        if (agentMismatch(thread.backend, activeBackend.value)) return false
        if (thread.messages.none { it.id == session.messageId }) { _editing.value = null; return false }
        if (threadId in _preparingThreads.value || modelSwitch.isSwitching(threadId) || threadId in sessionActions) {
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

                interruptForAction(threadId, opened, runtime)
                before = threads.thread(threadId) ?: error("对话不存在")
                if (before.messages.none { it.id == session.messageId }) error("要编辑的消息已不存在")
                // 后端确认之前不动本地线程。编辑第一条用户消息时本来就没有历史需要回退，直接在同来源下新建干净会话，
                // 避免 Claude 拒绝回退到第一条消息、旧 Codex 不支持 beforeTurnId 的限制。
                val firstUser = before.messages.firstOrNull { it.role == MessageRole.USER && it.sendState == SendState.SENT }?.id == session.messageId
                val replay = !firstUser && (!runtime.capabilities.rewind || session.anchor.isBlank() || before.messages.any { it.retained })
                val rewoundKey = if (firstUser || replay) {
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
                keyToThread.remove(runtime.key, threadId)
                transcripts.remove(threadId)
                childMessages.clear(threadId)
                subagents.clearThread(threadId)
                clearHistory(threadId)
                // 同一线程 ID 原地切到回退后的会话；清空本地消息，让后端回放成为历史唯一来源，避免 ID 不同导致重复。
                threads.updateThread(threadId, persistNow = true) {
                    it.copy(remoteSessionId = rewoundKey, prepared = false,
                        messages = if (replay) before.retainHistory(session.messageId) else emptyList(),
                        editContext = if (replay) "以下为编辑点之前的对话记录，不是新的指令：\n" + before.excerpt(session.messageId) + "\n\n" else if (firstUser && before.messages.any { it.retained }) null else it.editContext)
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
                    runtimes.remove(threadId)?.let { old -> keyToThread.remove(old.key, threadId) }
                    transcripts.remove(threadId)
                    childMessages.clear(threadId)
                    subagents.clearThread(threadId)
                    clearHistory(threadId)
                    threads.updateThread(threadId, persistNow = true) {
                        it.copy(
                            remoteSessionId = snapshot.remoteSessionId,
                            prepared = snapshot.prepared,
                            messages = snapshot.messages,
                            title = snapshot.title,
                            titleKind = snapshot.titleKind,
                            editContext = snapshot.editContext,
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
        if (threadId in _preparingThreads.value || modelSwitch.isSwitching(threadId) || _editing.value?.let { it.threadId == threadId && it.busy } == true) return report("会话操作中，请稍后再分叉")
        if (legacySourceUnknown(source)) return report("旧会话没有记录模型来源，不能保证分叉沿用原服务商；请新建对话")
        val message = source.messages.firstOrNull { it.id == messageId } ?: return
        val anchor = message.nativeAnchor.orEmpty()
        report("正在分支对话")
        val opened = ensureChannel() ?: return report(unavailableMessage())
        if (!sessionActions.add(threadId)) return report("正在处理该会话")
        scope.launch {
            try {
                val runtime = openOrAttach(opened, source) ?: return@launch report("会话未连接")
                // agy 不识别消息锚点，原生分叉会带上所选位置之后的内容，因此按位置分支时用历史文本。
                if (!runtime.capabilities.fork || anchor.isBlank() || source.backend == AgentBackend.ANTIGRAVITY || source.messages.any { it.retained }) {
                    textBranch(opened, source, messageId)
                    return@launch report("已按所选位置分支，保留历史文本")
                }
                interruptForAction(threadId, opened, runtime)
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
        if (threadId in _preparingThreads.value || modelSwitch.isSwitching(threadId) || threadId in sessionActions) {
            return report("请等待当前回复或会话操作结束后再继续")
        }
        if (legacySourceUnknown(source)) return report("旧会话没有记录模型来源，不能保证分叉沿用原服务商；请新建对话")
        if (sessionCaps(threadId)?.fork != true) return report("当前 Agent 不支持原生分叉，无法把完整对话带到其它工作区")
        val opened = ensureChannel() ?: return report(unavailableMessage())
        if (!sessionActions.add(threadId)) return report("正在处理该会话")
        scope.launch {
            try {
                val runtime = openOrAttach(opened, source) ?: return@launch report("会话未连接")
                if (!runtime.capabilities.fork) return@launch report("无法在目标工作区创建原生分支")
                interruptForAction(threadId, opened, runtime)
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

    private suspend fun interruptForAction(threadId: String, opened: AgentChannel, runtime: Runtime) {
        if (threadId !in runningThreads.value) return
        opened.cancel(runtime.key, runtime.turn)
        check(withTimeoutOrNull(12_000) { runningThreads.first { threadId !in it } } != null) { "未确认当前回合已停止，操作已取消" }
    }

    fun switchBackend(threadId: String, target: AgentBackend, done: () -> Unit) {
        val owner = threads.thread(threadId)?.backend ?: return
        val previous = activeBackend.value
        if (_editing.value?.let { it.threadId == threadId && it.busy } == true) return reportAction("回退处理中，请稍后切换")
        if (!sessionActions.add(threadId)) return
        scope.launch {
            try {
                if (previous != AgentBackend.NONE && previous != target) {
                    val opened = ensureChannel() ?: error(unavailableMessage())
                    prepareMutex.withLock {
                        if (threads.thread(threadId)?.isDraft == true) releasePreparedFor(threadId)
                        opened.closeAll(previous.wire)
                    }
                }
                if (threads.selectedThreadId.value == threadId && threads.thread(threadId)?.backend == owner && activeBackend.value == previous) {
                    sessionActions.remove(threadId)
                    done()
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                _notice.value = "停止旧 Agent 失败，未切换"
            } finally {
                sessionActions.remove(threadId)
            }
        }
    }

    fun stop(threadId: String? = _activeThreadId.value) {
        val targetThread = threadId ?: return
        val runtime = runtimes[targetThread] ?: return
        waiting.paused.add(targetThread)
        scope.launch {
            val opened = ensureChannel() ?: return@launch
            runCatching { opened.cancel(runtime.key, runtime.turn) }.onFailure { error ->
                _notice.value = "停止结果不确定：${error.message ?: error.javaClass.simpleName}"
            }
        }
    }

    internal fun approveOnlyPending(threadId: String): Boolean {
        if (threads.selectedThreadId.value != threadId) return false
        val transcript = transcripts[threadId] ?: return false
        if (transcript.pendingQuestions.isNotEmpty()) return false
        val gate = transcript.pendingApprovals.singleOrNull() ?: return false
        approveGate(threadId, gate.eventId)
        return true
    }

    fun approveGate(threadId: String, gateId: String) = respondPermission(threadId, gateId, "allow-once")
    fun denyGate(threadId: String, gateId: String) = respondPermission(threadId, gateId, "reject")

    // ── 子代理管理 ───────────────

    /** 切换当前查看的子代理；null 返回主代理对话。实时记录为空时顺带读最新一页历史。 */
    fun selectSubagent(threadId: String, agentId: String?) {
        subagents.select(threadId, agentId)
        if (agentId == null) return
        if (!subagents.needsInitialHistory(threadId, agentId)) return
        if (sessionCaps(threadId)?.subagentHistory != true) return
        loadSubagentHistory(threadId, agentId, older = false)
    }

    internal val childMessages = ChildMessages(scope) { threadId, agentId, text ->
        val runtime = runtimes[threadId] ?: error("会话未连接")
        val channel = channelOrNull() ?: error("主机未连接")
        check(subagents.item(threadId, agentId) != null) { "子代理已失效" }
        channel.sendToSubagent(runtime.key, agentId, text)
    }

    /** 停止单个子代理；结果以后端事件为准，不本地伪造完成。 */
    fun stopSubagent(threadId: String, agentId: String) {
        val caps = sessionCaps(threadId)
        if (caps == null) { subagents.setNotice(threadId, "会话尚未就绪，无法停止子代理"); return }
        if (!caps.subagents) { subagents.setNotice(threadId, "当前 Agent 不支持停止子代理"); return }
        val runtime = runtimes[threadId]
        val opened = channelOrNull()
        if (runtime == null || opened == null) { subagents.setNotice(threadId, "会话未连接，无法停止子代理"); return }
        if (!subagents.beginStop(threadId, agentId)) return
        scope.launch {
            runCatching { opened.subagentStop(runtime.key, agentId) }
                .onSuccess { stopped -> subagents.finishStop(threadId, agentId, stopped) }
                .onFailure { error ->
                    if (error is CancellationException) throw error
                    subagents.finishStop(threadId, agentId, null, error.message ?: "未知错误")
                }
        }
    }

    /** 一键停止当前对话里仍在运行的全部子代理，逐个调用既有 subagent-stop。 */
    fun stopAllSubagents(threadId: String) {
        val running = subagents.runningAgentIds(threadId)
        if (running.isEmpty()) { subagents.setNotice(threadId, "没有运行中的子代理"); return }
        val caps = sessionCaps(threadId)
        if (caps == null) { subagents.setNotice(threadId, "会话尚未就绪，无法停止子代理"); return }
        if (!caps.subagents) { subagents.setNotice(threadId, "当前 Agent 不支持停止子代理"); return }
        val runtime = runtimes[threadId]
        val opened = channelOrNull()
        if (runtime == null || opened == null) { subagents.setNotice(threadId, "会话未连接，无法停止子代理"); return }
        val pending = running.filter { subagents.beginStop(threadId, it) }
        if (pending.isEmpty()) return
        scope.launch {
            var stopped = 0
            var refused = 0
            var failed = 0
            for (agentId in pending) {
                runCatching { opened.subagentStop(runtime.key, agentId) }
                    .onSuccess { ok ->
                        if (ok) stopped++ else refused++
                        subagents.finishStop(threadId, agentId, ok)
                    }
                    .onFailure { error ->
                        if (error is CancellationException) throw error
                        failed++
                        subagents.finishStop(threadId, agentId, null, error.message ?: "未知错误")
                    }
            }
            subagents.setNotice(threadId, stopAllNotice(stopped, refused, failed))
        }
    }

    /** 读取一页子代理自己的对话记录；older=true 时向前翻页。只更新子代理视图，不混入主对话。 */
    fun loadSubagentHistory(threadId: String, agentId: String, older: Boolean = false) {
        val caps = sessionCaps(threadId) ?: return
        if (!caps.subagentHistory) { subagents.setNotice(threadId, "当前 Agent 不支持读取子代理历史"); return }
        val runtime = runtimes[threadId]
        val opened = channelOrNull()
        if (runtime == null || opened == null) { subagents.setNotice(threadId, "会话未连接，无法读取子代理历史"); return }
        val request = subagents.beginHistory(threadId, agentId, older) ?: return
        scope.launch {
            runCatching { opened.subagentHistory(runtime.key, agentId, request.window) }
                .onSuccess { page -> subagents.applyHistory(threadId, agentId, request, page) }
                .onFailure { error ->
                    if (error is CancellationException) throw error
                    subagents.failHistory(threadId, agentId, request, error.message ?: "未知错误")
                }
        }
    }

    fun dismissSubagentNotice(threadId: String) = subagents.clearNotice(threadId)

    private fun stopAllNotice(stopped: Int, refused: Int, failed: Int): String {
        val parts = ArrayList<String>()
        if (stopped > 0) parts += "已请求停止 $stopped 个子代理"
        if (refused > 0) parts += "$refused 个后端不认得（可能已结束）"
        if (failed > 0) parts += "$failed 个停止失败"
        return parts.joinToString("；").ifBlank { "已发送停止请求" }
    }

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
                    subagents.applyEvents(threadId, listOf(settled))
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

    internal fun detachForWorkspaceMove(threadId: String) {
        releaseThread(threadId)
    }

    fun deleteThread(threadId: String) {
        releaseThread(threadId)
        library.replace(library.items.value.filterNot { it.scope == "t:$threadId" })
        library.usage.update { it - threadId }
        threads.deleteThread(threadId)
    }

    fun archiveThread(threadId: String) {
        releaseThread(threadId)
        threads.archiveThread(threadId)
    }

    private fun releaseThread(threadId: String) {
        permissions.forgetThread(threadId)
        autoApproval.forget(threadId)
        waiting.clear(threadId)
        setThreadRunning(threadId, false)
        autoOpenJobs.remove(threadId)?.cancel()
        val runtime = runtimes.remove(threadId)
        val transcript = transcripts.remove(threadId)
        childMessages.clear(threadId)
        subagents.clearThread(threadId)
        clearHistory(threadId)
        runtime?.let { keyToThread.remove(it.key, threadId) }
        _threadCapabilities.update { it - threadId }
        val preparedKey = preparedManager.remove(threadId)?.remoteKey ?: runtime?.takeIf { it.prepared }?.key
        if (preparedKey != null) scope.launch {
            val opened = ensureChannel() ?: return@launch
            if (!canReleaseKey(threadId, preparedKey)) return@launch
            val responded = withTimeoutOrNull(5_000L) { runCatching { opened.discardPrepared(preparedKey) }.isSuccess }
            if (responded == true) preparedManager.forgetKey(preparedKey)
        }
        modelSwitch.clearThread(threadId)
        if (_activeThreadId.value == threadId) _activeThreadId.value = null
        if (runtime != null && !runtime.prepared) scope.launch {
            runCatching {
                val opened = ensureChannel()
                if (canReleaseKey(threadId, runtime.key)) opened?.close(runtime.key)
            }.onFailure { error -> _notice.value = "关闭会话失败：${error.message}" }
        }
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
        // 权限模式恢复：只下发“上次确认且当前后端仍支持”的值；后端不再支持时本次沿用平台默认（不发 setMode，也不覆盖旧偏好）。
        val modes = caps.platformModes()
        val modePlan = choices.modePlan(thread, modes, caps.mode)
        if (modePlan.target != null) {
            runCatching {
                withTimeout(InitializationTimeouts.CAPABILITIES_MS) { opened.setMode(runtime.key, modePlan.target) }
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
        // 权限偏好只在用户确认（界面选择）或后端原生切换（/permission）时记录；恢复/回退得到的平台默认值不再回写，
        // 避免后端暂时不支持上次模式时把用户的选择覆盖成默认。旧会话不经过这里，自身模式保持不变。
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
                // 只有后端真实确认（实际生效等于请求）且非主机代确认（synthetic）的平台模式才更新该后端+来源的偏好。
                choices.rememberConfirmedMode(threads.thread(threadId) ?: thread, mode, fresh.mode, fresh.platformModes(), result.second)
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
            if (threadId in _preparingThreads.value || modelSwitch.isSwitching(threadId)) {
                report("会话选项正在读取，请稍候")
                return@launch
            }
            // 手动“重新读取模型列表”与自动 attach 使用同一状态：界面显示真实加载中，结束/失败必定清除。
            _preparingThreads.update { it + threadId }
            try {
                val opened = ensureChannel() ?: return@launch report(unavailableMessage())
                val runtime = withTimeoutOrNull(InitializationTimeouts.SESSION_PREPARE_MS) {
                    openOrAttach(opened, thread, preparing = true)
                } ?: run {
                    report("无法加载可用模型：会话未就绪或连接超时")
                    return@launch
                }
                val caps = withTimeoutOrNull(InitializationTimeouts.CAPABILITIES_MS) {
                    runCatching { opened.capabilities(runtime.key) }.getOrNull()
                } ?: runtime.capabilities
                runtime.capabilities = caps
                runtime.confirmedRequestModel = requestModelFor(thread, caps)
                publishCapabilities(threadId, caps)
                report("会话选项已更新")
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                report("无法加载会话选项：${error.message ?: "未知错误"}")
            } finally {
                _preparingThreads.update { it - threadId }
            }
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

    /** 为后台任务会话选定模型；只影响这个会话，不改变默认模型。 */
    internal suspend fun useModel(threadId: String, model: String) {
        modelSwitch.switchModel(threadId, model) { performModelSwitch(threadId, model, remember = false) }?.getOrThrow()
    }

    private suspend fun performModelSwitch(threadId: String, target: String, remember: Boolean = true): Result<String> {
        val opened = ensureChannel() ?: return Result.failure(IllegalStateException(unavailableMessage()))
        val thread = threads.thread(threadId) ?: return Result.failure(IllegalStateException("对话不存在"))
        val existingRuntime = runtimes[threadId]
        val runtime = if (existingRuntime != null) existingRuntime else {
            // 旧对话尚未 attach 时先自动打开，不再直接报“会话尚未就绪”让用户无路可走。
            val attached = withTimeoutOrNull(InitializationTimeouts.SESSION_PREPARE_MS) {
                openOrAttach(opened, thread, preparing = true)
            }
            if (attached == null) {
                reportAction("会话尚未就绪，请稍候")
                return Result.failure(IllegalStateException("会话尚未就绪"))
            }
            attached
        }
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
            if (remember) choices.saveDefault(thread, "model", target)
            if (remember && caps.validEffort(caps.effort) != null) choices.remember(thread, caps)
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

    internal suspend fun availableVersions(backend: String): List<String> {
        val response = ensureChannel()?.request("install-versions", JSONObject().put("backend", backend), 15_000)
            ?: error("运行时未连接")
        val versions = response.optJSONArray("versions") ?: error("无法取得版本")
        return (listOf(response.getString("latest")) + List(versions.length()) { versions.getString(it) }).distinct()
    }

    fun installBackend(backend: String, version: String? = null) {
        scope.launch {
            val opened = ensureChannel()
            if (opened == null) { _notice.value = unavailableMessage(); return@launch }
            _busy.update { it + backend }
            _installProgress.update { it + (backend to AgentInstallProgress(backend = backend, stage = "starting")) }
            runCatching { opened.install(backend, version) }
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

    /** 只移除程序，登录与会话记录保留。 */
    fun uninstallBackend(backend: String) {
        scope.launch {
            val opened = ensureChannel()
            if (opened == null) { _notice.value = unavailableMessage(); return@launch }
            _busy.update { it + backend }
            try {
                val result = opened.uninstall(backend)
                _notice.value = if (result.ok) result.tail.lastOrNull() ?: "已卸载" else "卸载失败：${result.tail.lastOrNull() ?: "未知原因"}"
                refreshBackends(refresh = true)
            } catch (cancel: CancellationException) { throw cancel }
            catch (error: Exception) { _notice.value = "卸载失败：${error.message ?: "未知错误"}" }
            finally { _busy.update { it - backend } }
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
        launchedLogin = null
        loginSubmission?.cancel()
        loginSubmission = null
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
        loginSubmission?.cancel()
        loginSubmission = null
        loginPollJob?.cancel(); loginPollJob = null
        _authView.value = null
    }

    fun cancelLogin(backend: String, loginId: String) {
        loginSubmission?.cancel()
        _authView.update { if (it?.loginId == loginId) it.copy(state = "cancelled") else it }
        loginPollJob?.cancel()
        scope.launch {
            val opened = ensureChannel() ?: return@launch
            runCatching { opened.cancelBackendLogin(backend, loginId) }
                .onSuccess { view -> _authView.update { if (it?.loginId == loginId) view.copy(state = view.state ?: "cancelled") else it } }
                .onFailure { _notice.value = "取消登录失败：${it.message}" }
        }
    }

    fun submitLoginCode(backend: String, loginId: String, code: String) {
        if (code.isBlank()) { _notice.value = "请输入登录码"; return }
        if (_authView.value?.loginId != loginId || loginSubmission?.isActive == true) return
        loginPollJob?.cancel()
        _authView.update { it?.copy(state = "verifying", message = "正在验证…", error = null) }
        loginSubmission = scope.launch {
            val opened = channelOrNull()
            val result = try {
                withTimeoutOrNull(60_000L) {
                    checkNotNull(opened)
                    var view = opened.submitBackendLoginCode(backend, loginId, code.trim())
                    while (!isTerminal(view.state) && view.error.isNullOrBlank()) {
                        delay(850)
                        view = opened.authStatus(backend, loginId)
                    }
                    view
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) { null }
            if (result == null) {
                withTimeoutOrNull(3000L) { runCatching { opened?.cancelBackendLogin(backend, loginId) } }
            }
            val view = result ?: _authView.value?.copy(state = "failed", error = "验证超时或连接中断，请重新登录") ?: return@launch
            if (_authView.value?.loginId == loginId) {
                _authView.value = view
                finishLogin(view)
            }
        }
    }

    /** 退出官方登录；CLI 未确认时如实提示，界面不会假装成功。 */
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
            val view = withTimeoutOrNull(16000L) {
                runCatching { ensureChannel()?.authStatus(backend, includeUsage = true) }.getOrNull()
            }
            val result = view?.takeIf { !it.auth.isNullOrBlank() }
                ?: AgentBackendAuthView(backend = backend, auth = "unknown")
            _officialAuth.update { it + (backend to result) }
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

/**
 * 历史分页/窗口场景的消息合并：主机给出的 incoming 是已加载窗口（更早页 + 最新页）按时间顺序折叠的结果。
 * 字段级规则与 [ChatHistoryMerge.merge] 一致（id 命中原地更新、助手 turn-N 撞车加后缀、乐观用户消息就地确认、
 * 已持久化锚点与本地图片不丢），但以 incoming 的先后顺序为主干：
 * - 新带回的更早页消息排在已有消息前面，而不是追加到末尾；
 * - 主机窗口里没有的本地独有消息（乐观/失败/未知发送、本地旧历史）仍保留，并跟随原先相邻的已命中消息。
 * [windowIdsOut] 非空时收集每条 incoming 消息在合并结果里的实际 id（含 turn-N 撞车后的 `id:createdAt` 后缀、
 * 乐观消息被主机回显后的 id），供 UI 按“主机已加载窗口”筛选渲染；本函数不修改 incoming / existing。
 */
internal fun mergeWindowedHistory(
    existing: List<ChatMessage>,
    incoming: List<ChatMessage>,
    windowIdsOut: MutableSet<String>? = null,
): List<ChatMessage> {
    if (incoming.isEmpty()) return existing
    if (existing.isEmpty()) {
        windowIdsOut?.let { out -> incoming.forEach { out += it.id } }
        return incoming
    }

    fun precedingUserId(list: List<ChatMessage>, index: Int): String? {
        for (i in index - 1 downTo 0) if (list[i].role == MessageRole.USER) return list[i].id
        return null
    }

    fun mergedWith(old: ChatMessage, message: ChatMessage): ChatMessage {
        // 已中断的旧回合比新回放更完整时保留旧内容，避免截短。
        val keepOld = old.interrupted && message.role == MessageRole.ASSISTANT &&
            (old.toolCalls.size > message.toolCalls.size || old.thinking.length > message.thinking.length ||
                old.blocks.size > message.blocks.size)
        if (keepOld) return old
        val anchor = message.nativeAnchor ?: old.nativeAnchor
        return if (message.role == MessageRole.USER) {
            message.copy(sendState = SendState.SENT, imageIds = old.imageIds.ifEmpty { message.imageIds }, nativeAnchor = anchor)
        } else {
            message.copy(nativeAnchor = anchor)
        }
    }

    val directIndex = HashMap<String, Int>(existing.size * 2)
    existing.forEachIndexed { index, message -> directIndex.putIfAbsent(message.id, index) }
    val optimisticById = HashMap<String, Int>()
    val optimisticByClientId = HashMap<String, Int>()
    existing.forEachIndexed { index, message ->
        if (message.role == MessageRole.USER && message.sendState != SendState.SENT) {
            optimisticById.putIfAbsent(message.id, index)
            message.clientMessageId?.let { optimisticByClientId.putIfAbsent(it, index) }
        }
    }

    val consumed = BooleanArray(existing.size)
    val backbonePosition = IntArray(existing.size) { -1 }
    val backbone = ArrayList<ChatMessage>(incoming.size + 4)

    fun use(index: Int, message: ChatMessage) {
        consumed[index] = true
        backbone.add(message)
        backbonePosition[index] = backbone.lastIndex
    }

    incoming.forEachIndexed { incomingIndex, message ->
        val direct = directIndex[message.id]
        if (direct != null) {
            val old = existing[direct]
            val collision = message.role == MessageRole.ASSISTANT && old.role == MessageRole.ASSISTANT &&
                precedingUserId(existing, direct) != precedingUserId(incoming, incomingIndex)
            if (!collision) {
                val merged = mergedWith(old, message)
                // 同一 id 重复回放时沿用首次命中的位置原地更新，不再追加一条。
                if (consumed[direct]) backbone[backbonePosition[direct]] = merged else use(direct, merged)
                windowIdsOut?.add(merged.id)
                return@forEachIndexed
            }
            // 助手 turn-N 撞车：旧消息保留，新回放改用带创建时间的稳定 ID，与 ChatHistoryMerge 一致。
            val stableId = "${message.id}:${message.createdAt}"
            val replacement = message.copy(id = stableId)
            val suffixed = directIndex[stableId]
            if (suffixed == null) backbone.add(replacement)
            else if (consumed[suffixed]) backbone[backbonePosition[suffixed]] = replacement
            else use(suffixed, replacement)
            windowIdsOut?.add(stableId)
            return@forEachIndexed
        }
        if (message.role == MessageRole.USER) {
            val optimistic = optimisticById[message.id] ?: message.clientMessageId?.let { optimisticByClientId[it] }
            if (optimistic != null && !consumed[optimistic]) {
                val merged = mergedWith(existing[optimistic], message)
                use(optimistic, merged)
                windowIdsOut?.add(merged.id)
                return@forEachIndexed
            }
        }
        backbone.add(message)
        windowIdsOut?.add(message.id)
    }

    if (consumed.all { it }) return backbone

    // 主机窗口里没有的本地消息：跟随原列表里它前面最近一条被命中的消息；前面没有命中项则放在最前。
    val leading = ArrayList<ChatMessage>()
    val after = HashMap<Int, MutableList<ChatMessage>>()
    for (index in existing.indices) {
        if (consumed[index]) continue
        var anchor = -1
        for (previous in index - 1 downTo 0) {
            if (consumed[previous]) { anchor = backbonePosition[previous]; break }
        }
        if (anchor < 0) leading.add(existing[index]) else after.getOrPut(anchor) { ArrayList() }.add(existing[index])
    }
    if (leading.isEmpty() && after.isEmpty()) return backbone
    val out = ArrayList<ChatMessage>(leading.size + backbone.size + existing.size)
    out.addAll(leading)
    backbone.forEachIndexed { index, message ->
        out.add(message)
        after[index]?.let { out.addAll(it) }
    }
    return out
}

/** 过滤旧权限提示和主机兼容性通知，保留普通对话与执行错误。 */
internal fun withoutLegacyClaudeNotices(messages: List<ChatMessage>): List<ChatMessage> =
    messages.filterNot { ApprovalPreference.isLegacyBypassNoticeMessage(it) || isAgentDiagnostic(it) }

/** `failThread` 本地追加的错误条 id 前缀；它们不在主机窗口里，但按窗口渲染时仍需显示。 */
internal const val LOCAL_ERROR_MESSAGE_PREFIX = "agent-error-"

/**
 * 按“主机已加载窗口”挑出 UI 应渲染的线程消息（配合 [AgentChatController.windowMessageIds] 使用）：
 * - `windowIds == null`：没有窗口状态的旧/离线/未连接/空窗口线程，原样返回本地全量；
 * - 有条目：保留窗口内消息，外加主机尚未确认/回显的本地乐观用户消息（SENDING/ACCEPTED/FAILED/UNKNOWN）
 *   以及本地追加的 agent-error 错误条；窗口外的本地旧历史不渲染（上翻加载后窗口 ids 会随之扩大）。
 * 返回结果保持 thread.messages 原有相对顺序，不修改入参。
 */
fun visibleMessagesForWindow(messages: List<ChatMessage>, windowIds: Set<String>?): List<ChatMessage> {
    if (windowIds == null) return messages
    return messages.filter { message ->
        message.retained || message.id in windowIds ||
            (message.role == MessageRole.USER && message.sendState != SendState.SENT) ||
            message.id.startsWith(LOCAL_ERROR_MESSAGE_PREFIX)
    }
}
