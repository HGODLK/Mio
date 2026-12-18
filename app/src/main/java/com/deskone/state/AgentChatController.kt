package com.deskone.state

import com.deskone.core.model.AgentBackend
import com.deskone.core.model.ChatThread
import com.deskone.core.model.MessageRole
import com.deskone.core.model.ChatMessage
import com.deskone.dsh.AgentAttachment
import com.deskone.dsh.AgentApiKeys
import com.deskone.dsh.AgentBackendAuthView
import com.deskone.dsh.AgentBackendsSnapshot
import com.deskone.dsh.AgentChannel
import com.deskone.dsh.AgentChannelPush
import com.deskone.dsh.AgentChannelTestResult
import com.deskone.dsh.AgentInstallProgress
import com.deskone.dsh.AgentModelChannels
import com.deskone.dsh.AgentQuestionAnswer
import com.deskone.dsh.AgentTranscript
import com.deskone.dsh.AgentTurnTarget
import com.deskone.dsh.DshClient
import com.deskone.dsh.DshRemoteException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * 外部 Agent（Claude Code / Codex / Antigravity 等）的会话与设置控制器。
 * 协议走 dsh-go-bridge 的 /dsh-go/v1/agent-backends 通道；会话属于 Host，断线只重新 attach，
 * 输入的结果未知时保持“未知”，绝不自动重发。
 */
