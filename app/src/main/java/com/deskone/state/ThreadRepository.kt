package com.deskone.state

import com.deskone.core.model.AgentBackend
import com.deskone.core.model.ChatMessage
import com.deskone.core.model.ChatThread
import com.deskone.core.model.Project
import com.deskone.core.storage.AppPreferences
import com.deskone.core.storage.ConversationStore
import com.deskone.dsh.SessionSummary
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

/** 项目分组、DSH 远程会话与本地占位线程的选择和持久化。 */
class ThreadRepository(
    private val prefs: AppPreferences,
    private val store: ConversationStore,
    initialProjects: List<Project>,
    private val scope: CoroutineScope,
    initialThreads: List<ChatThread>,
) {
    private val _projects = MutableStateFlow(initialProjects.ifEmpty { listOf(defaultProject()) })
    val projects: StateFlow<List<Project>> = _projects.asStateFlow()

    private val _threads = MutableStateFlow(initialThreads)
    val threads: StateFlow<List<ChatThread>> = _threads.asStateFlow()

    private val initialProjectId = prefs.selectedProjectId
        ?.takeIf { id -> _projects.value.any { it.id == id } }
        ?: _projects.value.first().id
    private val _selectedProjectId = MutableStateFlow(initialProjectId)
    val selectedProjectId: StateFlow<String> = _selectedProjectId.asStateFlow()

    private val _selectedThreadId = MutableStateFlow("")
    val selectedThreadId: StateFlow<String> = _selectedThreadId.asStateFlow()

    private val _pinnedIds = MutableStateFlow(prefs.pinnedThreadIds)
    val pinnedIds: StateFlow<Set<String>> = _pinnedIds.asStateFlow()

    var onProjectChanged: (Project) -> Unit = {}
    private var persistJob: Job? = null

    init {
        selectInitialThread()
    }

    fun currentProject(): Project = project(_selectedProjectId.value) ?: _projects.value.first()
    fun project(id: String): Project? = _projects.value.firstOrNull { it.id == id }
    fun thread(id: String): ChatThread? = _threads.value.firstOrNull { it.id == id }
    fun currentThread(): ChatThread? = thread(_selectedThreadId.value)

    fun setProjects(projects: List<Project>) {
        val next = projects.ifEmpty { listOf(defaultProject()) }
        if (next == _projects.value) return
        _projects.value = next
        val selected = next.firstOrNull { it.id == _selectedProjectId.value } ?: next.first()
        if (selected.id != _selectedProjectId.value) {
            _selectedProjectId.value = selected.id
            prefs.selectedProjectId = selected.id
            onProjectChanged(selected)
        }
    }

    /** 用 DSH session/list 的结果同步远程会话，同时保留尚未发送的本地草稿线程。 */
    fun mergeRemoteSessions(sessions: List<SessionSummary>, archivedIds: Set<String> = emptySet()) {
        val existingBySession = _threads.value.filter { it.remoteSessionId != null }
            .associateBy { it.remoteSessionId!! }
        val localThreads = _threads.value.filter { it.remoteSessionId == null && it.backend == AgentBackend.DSH }
        val remoteThreads = sessions.filterNot { it.isSubagent }.map { session ->
            val existing = existingBySession[session.sessionId]
            val projectId = matchingProject(session.cwd)?.id ?: _selectedProjectId.value
            existing?.copy(
                projectId = projectId,
                title = session.title?.takeIf { it.isNotBlank() } ?: existing.title,
                updatedAt = session.updatedAt.coerceAtLeast(existing.updatedAt),
                backend = AgentBackend.DSH,
                remoteSessionId = session.sessionId,
                archived = session.sessionId in archivedIds,
            ) ?: ChatThread(
                id = "dsh-${session.sessionId}",
                projectId = projectId,
                title = session.title?.takeIf { it.isNotBlank() } ?: "新对话",
                contextTrayVisible = false,
                createdAt = session.updatedAt,
                updatedAt = session.updatedAt,
                backend = AgentBackend.DSH,
                remoteSessionId = session.sessionId,
                archived = session.sessionId in archivedIds,
            )
        }
        val otherBackend = _threads.value.filter { it.backend != AgentBackend.DSH }
        val merged = (localThreads + remoteThreads + otherBackend).sortedByDescending { it.updatedAt }
        _threads.value = merged
        val selected = _selectedThreadId.value.takeIf { id -> merged.any { it.id == id && !it.archived } }
            ?: merged.firstOrNull { !it.archived }?.id
            ?: merged.firstOrNull()?.id
        if (selected != null) selectThreadInternal(selected)
        schedulePersist()
    }

    private fun matchingProject(cwd: String?): Project? {
        if (cwd.isNullOrBlank()) return null
        return _projects.value.firstOrNull { it.guestPath == cwd }
            ?: _projects.value.firstOrNull { cwd.startsWith((it.guestPath ?: "/nonexistent") + "/") }
    }

    fun selectProject(projectId: String) {
        val project = project(projectId) ?: return
        _selectedProjectId.value = project.id
        prefs.selectedProjectId = project.id
        val candidate = _threads.value.filter { it.projectId == project.id && !it.archived }
            .maxByOrNull { it.updatedAt } ?: createThread(project.id)
        selectThreadInternal(candidate.id)
        onProjectChanged(project)
    }

    fun newThread(backend: AgentBackend = prefs.agentBackend): ChatThread {
        val thread = createThread(_selectedProjectId.value, backend = backend)
        selectThreadInternal(thread.id)
        return thread
    }

    /** 切换当前对话的 Agent：空对话直接改后端，已有内容的对话新开一条。 */
    fun switchBackend(threadId: String, backend: AgentBackend) {
        val thread = thread(threadId) ?: return
        if (thread.backend == backend) return
        if (thread.remoteSessionId == null && thread.messages.isEmpty()) {
            updateThread(threadId, persistNow = true) { it.copy(backend = backend) }
            return
        }
        newThread(backend)
    }

    /** 把 Host 上仍在运行的外部 Agent 会话并进线程列表；不覆盖 DSH 会话，也不删掉本地已记下的。 */
    fun mergeAgentSessions(live: List<com.deskone.dsh.AgentLiveSession>) {
        if (live.isEmpty()) return
        val current = _threads.value
        val known = current.filter { it.backend != AgentBackend.DSH }.mapNotNull { it.remoteSessionId }.toSet()
        val added = live.filter { it.key.isNotEmpty() && it.key !in known }.map { session ->
            val backend = AgentBackend.fromWire(session.backendId)
            ChatThread(
                id = "agent-${session.key}",
                projectId = matchingProject(session.cwd)?.id ?: _selectedProjectId.value,
                title = session.title?.takeIf { it.isNotBlank() } ?: backend.label,
                contextTrayVisible = false,
                createdAt = session.startedAt ?: System.currentTimeMillis(),
                updatedAt = session.lastActive ?: System.currentTimeMillis(),
                backend = backend,
                remoteSessionId = session.key,
            )
        }
        if (added.isEmpty()) return
        _threads.value = (current + added).sortedByDescending { it.updatedAt }
        schedulePersist()
    }

    fun selectThread(threadId: String) {
        val target = thread(threadId) ?: return
        if (target.projectId != _selectedProjectId.value) {
            project(target.projectId)?.let {
                _selectedProjectId.value = it.id
                prefs.selectedProjectId = it.id
                onProjectChanged(it)
            }
        }
        selectThreadInternal(threadId)
    }

    fun renameThread(threadId: String, title: String) {
        updateThread(threadId, persistNow = true) { it.copy(title = title.ifBlank { it.title }, updatedAt = System.currentTimeMillis()) }
    }

    fun togglePin(threadId: String) {
        val current = _pinnedIds.value
        val next = if (threadId in current) current - threadId else current + threadId
        _pinnedIds.value = next
        prefs.pinnedThreadIds = next
    }

    fun archiveThread(threadId: String) {
        updateThread(threadId, persistNow = true) { it.copy(archived = true) }
        val next = _threads.value.filter { !it.archived }.maxByOrNull { it.updatedAt }
        if (next != null) selectThreadInternal(next.id)
    }

    fun updateThread(threadId: String, persistNow: Boolean = false, transform: (ChatThread) -> ChatThread) {
        _threads.update { list -> list.map { if (it.id == threadId) transform(it) else it } }
        if (persistNow) flushPersist() else schedulePersist()
    }

    fun updateMessage(
        threadId: String,
        messageId: String,
        persistNow: Boolean = false,
        transform: (ChatMessage) -> ChatMessage,
    ) {
        updateThread(threadId, persistNow) { thread ->
            thread.copy(
                messages = thread.messages.map { if (it.id == messageId) transform(it) else it },
                updatedAt = System.currentTimeMillis(),
            )
        }
    }

    fun appendMessage(threadId: String, message: ChatMessage, persistNow: Boolean = false) {
        updateThread(threadId, persistNow) { thread ->
            thread.copy(messages = thread.messages + message, updatedAt = System.currentTimeMillis())
        }
    }

    fun flushPersist() {
        persistJob?.cancel()
        val snapshot = _threads.value
        scope.launch(Dispatchers.IO) { store.save(snapshot) }
    }

    private fun selectInitialThread() {
        val projectId = _selectedProjectId.value
        val preferred = prefs.selectedThreadId?.let(::thread)?.takeIf { it.projectId == projectId && !it.archived }
        val candidate = preferred
            ?: _threads.value.filter { it.projectId == projectId && !it.archived }.maxByOrNull { it.updatedAt }
            ?: createThread(projectId)
        selectThreadInternal(candidate.id)
    }

    private fun selectThreadInternal(threadId: String) {
        _selectedThreadId.value = threadId
        prefs.selectedThreadId = threadId
    }

    private fun createThread(projectId: String, backend: AgentBackend = AgentBackend.DSH): ChatThread {
        val now = System.currentTimeMillis()
        val created = ChatThread(
            id = UUID.randomUUID().toString(),
            projectId = projectId,
            title = "新对话",
            contextTrayVisible = true,
            createdAt = now,
            updatedAt = now,
            backend = backend,
        )
        _threads.update { listOf(created) + it }
        schedulePersist()
        return created
    }

    private fun schedulePersist() {
        persistJob?.cancel()
        persistJob = scope.launch {
            delay(350)
            val snapshot = _threads.value
            withContextIo { store.save(snapshot) }
        }
    }

    private suspend fun withContextIo(block: () -> Unit) = kotlinx.coroutines.withContext(Dispatchers.IO) { block() }

    private companion object {
        fun defaultProject() = Project("root-workspace", "工作区", "/root/workspace", guestPath = "/root/workspace")
    }
}
