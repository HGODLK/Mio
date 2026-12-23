package com.mio.state.initialization

import com.mio.core.model.AgentBackend
import com.mio.core.model.ChatThread
import com.mio.core.model.ModelLabels
import com.mio.core.model.ModelSource
import com.mio.core.model.ModelSourceRef
import com.mio.core.storage.AppPreferences
import com.mio.dsh.AgentSessionCapabilities
import com.mio.engine.EngineHost
import com.mio.state.AgentChatController
import com.mio.state.ModelSourceCatalog
import com.mio.state.ModelSourceStore
import com.mio.state.ProviderController
import com.mio.state.SessionChoices
import com.mio.state.SettingsController
import com.mio.state.ThreadRepository
import com.mio.state.platformModes
import com.mio.state.validEffort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicLong

/**
 * 冷启动初始化状态机的唯一入口：按真实运行时→Host→后端→来源→会话→能力→偏好顺序推进，
 * 任何一步失败都停下并给出可重试原因；只有 Ready 才允许工作台显示和接收输入。
 */
class AgentInitializationController(
    private val scope: CoroutineScope,
    private val engineHost: EngineHost,
    private val agent: AgentChatController,
    private val threads: ThreadRepository,
    private val settings: SettingsController,
    private val providers: ProviderController,
    private val modelSources: ModelSourceStore,
    private val preferences: AppPreferences,
) {
    private val _state = MutableStateFlow<AgentInitializationState>(AgentInitializationState.Idle)
    val state: StateFlow<AgentInitializationState> = _state.asStateFlow()

    private val _options = MutableStateFlow<ResolvedSessionOptions?>(null)
    val options: StateFlow<ResolvedSessionOptions?> = _options.asStateFlow()

    /** 工作台首次淡入完成后置位；配置变更/Activity 重建不会重复播放启动遮罩。 */
    private val _revealed = MutableStateFlow(false)
    val revealed: StateFlow<Boolean> = _revealed.asStateFlow()

    /** 超过 10 秒仍未完成时才显示极简状态文字和取消入口。 */
    private val _slowHint = MutableStateFlow(false)
    val slowHint: StateFlow<Boolean> = _slowHint.asStateFlow()

    private var job: Job? = null
    private var slowJob: Job? = null
    private val generation = AtomicLong(0)

    private class InitFailure(message: String, val retryable: Boolean = true) : Exception(message)

    fun start() {
        if (_state.value is AgentInitializationState.Ready || job?.isActive == true) return
        launchInit()
    }

    fun retry() {
        if (_state.value !is AgentInitializationState.Failed && _state.value !is AgentInitializationState.ConfigurationRequired) return
        launchInit()
    }

    fun cancel() {
        if (job?.isActive != true) return
        generation.incrementAndGet()
        job?.cancel()
        slowJob?.cancel()
        _slowHint.value = false
        _state.value = AgentInitializationState.Failed("已取消初始化", retryable = true)
    }

    /** 主动退出时停下初始化；重新打开后从头走一次启动流程。 */
    internal fun shutdown() {
        generation.incrementAndGet()
        job?.cancel()
        slowJob?.cancel()
        _slowHint.value = false
        agent.setInitializationReady(false)
    }

    internal fun restart() {
        _revealed.value = false
        launchInit()
    }

    fun markRevealed() { _revealed.value = true }

    private fun launchInit() {
        val gen = generation.incrementAndGet()
        job?.cancel()
        slowJob?.cancel()
        _slowHint.value = false
        _state.value = AgentInitializationState.Idle
        slowJob = scope.launch {
            delay(InitializationTimeouts.SLOW_HINT_MS)
            if (gen == generation.get() && !isSettled(_state.value)) _slowHint.value = true
        }
        job = scope.launch {
            try {
                runInit(gen)
            } catch (error: CancellationException) {
                throw error
            } catch (error: InitFailure) {
                fail(gen, error.message ?: "初始化失败", error.retryable)
            } catch (error: Throwable) {
                fail(gen, error.message ?: "初始化失败", true)
            } finally {
                if (gen == generation.get()) {
                    slowJob?.cancel()
                    _slowHint.value = false
                }
            }
        }
    }

    private fun isSettled(state: AgentInitializationState): Boolean =
        state is AgentInitializationState.Ready || state is AgentInitializationState.Failed || state == AgentInitializationState.ConfigurationRequired

    private fun fail(gen: Long, reason: String, retryable: Boolean) {
        if (gen != generation.get()) return
        _slowHint.value = false
        _state.value = AgentInitializationState.Failed(reason, retryable)
    }

    private suspend fun runInit(gen: Long) {
        fun stage(state: AgentInitializationState) {
            if (gen == generation.get()) _state.value = state
        }
        fun checkpoint() {
            if (gen != generation.get()) throw CancellationException()
        }
        suspend fun <T> timed(ms: Long, label: String, block: suspend () -> T): T =
            withTimeoutOrNull(ms) { block() } ?: throw InitFailure("${label}超时（${ms / 1000} 秒）", true)

        // 1. 运行时完整性。
        stage(AgentInitializationState.PreparingRuntime)
        val initial = engineHost.readStatus() ?: throw InitFailure("无法读取运行时状态，请稍后重试", true)
        val firstRun = initial.installedVersion == null || initial.phase == "notInstalled"
        val runtimeTimeout = SessionOptionRules.runtimeTimeout(firstRun)
        engineHost.bootstrap()
        val boot = timed(runtimeTimeout, if (firstRun) "首次解包运行环境" else "启动运行时") {
            engineHost.bootstrapStatus.filter { it.done }.first()
        }
        if (boot.error != null) {
            throw InitFailure(boot.error, retryable = engineHost.status.value.bundledVersion != null)
        }
        val engine = timed(runtimeTimeout, "启动运行时") {
            engineHost.status.filter { it.ready || it.phase == "error" }.first()
        }
        if (!engine.ready) throw InitFailure(engine.error ?: engine.failureReason ?: "运行时未就绪", true)
        checkpoint()

        // 2. 连接 Agent Host。
        stage(AgentInitializationState.ConnectingHost)
        val host = timed(InitializationTimeouts.HOST_CONNECT_MS, "连接 Agent 主机") {
            agent.hostState.filter { it.phase == AgentChatController.HostPhase.CONNECTED || it.phase == AgentChatController.HostPhase.FAILED }.first()
        }
        if (host.phase == AgentChatController.HostPhase.FAILED) throw InitFailure(host.error ?: "连接 Agent 主机失败", true)
        checkpoint()

        // 3. 后端状态与已安装项。
        stage(AgentInitializationState.ResolvingBackend)
        timed(InitializationTimeouts.BACKEND_STATUS_MS + 2_000L, "读取后端状态") {
            agent.snapshotReady.filter { it }.first()
        }
        agent.hostState.value.let { state ->
            if (state.phase == AgentChatController.HostPhase.FAILED) throw InitFailure(state.error ?: "读取后端状态失败", true)
        }
        val snapshot = agent.snapshot.value
        val installedInfos = snapshot.backends.filter { it.installed && !it.stale }
        val installedBackends = AgentBackend.entries.filter { backend ->
            backend != AgentBackend.NONE && installedInfos.any { it.id == backend.wire }
        }
        var thread: ChatThread = threads.currentThread() ?: threads.thread(threads.selectedThreadId.value)
            ?: throw InitFailure("没有可用的对话线程", true)
        if (!thread.isDraft) {
            if (thread.backend == AgentBackend.NONE) throw InitFailure("当前会话没有 Agent 后端", false)
            if (installedInfos.none { it.id == thread.backend.wire }) {
                throw InitFailure("当前会话使用的 ${thread.backend.label} 尚未安装或不可用", true)
            }
        } else {
            val usable = thread.backend != AgentBackend.NONE && installedInfos.any { it.id == thread.backend.wire }
            if (!usable) {
                val fallback = installedBackends.firstOrNull { it == preferences.agentBackend } ?: installedBackends.firstOrNull()
                if (fallback == null) {
                    stage(AgentInitializationState.ConfigurationRequired)
                    return
                }
                threads.updateThread(thread.id) {
                    it.copy(
                        backend = fallback, prepared = false, remoteSessionId = null,
                        modelSource = null, modelChannelId = null, modelChannelName = null,
                    )
                }
                settings.selectAgentBackend(fallback)
                thread = threads.thread(thread.id) ?: thread
            }
        }
        checkpoint()

        // 4. 模型来源：Claude Code / Codex 按会话固定官方登录或指定服务商。
        stage(AgentInitializationState.ResolvingProvider)
        var sourceRef: ModelSourceRef? = null
        if (ModelSourceCatalog.supportsSource(thread.backend)) {
            if (thread.isDraft) {
                val channelsResult = agent.loadChannels()
                val channels = channelsResult.getOrNull() ?: agent.channels.value
                val candidates = ModelSourceCatalog.candidatesFor(thread.backend, channels.channels, providers.providers.value)
                val explicit = ModelSourceRef.fromThread(thread)
                val stored = modelSources.storedSource(thread.backend)
                val storedChannel = modelSources.selectedChannel(thread.backend)
                val wanted = explicit?.source ?: stored
                sourceRef = when {
                    explicit != null && explicit.source == ModelSource.OFFICIAL_LOGIN -> explicit
                    explicit != null && explicit.source == ModelSource.PROVIDER ->
                        ModelSourceCatalog.effectiveRef(thread.backend, ModelSource.PROVIDER, explicit.channelId, channels.channels, providers.providers.value)
                    wanted == ModelSource.PROVIDER ->
                        ModelSourceCatalog.effectiveRef(thread.backend, ModelSource.PROVIDER, storedChannel, channels.channels, providers.providers.value)
                    else -> ModelSourceCatalog.effectiveRef(thread.backend, stored, storedChannel, channels.channels, providers.providers.value)
                }
                if (sourceRef == null) {
                    // 明确选了服务商但没有兼容且可用的渠道，去设置页配置，不无限等待。
                    stage(AgentInitializationState.ConfigurationRequired)
                    return
                }
                if (sourceRef?.source == ModelSource.OFFICIAL_LOGIN) {
                    val auth = agent.officialAuthStatus(thread.backend.wire)
                    if (auth?.auth == "missing") {
                        stage(AgentInitializationState.ConfigurationRequired)
                        return
                    }
                } else {
                    sourceRef?.channelId?.let { modelSources.selectChannel(thread.backend, it) }
                }
                if (stored == null) modelSources.setSource(thread.backend, sourceRef?.source ?: ModelSource.OFFICIAL_LOGIN)
                threads.updateThread(thread.id) {
                    it.copy(modelSource = sourceRef?.source, modelChannelId = sourceRef?.channelId, modelChannelName = sourceRef?.channelName)
                }
                thread = threads.thread(thread.id) ?: thread
            } else {
                // 已有会话保持原来源；旧会话没有记录时沿用主机默认绑定。
                sourceRef = ModelSourceRef.fromThread(thread)
            }
        }
        checkpoint()

        // 5. 会话准备与真实能力。
        stage(AgentInitializationState.PreparingSession)
        stage(AgentInitializationState.ResolvingCapabilities)
        val caps: AgentSessionCapabilities = if (thread.isDraft) {
            val result = withTimeoutOrNull(InitializationTimeouts.SESSION_PREPARE_MS) {
                agent.prepareDraftSession(thread.id, sourceRef, InitializationTimeouts.SESSION_PREPARE_MS)
            } ?: throw InitFailure("准备会话超时（60 秒）", true)
            result.getOrElse { error ->
                val message = error.message ?: "无法准备会话"
                if (looksLikeAuthMissing(message)) {
                    stage(AgentInitializationState.ConfigurationRequired)
                    return
                }
                throw InitFailure(message, true)
            }
        } else {
            val result = withTimeoutOrNull(InitializationTimeouts.SESSION_PREPARE_MS) {
                agent.attachFormalSession(thread.id, InitializationTimeouts.SESSION_PREPARE_MS)
            } ?: throw InitFailure("恢复会话超时（60 秒）", true)
            result.getOrElse { error ->
                val message = error.message ?: "无法恢复会话"
                if (looksLikeAuthMissing(message)) {
                    stage(AgentInitializationState.ConfigurationRequired)
                    return
                }
                throw InitFailure(message, true)
            }
        }
        checkpoint()

        // 6. 偏好已由 prepareDraftSession 按模型→权限→推理顺序恢复；这里做最终校验并生成唯一解析结果。
        stage(AgentInitializationState.ApplyingPreferences)
        thread = threads.thread(thread.id) ?: thread
        val channelModels = agent.channelModelsFor(thread)
        val actualSource = caps.source
        if (sourceRef != null) {
            val sameKind = actualSource?.source == sourceRef.source
            val sameChannel = sourceRef.source != ModelSource.PROVIDER || actualSource?.channelId == sourceRef.channelId
            if (!sameKind || !sameChannel) throw InitFailure("模型来源校验失败：后端未确认所选来源", true)
        }
        val modelDisplay = ModelSourceCatalog.displayModelId(
            backend = thread.backend,
            capsModel = caps.model,
            options = caps.models,
            providerSource = sourceRef?.source == ModelSource.PROVIDER,
            channelModels = channelModels,
        )
        if (modelDisplay.isBlank()) throw InitFailure("后端没有报告可用模型", true)
        if (sourceRef?.source == ModelSource.PROVIDER) {
            val actuals = caps.models.mapNotNull { ModelSourceCatalog.actualModelOf(caps.models, it.id) }
            if (caps.models.isEmpty() || actuals.none { it == ModelLabels.extractModelId(modelDisplay) }) {
                throw InitFailure("模型来源校验失败：后端当前模型不属于所选服务商渠道", true)
            }
        }
        val modes = caps.platformModes()
        // 草稿的权限模式已由 prepareDraftSession 按“上次确认且当前仍支持”恢复；这里只做最终校验。
        // 不支持的旧偏好已在恢复阶段回退到平台默认，不会让初始化卡死；旧会话保持自身模式不被改写。
        val selectedPermission = SessionOptionRules.restorableMode(caps.mode, modes)
            ?: caps.mode?.takeIf { it.isNotBlank() && modes.isEmpty() }
        if (caps.mode != null && modes.isNotEmpty() && selectedPermission == null) {
            throw InitFailure("权限模式校验失败：平台当前模式 ${caps.mode} 不在可选列表", true)
        }
        val selectedReasoning = caps.effort?.takeIf { SessionOptionRules.reasoningSupported(it, caps.efforts) }
        if (caps.effort != null && caps.efforts.isNotEmpty() && selectedReasoning == null) {
            throw InitFailure("推理等级校验失败：平台当前档位 ${caps.effort} 不受支持", true)
        }
        val resolved = ResolvedSessionOptions(
            backendId = thread.backend.wire,
            providerId = sourceRef?.takeIf { it.source == ModelSource.PROVIDER }?.channelId,
            modelId = modelDisplay,
            modelDisplayName = providers.providers.value.find { it.id == sourceRef?.channelId }?.models
                ?.find { it.id == modelDisplay }?.displayName?.takeIf { it.isNotBlank() }
                ?: caps.models.find { it.id == caps.model }?.label?.takeIf { it.isNotBlank() && it != caps.model }
                ?: ModelLabels.display(modelDisplay),
            availableModels = caps.models,
            permissionModes = modes,
            selectedPermission = caps.mode,
            reasoningLevels = caps.efforts,
            selectedReasoning = caps.effort,
            supportsImages = caps.images != null,
            sessionKey = thread.remoteSessionId,
            threadId = thread.id,
            prepared = thread.isDraft,
            modelSource = sourceRef?.source ?: thread.modelSource,
            modelChannelId = sourceRef?.channelId ?: thread.modelChannelId,
            modelChannelName = sourceRef?.channelName ?: thread.modelChannelName,
        )
        checkpoint()
        _options.value = resolved
        slowJob?.cancel()
        _slowHint.value = false
        _state.value = AgentInitializationState.Ready(resolved)
        agent.setInitializationReady(true)
    }

    private fun looksLikeAuthMissing(message: String): Boolean =
        listOf("auth", "login", "credential", "登录", "凭据", "未认证", "authentication").any { message.contains(it, ignoreCase = true) }
}