class AgentChatController(
    private val scope: CoroutineScope,
    private val threads: ThreadRepository,
    private val engine: DshEngineSession,
) {
    private class Runtime(val key: String, val backendId: String) {
        var capabilities = com.deskone.dsh.AgentSessionCapabilities()
        var turn: AgentTurnTarget? = null
        var lastClientMessageId: String? = null
        var lastOutcome: String? = null
        var closedReason: String? = null
    }

    private val _activeThreadId = MutableStateFlow<String?>(null)
    val activeThreadId: StateFlow<String?> = _activeThreadId.asStateFlow()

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

    private var channel: AgentChannel? = null
    private var channelJob: Job? = null
    private val transcripts = ConcurrentHashMap<String, AgentTranscript>()
    private val runtimes = ConcurrentHashMap<String, Runtime>()
    private val keyToThread = ConcurrentHashMap<String, String>()

    init {
        scope.launch {
            engine.client.collectLatest { client -> bindClient(client) }
        }
    }

    private suspend fun bindClient(client: DshClient?) {
        channelJob?.cancel()
        channelJob = null
        channel?.let { runCatching { it.dispose() } }
        channel = null
        runtimes.clear()
        keyToThread.clear()
        transcripts.clear()
        if (client == null) return
        val opened = AgentChannel(client, scope)
        channel = opened
        channelJob = scope.launch { opened.pushes.collect { push -> onPush(push) } }
        scope.launch {
            runCatching { opened.list() }.onSuccess { snapshot ->
                _snapshot.value = snapshot
                threads.mergeAgentSessions(snapshot.live)
            }
        }
    }

    private fun ensureChannel(): AgentChannel? {
        channel?.takeIf { !it.isClosed() }?.let { return it }
        val client = engine.client.value ?: return null
        val opened = AgentChannel(client, scope)
        channel = opened
        channelJob?.cancel()
        channelJob = scope.launch { opened.pushes.collect { push -> onPush(push) } }
        return opened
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
            }
            is AgentChannelPush.Closed -> {
                val threadId = keyToThread.remove(push.key) ?: return
                runtimes[threadId]?.closedReason = push.reason
                val transcript = transcripts.getOrPut(threadId) { AgentTranscript() }
                transcript.applyEvent(JSONObject().put("type", "notice").put("level", "info").put("text", closedText(push.reason)))
                updateThread(threadId, transcript)
                if (_activeThreadId.value == threadId) _activeThreadId.value = null
            }
            is AgentChannelPush.InstallProgress -> {
                val progress = push.progress
                if (progress.backend.isNotEmpty()) {
                    _installProgress.update { it + (progress.backend to progress) }
                }
            }
            AgentChannelPush.Down -> onChannelDown()
        }
    }

    private fun closedText(reason: String): String = when (reason) {
        "ended" -> "会话已结束"
        "closed" -> "会话已关闭"
        else -> "会话已结束（$reason）"
    }

    /** 通道断开：会话还活在同一台 Host 上，重新 attach 拿回整份日志；不重发任何输入。 */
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
                    updateThread(threadId, transcript)
                }.onFailure { error ->
                    _notice.value = "重新接上会话失败：${error.message ?: "未知错误"}"
                }
            }
        }
    }

    private fun updateThread(threadId: String, transcript: AgentTranscript) {
        val thread = threads.thread(threadId) ?: return
        val messages = transcript.messages()
        val title = transcript.title?.takeIf { it.isNotBlank() } ?: thread.title
        threads.updateThread(threadId) { current ->
            current.copy(messages = messages, title = title, updatedAt = System.currentTimeMillis())
        }
    }

    private fun failThread(threadId: String, message: String) {
        if (_activeThreadId.value == threadId) _activeThreadId.value = null
        threads.appendMessage(
            threadId,
            ChatMessage(id = "agent-error-${System.nanoTime()}", role = MessageRole.ASSISTANT, error = message),
            persistNow = true,
        )
    }

    // ── 对话 ─────────────────────────────────────────────────────────────────

    fun send(threadId: String, rawText: String) {
        if (rawText.isBlank()) return
        val thread = threads.thread(threadId) ?: return
        if (thread.backend == AgentBackend.DSH) return
        _activeThreadId.value = threadId
        scope.launch {
            val opened = ensureChannel()
            if (opened == null) {
                failThread(threadId, "DSH 引擎未连接")
                return@launch
            }
            val runtime = runtimes[threadId] ?: openOrAttach(opened, thread) ?: return@launch
            val clientMessageId = UUID.randomUUID().toString()
            runtime.lastClientMessageId = clientMessageId
            try {
                val receipt = opened.submit(runtime.key, rawText, clientMessageId)
                if (receipt.accepted) {
                    runtime.lastOutcome = "accepted"
                } else {
                    runtime.lastOutcome = if (receipt.dropped) "dropped" else "refused"
                    failThread(threadId, "后端未受理：${receipt.reason ?: "原因未知"}")
                }
            } catch (error: DshRemoteException) {
                runtime.lastOutcome = "refused"
                failThread(threadId, "后端未受理：${error.message ?: error.code}")
            } catch (error: Throwable) {
                // 结果未知：不自动重发，界面提示用户。
                runtime.lastOutcome = "unknown"
                failThread(threadId, "发送结果未知，不会自动重发：${error.message ?: error.javaClass.simpleName}")
            }
        }
    }

    private suspend fun openOrAttach(opened: AgentChannel, thread: ChatThread): Runtime? {
        return try {
            val attachment = thread.remoteSessionId?.takeIf { it.isNotEmpty() }
                ?.let { key -> attachOrResume(opened, thread, key) }
                ?: opened.create(thread.backend.wire, threads.project(thread.projectId)?.guestPath)
            register(thread, attachment)
        } catch (error: Throwable) {
            failThread(thread.id, "打开外部 Agent 会话失败：${error.message ?: "未知错误"}")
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

    fun stop() {
        val threadId = _activeThreadId.value ?: return
        _activeThreadId.value = null
        val runtime = runtimes[threadId] ?: return
        scope.launch {
            val opened = ensureChannel() ?: return@launch
            runCatching { opened.cancel(runtime.key, runtime.turn) }.onFailure { error ->
                _notice.value = "停止结果不确定：${error.message ?: error.javaClass.simpleName}"
            }
        }
    }

    /** 审批卡：允许一次。外部 Agent 没有“交给其他客户端”，拒绝即 reject。 */
    fun approveGate(threadId: String, gateId: String) = respondPermission(threadId, gateId, "allow-once")

    fun denyGate(threadId: String, gateId: String) = respondPermission(threadId, gateId, "reject")

    private fun respondPermission(threadId: String, requestId: String, decision: String) {
        val runtime = runtimes[threadId]
        val transcript = transcripts[threadId]
        transcript?.applyEvent(
            JSONObject().put("type", "permission.settled").put("requestId", requestId)
                .put("outcome", if (decision == "reject") "rejected" else "allowed"),
        )
        transcript?.let { updateThread(threadId, it) }
        scope.launch {
            val opened = ensureChannel()
            if (opened == null) {
                _notice.value = "DSH 引擎未连接"
                return@launch
            }
            runCatching { opened.permission(runtime?.key.orEmpty(), requestId, decision) }.onFailure { error ->
                _notice.value = "审批提交失败：${error.message ?: error.javaClass.simpleName}"
            }
        }
    }

    fun answerQuestion(threadId: String, eventId: String, selected: List<String>, custom: String?) {
        val answer = AgentQuestionAnswer(selected = selected, custom = custom?.trim()?.takeIf { it.isNotEmpty() })
        answerQuestionInternal(threadId, eventId, listOf(answer))
    }

    fun rejectQuestion(threadId: String, eventId: String) = answerQuestionInternal(threadId, eventId, null)

    private fun answerQuestionInternal(threadId: String, eventId: String, answers: List<AgentQuestionAnswer>?) {
        val runtime = runtimes[threadId]
        val transcript = transcripts[threadId]
        transcript?.applyEvent(JSONObject().put("type", "question.settled").put("requestId", eventId))
        transcript?.let { updateThread(threadId, it) }
        scope.launch {
            val opened = ensureChannel()
            if (opened == null) {
                _notice.value = "DSH 引擎未连接"
                return@launch
            }
            runCatching { opened.question(runtime?.key.orEmpty(), eventId, answers) }.onFailure { error ->
                _notice.value = "回答提交失败：${error.message ?: error.javaClass.simpleName}"
            }
        }
    }

    fun renameThread(threadId: String, title: String) {
        val next = title.trim()
        if (next.isEmpty()) return
        threads.renameThread(threadId, next)
        val runtime = runtimes[threadId] ?: return
        scope.launch {
            val opened = ensureChannel() ?: return@launch
            runCatching { opened.rename(runtime.key, next) }.onFailure { error ->
                _notice.value = "改名失败：${error.message}"
            }
        }
    }

    /** 归档外部 Agent 会话：结束 Host 上的进程并在线程列表里隐藏。 */
    fun archiveThread(threadId: String) {
        val runtime = runtimes.remove(threadId)
        val transcript = transcripts.remove(threadId)
        runtime?.let { keyToThread.remove(it.key) }
        if (_activeThreadId.value == threadId) _activeThreadId.value = null
        if (runtime != null) {
            scope.launch {
                runCatching { ensureChannel()?.close(runtime.key) }.onFailure { error ->
                    _notice.value = "关闭会话失败：${error.message}"
                }
            }
        }
        threads.archiveThread(threadId)
    }

    // ── 后端检测、安装与登录 ─────────────────────────────────────────────────

    fun refreshBackends(refresh: Boolean = false) {
        scope.launch {
            val opened = ensureChannel()
            if (opened == null) {
                _notice.value = "DSH 引擎未连接"
                return@launch
            }
            runCatching { opened.list(refresh = refresh) }
                .onSuccess { snapshot ->
                    _snapshot.value = snapshot
                    threads.mergeAgentSessions(snapshot.live)
                }
                .onFailure { _notice.value = "读取外部 Agent 列表失败：${it.message ?: "未知错误"}" }
        }
    }

    fun installBackend(backend: String) {
        scope.launch {
            val opened = ensureChannel() ?: return@launch
            _busy.update { it + backend }
            _installProgress.update { it + (backend to AgentInstallProgress(backend = backend, stage = "starting")) }
            runCatching { opened.install(backend) }
                .onSuccess { result ->
                    _notice.value = if (result.ok) {
                        "$backend 安装完成"
                    } else {
                        "安装失败：${result.tail.lastOrNull() ?: "未知原因"}"
                    }
                    runCatching { opened.list(refresh = true) }.onSuccess { _snapshot.value = it }
                }
                .onFailure { _notice.value = "安装失败：${it.message ?: "未知错误"}" }
            _installProgress.update { it - backend }
            _busy.update { it - backend }
        }
    }

    fun refreshAuth(backend: String) {
        scope.launch {
            val opened = ensureChannel() ?: return@launch
            runCatching { opened.authStatus(backend) }
                .onSuccess { _authView.value = it }
                .onFailure { _notice.value = "读取登录状态失败：${it.message}" }
        }
    }

    fun loginBackend(backend: String, force: Boolean = false) {
        scope.launch {
            val opened = ensureChannel() ?: return@launch
            _busy.update { it + backend }
            runCatching { opened.loginBackend(backend, force = force) }
                .onSuccess { view ->
                    _authView.value = view
                    if (view.error != null) {
                        _notice.value = "登录失败：${view.tail.lastOrNull() ?: view.error}"
                    } else if (view.state != null) {
                        _notice.value = "登录状态：${view.state}"
                    }
                    runCatching { opened.list(refresh = true) }.onSuccess { _snapshot.value = it }
                }
                .onFailure { _notice.value = "登录失败：${it.message}" }
            _busy.update { it - backend }
        }
    }

    fun cancelLogin(backend: String, loginId: String) {
        scope.launch {
            val opened = ensureChannel() ?: return@launch
            runCatching { opened.cancelBackendLogin(backend, loginId) }.onSuccess { _authView.value = it }
                .onFailure { _notice.value = "取消登录失败：${it.message}" }
        }
    }

    fun submitLoginCode(backend: String, loginId: String, code: String) {
        scope.launch {
            val opened = ensureChannel() ?: return@launch
            runCatching { opened.submitBackendLoginCode(backend, loginId, code) }
                .onSuccess { _authView.value = it }
                .onFailure { _notice.value = "提交登录码失败：${it.message}" }
        }
    }

    fun logoutProvider(backend: String, provider: String) {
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
            runCatching { opened.apiKeys(backend) }
                .onSuccess { _apiKeys.update { keys -> keys + (backend to it) } }
                .onFailure { _notice.value = "读取 API Key 失败：${it.message}" }
        }
    }

    fun saveApiKey(backend: String, name: String, key: String, baseUrl: String? = null, model: String? = null) {
        if (key.isBlank() || name.isBlank()) {
            _notice.value = "请填写名称和 API Key"
            return
        }
        scope.launch {
            val opened = ensureChannel() ?: return@launch
            runCatching { opened.saveApiKey(backend, name.trim(), key.trim(), baseUrl, model) }
                .onSuccess { result ->
                    _apiKeys.update { it + (backend to result) }
                    _notice.value = "已保存 API Key"
                    refreshBackends(refresh = true)
                }
                .onFailure { _notice.value = "保存 API Key 失败：${it.message}" }
        }
    }

    fun useApiKey(backend: String, keyId: String?) {
        scope.launch {
            val opened = ensureChannel() ?: return@launch
            runCatching { opened.useApiKey(backend, keyId) }
                .onSuccess { result ->
                    _apiKeys.update { it + (backend to result) }
                    refreshBackends(refresh = true)
                }
                .onFailure { _notice.value = "切换 API Key 失败：${it.message}" }
        }
    }

    fun removeApiKey(backend: String, id: String) {
        scope.launch {
            val opened = ensureChannel() ?: return@launch
            runCatching { opened.removeApiKey(backend, id) }
                .onSuccess { result -> _apiKeys.update { it + (backend to result) } }
                .onFailure { _notice.value = "移除 API Key 失败：${it.message}" }
        }
    }

    fun refreshChannels() {
        scope.launch {
            val opened = ensureChannel() ?: return@launch
            runCatching { opened.channels() }
                .onSuccess { _channels.value = it }
                .onFailure { _notice.value = "读取模型渠道失败：${it.message}" }
        }
    }

    /** 保存一条渠道：endpoint 协议取 anthropic / openai / responses / gemini，models 用逗号分隔。 */
    fun saveChannel(id: String?, name: String, protocol: String, endpoint: String, key: String?, models: String) {
        if (name.isBlank() || endpoint.isBlank()) {
            _notice.value = "请填写渠道名称和地址"
            return
        }
        val modelList = models.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        scope.launch {
            val opened = ensureChannel() ?: return@launch
            runCatching { opened.saveChannel(id, name.trim(), mapOf(protocol to endpoint.trim()), modelList, key?.trim()?.takeIf { it.isNotEmpty() }) }
                .onSuccess {
                    _notice.value = "已保存模型渠道"
                    refreshChannels()
                }
                .onFailure { _notice.value = "保存模型渠道失败：${it.message}" }
        }
    }

    fun useChannel(channelId: String?, backend: String, on: Boolean) {
        scope.launch {
            val opened = ensureChannel() ?: return@launch
            runCatching { opened.channelUse(channelId, backend, on) }
                .onSuccess {
                    _notice.value = if (on) "已切换模型渠道" else "已恢复账号登录"
                    refreshChannels()
                    refreshBackends(refresh = true)
                }
                .onFailure { _notice.value = "切换模型渠道失败：${it.message}" }
        }
    }

    fun removeChannel(channelId: String) {
        scope.launch {
            val opened = ensureChannel() ?: return@launch
            runCatching { opened.channelRemove(channelId) }
                .onSuccess { _notice.value = "已移除模型渠道"; refreshChannels() }
                .onFailure { _notice.value = "移除模型渠道失败：${it.message}" }
        }
    }

    fun testChannel(channelId: String) {
        scope.launch {
            val opened = ensureChannel() ?: return@launch
            runCatching { opened.channelTest(channelId) }
                .onSuccess { _channelTest.value = it }
                .onFailure { _notice.value = "测试模型渠道失败：${it.message}" }
        }
    }

    fun clearNotice() {
        _notice.value = null
    }
}
