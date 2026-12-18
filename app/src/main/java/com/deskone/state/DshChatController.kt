package com.deskone.state

import com.deskone.core.model.ChatMessage
import com.deskone.core.model.GateStatus
import com.deskone.core.model.MessageRole
import com.deskone.core.model.QuestionGateState
import com.deskone.core.model.QuestionOptionState
import com.deskone.dsh.ApprovalDecision
import com.deskone.dsh.ApprovalRequest
import com.deskone.dsh.DshTranscript
import com.deskone.dsh.HostEvent
import com.deskone.dsh.QuestionAnswer
import com.deskone.dsh.SessionStreamItem
import com.deskone.dsh.UserQuestionRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/** DSH 会话控制器：只通过 DSH 引擎发送用户原文，并把 follow 事件折叠成界面消息。 */
class DshChatController(
    private val scope: CoroutineScope,
    private val threads: ThreadRepository,
    private val engine: DshEngineSession,
    /** 权限模式为"完全访问"时返回 true，审批请求直接放行。 */
    private val autoApprove: () -> Boolean = { false },
) {
    private val _activeThreadId = MutableStateFlow<String?>(null)
    val activeThreadId: StateFlow<String?> = _activeThreadId.asStateFlow()

    private val transcripts = ConcurrentHashMap<String, DshTranscript>()
    private val watchers = ConcurrentHashMap<String, Job>()
    private val pendingApprovals = ConcurrentHashMap<String, ApprovalRequest>()
    private val approvalThreads = ConcurrentHashMap<String, String>()
    private val pendingQuestions = ConcurrentHashMap<String, UserQuestionRequest>()
    private val questionThreads = ConcurrentHashMap<String, String>()

    init {
        scope.launch {
            engine.hostEvents.collect { event -> onHostEvent(event) }
        }
        scope.launch {
            threads.selectedThreadId.collect { threadId ->
                val thread = threads.thread(threadId) ?: return@collect
                if (thread.backend == com.deskone.core.model.AgentBackend.DSH && thread.remoteSessionId != null) ensureWatcher(thread.id, thread.remoteSessionId)
            }
        }
    }

    fun send(threadId: String, rawText: String) {
        if (rawText.isBlank()) return
        val thread = threads.thread(threadId) ?: return
        _activeThreadId.value = threadId
        val title = if (thread.title == "新对话" || thread.title.isBlank()) deriveTitle(rawText) else thread.title
        if (title != thread.title) threads.updateThread(threadId) { it.copy(title = title, contextTrayVisible = false) }

        scope.launch {
            val api = engine.api.value
            if (api == null) {
                failThread(threadId, engine.error.value ?: "DSH 引擎未连接")
                return@launch
            }
            try {
                val sessionId = thread.remoteSessionId ?: createRemoteSession(thread)
                ensureWatcher(threadId, sessionId)
                engine.applyModelToSession(sessionId).onFailure { /* 模型选择失败不阻止发送 */ }
                api.prompt(sessionId = sessionId, text = rawText)
            } catch (error: Throwable) {
                failThread(threadId, "发送失败：${error.message ?: error.javaClass.simpleName}")
            }
        }
    }

    private suspend fun createRemoteSession(thread: com.deskone.core.model.ChatThread): String {
        val api = engine.api.value ?: error("DSH 引擎未连接")
        val project = threads.project(thread.projectId)
        val workspaceId = project?.workspaceId
        val cwd = if (workspaceId == null) project?.guestPath ?: "/root/workspace" else null
        val created = api.createSession(workspaceId = workspaceId, cwd = cwd)
        threads.updateThread(thread.id, persistNow = true) {
            it.copy(remoteSessionId = created.sessionId, backend = com.deskone.core.model.AgentBackend.DSH, contextTrayVisible = false)
        }
        engine.refreshSessions()
        return created.sessionId
    }

    private fun ensureWatcher(threadId: String, sessionId: String) {
        val existing = watchers[threadId]
        if (existing?.isActive == true) return
        val transcript = transcripts.getOrPut(threadId) { DshTranscript() }
        val job = scope.launch {
            val api = engine.api.value ?: return@launch
            api.watchSession(sessionId).collect { item ->
                when (item) {
                    is SessionStreamItem.Snapshot -> transcript.applySnapshot(item.snapshot, resync = transcript.cursor >= 0)
                    is SessionStreamItem.Event -> {
                        transcript.applyEvent(item.event)
                        if (item.event.type == "turn/end" && _activeThreadId.value == threadId) {
                            _activeThreadId.value = null
                        }
                    }
                    is SessionStreamItem.AssistantStream -> transcript.applyStreamFrame(item.frame)
                    is SessionStreamItem.Unknown -> Unit
                }
                updateThreadFromTranscript(threadId, transcript)
            }
        }
        watchers[threadId] = job
    }

    private fun updateThreadFromTranscript(threadId: String, transcript: DshTranscript) {
        val thread = threads.thread(threadId) ?: return
        val messages = transcript.messages().toMutableList()
        attachQuestions(threadId, messages)
        val title = transcript.title ?: thread.title
        threads.updateThread(threadId) { current ->
            current.copy(
                messages = messages,
                title = title,
                updatedAt = maxOf(current.updatedAt, System.currentTimeMillis()),
            )
        }
    }

    private fun attachQuestions(threadId: String, messages: MutableList<ChatMessage>) {
        val eventId = questionThreads.entries.firstOrNull { it.value == threadId }?.key ?: return
        val request = pendingQuestions[eventId] ?: return
        val question = request.questions.firstOrNull() ?: return
        val gate = QuestionGateState(
            eventId = request.eventId,
            sessionId = request.sessionId,
            question = question.question,
            detail = question.detail,
            options = question.options.map { QuestionOptionState(it.label, it.description) },
            status = GateStatus.PENDING,
        )
        val index = messages.indexOfLast { it.role == MessageRole.ASSISTANT }
        if (index >= 0) {
            messages[index] = messages[index].copy(questionGate = gate)
        } else {
            messages += ChatMessage(
                id = "question-${request.eventId}",
                role = MessageRole.ASSISTANT,
                questionGate = gate,
                streaming = false,
            )
        }
    }

    private fun onHostEvent(event: HostEvent) {
        when (event) {
            is HostEvent.ApprovalRequested -> {
                val request = event.request
                val thread = threads.threads.value.firstOrNull { it.backend == com.deskone.core.model.AgentBackend.DSH && it.remoteSessionId == request.sessionId } ?: return
                pendingApprovals[request.eventId] = request
                approvalThreads[request.eventId] = thread.id
                transcripts.getOrPut(thread.id) { DshTranscript() }.applyApproval(request)
                updateThreadFromTranscript(thread.id, transcripts.getValue(thread.id))
                if (autoApprove()) approveGate(request.eventId)
            }
            is HostEvent.UserQuestionRequested -> {
                val request = event.request
                val thread = threads.threads.value.firstOrNull { it.backend == com.deskone.core.model.AgentBackend.DSH && it.remoteSessionId == request.sessionId } ?: return
                pendingQuestions[request.eventId] = request
                questionThreads[request.eventId] = thread.id
                updateThreadFromTranscript(thread.id, transcripts.getOrPut(thread.id) { DshTranscript() })
            }
            is HostEvent.Cancelled -> {
                pendingApprovals.remove(event.eventId)?.let { request ->
                    approvalThreads.remove(event.eventId)?.let { threadId ->
                        transcripts[threadId]?.cancelApproval(request.eventId)
                        transcripts[threadId]?.let { updateThreadFromTranscript(threadId, it) }
                    }
                }
                pendingQuestions.remove(event.eventId)
                questionThreads.remove(event.eventId)?.let { threadId ->
                    transcripts[threadId]?.let { updateThreadFromTranscript(threadId, it) }
                }
            }
            else -> Unit
        }
    }


    fun renameThread(threadId: String, title: String) {
        val next = title.trim().ifBlank { return }
        val thread = threads.thread(threadId) ?: return
        val sessionId = thread.remoteSessionId
        if (sessionId == null) {
            threads.renameThread(threadId, next)
            return
        }
        scope.launch {
            engine.renameSession(sessionId, next)
                .onSuccess { renamed -> threads.renameThread(threadId, renamed) }
                .onFailure { failThread(threadId, "改名失败：${it.message}") }
        }
    }

    fun archiveThread(threadId: String) {
        val sessionId = threads.thread(threadId)?.remoteSessionId
        scope.launch {
            if (sessionId != null) {
                engine.archiveSession(sessionId)
                    .onSuccess {
                        watchers.remove(threadId)?.cancel()
                        threads.archiveThread(threadId)
                    }
                    .onFailure { failThread(threadId, "归档失败：${it.message}") }
            } else {
                threads.archiveThread(threadId)
            }
        }
    }

    fun stop() {
        val threadId = _activeThreadId.value ?: return
        _activeThreadId.value = null
        val sessionId = threads.thread(threadId)?.remoteSessionId ?: return
        scope.launch { runCatching { engine.api.value?.cancel(sessionId) } }
    }

    fun approveGate(gateId: String) = respondGate(gateId, ApprovalDecision.ALLOW_ONCE)

    fun denyGate(gateId: String) = respondGate(gateId, ApprovalDecision.REJECT)

    fun passGate(gateId: String) = respondGate(gateId, ApprovalDecision.PASS)

    private fun respondGate(gateId: String, decision: ApprovalDecision) {
        val request = pendingApprovals.remove(gateId)
            ?: transcripts.values.firstNotNullOfOrNull { transcript -> transcript.pendingApprovals.firstOrNull { it.eventId == gateId } }
            ?: ApprovalRequest(gateId, "", "tool", null, null, emptyMap(), org.json.JSONObject())
        val threadId = approvalThreads.remove(gateId)
        if (threadId != null) {
            transcripts[threadId]?.cancelApproval(gateId)
            transcripts[threadId]?.let { updateThreadFromTranscript(threadId, it) }
        }
        scope.launch {
            val client = engine.client.value ?: return@launch
            runCatching { client.respondApproval(request, decision) }.onFailure { error ->
                if (threadId != null) failThread(threadId, "审批提交失败：${error.message}")
            }
        }
    }

    fun answerQuestion(eventId: String, selected: List<String> = emptyList(), custom: String? = null) {
        val request = pendingQuestions.remove(eventId) ?: return
        val threadId = questionThreads.remove(eventId)
        val answers = request.questions.mapIndexed { index, question ->
            QuestionAnswer(
                id = question.id,
                selected = if (index == 0) selected else emptyList(),
                custom = if (index == 0) custom else null,
            )
        }
        if (threadId != null) transcripts[threadId]?.let { updateThreadFromTranscript(threadId, it) }
        scope.launch {
            val client = engine.client.value ?: return@launch
            runCatching { client.answerQuestion(request, answers) }.onFailure { error ->
                if (threadId != null) failThread(threadId, "回答提交失败：${error.message}")
            }
        }
    }

    fun rejectQuestion(eventId: String) {
        val request = pendingQuestions.remove(eventId) ?: return
        val threadId = questionThreads.remove(eventId)
        if (threadId != null) transcripts[threadId]?.let { updateThreadFromTranscript(threadId, it) }
        scope.launch {
            val client = engine.client.value ?: return@launch
            runCatching { client.rejectQuestion(request) }
        }
    }

    private fun failThread(threadId: String, message: String) {
        if (_activeThreadId.value == threadId) _activeThreadId.value = null
        threads.appendMessage(
            threadId,
            ChatMessage(id = "error-${System.nanoTime()}", role = MessageRole.ASSISTANT, error = message),
            persistNow = true,
        )
    }

    private fun deriveTitle(text: String): String = text.replace(Regex("""\s+"""), " ").trim().take(24).ifBlank { "新对话" }
}
