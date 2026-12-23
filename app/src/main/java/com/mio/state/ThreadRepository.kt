package com.mio.state

import com.mio.core.model.AgentBackend
import com.mio.core.model.ChatMessage
import com.mio.core.model.ChatThread
import com.mio.core.model.Project
import com.mio.core.storage.AppPreferences
import com.mio.core.storage.ConversationStore
import com.mio.core.storage.ThreadPersistPlanner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import java.util.UUID

/** 项目分组、agent-host 存活会话与本地线程的选择和持久化。 */
class ThreadRepository(
    private val prefs: AppPreferences,
    private val store: ConversationStore,
    initialProjects: List<Project>,
    private val scope: CoroutineScope,
    initialThreads: List<ChatThread>,
) {
    private val _projects = MutableStateFlow(initialProjects.ifEmpty { listOf(defaultProject()) })
    val projects: StateFlow<List<Project>> = _projects.asStateFlow()

    private val _threads = MutableStateFlow(initialThreads.map { it.restoreClosedDraft() })
    val threads: StateFlow<List<ChatThread>> = _threads.asStateFlow()

    private val initialProjectId = prefs.selectedProjectId
        ?.takeIf { id -> _projects.value.any { it.id == id } }
        ?: _projects.value.first().id
    private val _selectedProjectId = MutableStateFlow(initialProjectId)
    val selectedProjectId: StateFlow<String> = _selectedProjectId.asStateFlow()

    private fun activateWorkspace(id: String) {
        val previous = _selectedProjectId.value
        if (previous == id) return
        val presentation = WorkspacePresentation.get(prefs)
        if (previous.isNotBlank()) presentation.setCollapsed(previous, true)
        presentation.setCollapsed(id, false)
        _selectedProjectId.value = id
    }

    private val _selectedThreadId = MutableStateFlow("")
    val selectedThreadId: StateFlow<String> = _selectedThreadId.asStateFlow()

    private val _pinnedIds = MutableStateFlow(prefs.pinnedThreadIds)
    val pinnedIds: StateFlow<Set<String>> = _pinnedIds.asStateFlow()

    var onProjectChanged: (Project) -> Unit = {}
    /** 草稿被替换、切后端或重置时回调，AgentChatController 用来释放对应的预备会话。 */
    var onDraftInvalidated: ((ChatThread) -> Unit)? = null
    private var persistJob: Job? = null
    private val writeLock = kotlinx.coroutines.sync.Mutex()
    /** 上次成功落盘的线程基线：saveLatest 只写基线里有变化的线程，未变化的分片不重写。 */
    private val persistedThreads = HashMap<String, ChatThread>()

    init {
        // 从磁盘加载的线程都已经在分片里（首次迁移也在 load 内完成），直接作为基线。
        initialThreads.forEach { persistedThreads[it.id] = it }
        selectInitialThread()
    }

    fun currentProject(): Project = project(_selectedProjectId.value) ?: _projects.value.first()
    fun project(id: String): Project? = _projects.value.firstOrNull { it.id == id }
    fun thread(id: String): ChatThread? = _threads.value.firstOrNull { it.id == id }
    fun currentThread(): ChatThread? = thread(_selectedThreadId.value)

    fun setProjects(projects: List<Project>) {
        val next = projects.ifEmpty { listOf(defaultProject()) }
        if (next == _projects.value) return
        val currentBefore = currentProject()
        _projects.value = next
        val selected = next.firstOrNull { it.id == _selectedProjectId.value } ?: next.first()
        if (selected.id != _selectedProjectId.value) {
            selectProject(selected.id)
        } else if (selected != currentBefore) {
            onProjectChanged(selected)
        }
    }

    fun selectProject(projectId: String) {
        val project = project(projectId) ?: return
        activateWorkspace(project.id)
        prefs.selectedProjectId = project.id
        val candidate = _threads.value.workspaceThread(project.id, prefs.lastThread(project.id)) ?: createThread(project.id)
        selectThreadInternal(candidate.id)
        onProjectChanged(project)
    }

    fun newInProject(projectId: String, backend: AgentBackend = prefs.agentBackend): ChatThread {
        requireNotNull(project(projectId))
        val reusable = _threads.value.firstOrNull { it.projectId == projectId && it.isDraft }
        if (reusable != null) {
            if (reusable.backend != backend) {
                onDraftInvalidated?.invoke(reusable)
                updateThread(reusable.id, persistNow = false) {
                    it.copy(backend = backend, prepared = false, remoteSessionId = null, modelSource = null, modelChannelId = null, modelChannelName = null)
                }
            }
            selectThread(reusable.id)
            return checkNotNull(thread(reusable.id))
        }
        val created = createThread(projectId, backend)
        selectThread(created.id)
        return created
    }

    /** 后台任务的独立会话：不切换用户当前的选择，也不占用草稿。 */
    internal fun createTask(projectId: String, backend: AgentBackend, source: com.mio.core.model.ModelSourceRef?, title: String): ChatThread {
        val created = ChatThread(id = "task-" + UUID.randomUUID(), projectId = projectId, title = title, backend = backend,
            modelSource = source?.source, modelChannelId = source?.channelId, modelChannelName = source?.channelName,
            titleKind = com.mio.core.model.TitleKind.MANUAL)
        _threads.update { listOf(created) + it }
        schedulePersist()
        return created
    }

    fun bindDraft(threadId: String, projectId: String): Boolean {
        val source = thread(threadId) ?: return false
        if (project(projectId) == null || !source.canRebind()) return false
        updateThread(threadId, persistNow = true) { it.copy(projectId = projectId) }
        selectThread(threadId)
        return true
    }

    /** 为后端原生分叉的新会话建立同工作区、同来源的正式线程；标题只用后端标题（未返回前沿用原标题），不加本地前缀。 */
    internal fun addBranch(source: ChatThread, key: String, projectId: String = source.projectId): ChatThread {
        val existing = _threads.value.firstOrNull { it.remoteSessionId == key }
        if (existing != null) {
            if (_selectedThreadId.value == source.id) selectThread(existing.id)
            return existing
        }
        val now = System.currentTimeMillis()
        val branch = ChatThread(
            id = "draft-" + UUID.randomUUID().toString(),
            projectId = projectId,
            title = branchTitle(source),
            titleKind = com.mio.core.model.TitleKind.BRANCH,
            contextTrayVisible = true,
            createdAt = now,
            updatedAt = now,
            backend = source.backend,
            remoteSessionId = key,
            modelSource = source.modelSource,
            modelChannelId = source.modelChannelId,
            modelChannelName = source.modelChannelName,
        )
        // 不调用 createThread：分叉不应顺手丢掉同项目里尚未发送的草稿。
        _threads.update { listOf(branch) + it }
        if (_selectedThreadId.value == source.id) selectThread(branch.id)
        return checkNotNull(thread(branch.id))
    }

    private fun branchTitle(source: ChatThread): String {
        val base = source.title.replace(Regex("""\(\d+\)$"""), "")
        val taken = _threads.value.filter { it.projectId == source.projectId }.map { it.title }.toSet()
        return generateSequence(1) { it + 1 }.map { "$base($it)" }.first { it !in taken }
    }

    internal fun cleanContext(source: ChatThread, history: String): ChatThread {
        val next = ChatThread(id = "draft-" + UUID.randomUUID(), projectId = source.projectId,
            title = source.title + " · 精选上下文", titleKind = com.mio.core.model.TitleKind.BRANCH, backend = source.backend, modelSource = source.modelSource,
            modelChannelId = source.modelChannelId, modelChannelName = source.modelChannelName,
            editContext = history.takeIf { it.isNotEmpty() }?.let { "以下为用户保留的历史记录\n$it\n\n" })
        _threads.update { listOf(next) + it }
        selectThread(next.id)
        return next
    }

    internal fun restoreHistory(rows: List<ChatThread>) {
        val known = _threads.value.map { it.id }.toSet()
        val extra = rows.distinctBy { it.id }.filter { it.id !in known && it.messages.isNotEmpty() && project(it.projectId) != null }
        _threads.update { it + extra }
        flushPersist()
    }

    fun newThread(backend: AgentBackend = prefs.agentBackend): ChatThread {
        return newInProject(_selectedProjectId.value, backend)
    }

    /** 切换当前对话的 Agent：空对话直接改后端，已有内容的对话新开一条。 */
    fun switchBackend(threadId: String, backend: AgentBackend) {
        val thread = thread(threadId) ?: return
        if (thread.backend == backend) return
        if (thread.isDraft) {
            onDraftInvalidated?.invoke(thread)
            updateThread(threadId, persistNow = false) {
                it.copy(backend = backend, prepared = false, remoteSessionId = null, modelSource = null, modelChannelId = null, modelChannelName = null)
            }
            return
        }
        newThread(backend)
    }

    /** 把 Host 上仍在运行的 Agent 会话并进线程列表；不删掉本地已记下的。 */
    fun mergeAgentSessions(live: List<com.mio.dsh.AgentLiveSession>) {
        if (live.isEmpty()) return
        val current = _threads.value
        val known = current.mapNotNull { it.remoteSessionId }.toSet() + prefs.removedSessionKeys
        val liveByKey = live.associateBy { it.key }
        var titleChanged = false
        val synced = current.map { thread ->
            thread.withHostTitle(thread.remoteSessionId?.let { liveByKey[it]?.title })
                .also { if (it !== thread) titleChanged = true }
        }
        val added = live.filter { it.key.isNotEmpty() && it.key !in known }.distinctBy { it.key }.mapNotNull { session ->
            val backend = AgentBackend.fromWire(session.backendId)
            ChatThread(
                id = "agent-${session.key}",
                projectId = _projects.value.importProjectId(session.cwd, defaultProject().id) ?: return@mapNotNull null,
                title = session.title?.takeIf { it.isNotBlank() } ?: backend.label,
                contextTrayVisible = false,
                createdAt = session.startedAt ?: System.currentTimeMillis(),
                updatedAt = session.lastActive ?: System.currentTimeMillis(),
                backend = backend,
                remoteSessionId = session.key,
                modelSource = session.source?.source,
                modelChannelId = session.source?.channelId,
                modelChannelName = session.source?.channelName,
            )
        }
        if (added.isEmpty() && !titleChanged) return
        _threads.value = (synced + added).sortedByDescending { it.updatedAt }
        schedulePersist()
    }

    fun selectThread(threadId: String) {
        val target = thread(threadId) ?: return
        if (target.projectId != _selectedProjectId.value) {
            project(target.projectId)?.let {
                activateWorkspace(it.id)
                prefs.selectedProjectId = it.id
                onProjectChanged(it)
            }
        }
        selectThreadInternal(threadId)
    }

    fun renameThread(threadId: String, title: String) {
        updateThread(threadId, persistNow = true) { it.copy(title = title.ifBlank { it.title }, titleKind = com.mio.core.model.TitleKind.MANUAL, updatedAt = System.currentTimeMillis()) }
    }

    fun togglePin(threadId: String) {
        val current = _pinnedIds.value
        val next = if (threadId in current) current - threadId else current + threadId
        _pinnedIds.value = next
        prefs.pinnedThreadIds = next
    }

    internal fun deleteThread(threadId: String) {
        val target = thread(threadId) ?: return
        // 关闭通知到达前，主机仍可能推送一次旧快照，不能把刚删除的会话重新导入。
        target.remoteSessionId?.takeUnless { _threads.value.hasOtherOwner(it, threadId) }?.let { prefs.removedSessionKeys = prefs.removedSessionKeys + it }
        if (threadId in _pinnedIds.value) togglePin(threadId)
        _threads.update { list -> list.filterNot { it.id == threadId } }
        if (_selectedThreadId.value == threadId) selectProject(target.projectId)
        flushPersist()
    }

    fun archiveThread(threadId: String) {
        updateThread(threadId, persistNow = true) { it.copy(archived = true) }
        if (_selectedThreadId.value == threadId) selectProject(_selectedProjectId.value)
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
        thread(threadId)?.takeIf { it.isDraft && it.id == _selectedThreadId.value }?.let {
            prefs.rememberThread(it.projectId, threadId)
            prefs.selectedThreadId = threadId
        }
        updateThread(threadId, persistNow) { thread ->
            thread.copy(messages = thread.messages + message, updatedAt = System.currentTimeMillis())
        }
    }

    fun removeMessage(threadId: String, messageId: String, persistNow: Boolean = false) {
        updateThread(threadId, persistNow) { thread ->
            thread.copy(messages = thread.messages.filterNot { it.id == messageId }, updatedAt = System.currentTimeMillis())
        }
    }

    fun flushPersist() {
        persistJob?.cancel()
        scope.launch(Dispatchers.IO) { saveLatest() }
    }

    private fun selectInitialThread() {
        val projectId = _selectedProjectId.value
        val preferred = prefs.selectedThreadId?.let(::thread)?.takeIf { it.projectId == projectId && !it.archived }
        val candidate = if (!Preference.RestoreChat.enabled) {
            _threads.value.firstOrNull { it.projectId == projectId && it.isDraft && !it.archived } ?: createThread(projectId)
        } else preferred
            ?: _threads.value.filter { it.projectId == projectId && !it.archived }.maxByOrNull { it.updatedAt }
            ?: createThread(projectId)
        selectThreadInternal(candidate.id)
    }

    private fun selectThreadInternal(threadId: String) {
        val target = thread(threadId) ?: return
        if (!target.isDraft) prefs.rememberThread(target.projectId, threadId)
        if (target.backend == AgentBackend.NONE && target.canRebind() && prefs.agentBackend != AgentBackend.NONE) {
            updateThread(threadId) { it.copy(backend = prefs.agentBackend) }
        }
        _selectedThreadId.value = threadId
        if (!target.isDraft) prefs.selectedThreadId = threadId
    }

    private fun createThread(projectId: String, backend: AgentBackend = prefs.agentBackend): ChatThread {
        val now = System.currentTimeMillis()
        val created = ChatThread(
            id = "draft-" + UUID.randomUUID().toString(),
            projectId = projectId,
            title = "新对话",
            contextTrayVisible = true,
            createdAt = now,
            updatedAt = now,
            backend = backend,
        )
        val removed = _threads.value.filter { it.id.startsWith("draft-") && it.isDraft && it.projectId == projectId }
        _threads.update { list -> listOf(created) + list.filterNot { it.id.startsWith("draft-") && it.isDraft && it.projectId == projectId } }
        removed.forEach { onDraftInvalidated?.invoke(it) }
        return created
    }

    private fun schedulePersist() {
        persistJob?.cancel()
        persistJob = scope.launch {
            delay(350)
            kotlinx.coroutines.withContext(Dispatchers.IO) { saveLatest() }
        }
    }

    // 多个工作区并行更新时串行落盘，并在获得锁后读取最新快照；按线程分片只写变化的线程。
    private suspend fun saveLatest() = writeLock.withLock {
        val plan = ThreadPersistPlanner.plan(persistedThreads, _threads.value)
        for (thread in plan.writes) {
            // 写入失败不更新基线，下次保存会重试；不会影响其它线程分片。
            if (store.saveThread(thread)) persistedThreads[thread.id] = thread
        }
        for (threadId in plan.deletes) {
            if (store.deleteThread(threadId)) persistedThreads.remove(threadId)
        }
    }

    private companion object {
        fun defaultProject() = Project("root-workspace", "默认工作区", "/root/workspace", guestPath = "/root/workspace")
    }
}
