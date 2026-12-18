package com.deskone.state

import com.deskone.core.model.ChatMessage
import com.deskone.core.model.ChatThread
import com.deskone.core.model.Project
import com.deskone.core.storage.AppPreferences
import com.deskone.core.storage.ConversationStore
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

/** 项目分组与线程选择、会话更新和防抖持久化。 */
class ThreadRepository(
    private val prefs: AppPreferences,
    private val store: ConversationStore,
    val projects: List<Project>,
    private val scope: CoroutineScope,
    initialThreads: List<ChatThread>,
) {
    private val _threads = MutableStateFlow(initialThreads)
    val threads: StateFlow<List<ChatThread>> = _threads.asStateFlow()

    private val initialProjectId = prefs.selectedProjectId?.takeIf { id -> projects.any { it.id == id } } ?: projects.first().id
    private val _selectedProjectId = MutableStateFlow(initialProjectId)
    val selectedProjectId: StateFlow<String> = _selectedProjectId.asStateFlow()

    private val _selectedThreadId = MutableStateFlow("")
    val selectedThreadId: StateFlow<String> = _selectedThreadId.asStateFlow()

    var onProjectChanged: (Project) -> Unit = {}
    private var persistJob: Job? = null

    init {
        selectInitialThread()
    }

    fun currentProject(): Project = project(_selectedProjectId.value) ?: projects.first()
    fun project(id: String): Project? = projects.firstOrNull { it.id == id }
    fun thread(id: String): ChatThread? = _threads.value.firstOrNull { it.id == id }
    fun currentThread(): ChatThread? = thread(_selectedThreadId.value)

    fun selectProject(projectId: String) {
        val project = project(projectId) ?: return
        _selectedProjectId.value = project.id
        prefs.selectedProjectId = project.id
        val candidate = _threads.value.filter { it.projectId == project.id }.maxByOrNull { it.updatedAt }
            ?: createThread(project.id)
        selectThreadInternal(candidate.id)
        onProjectChanged(project)
    }

    fun newThread(): ChatThread {
        val thread = createThread(_selectedProjectId.value)
        selectThreadInternal(thread.id)
        return thread
    }

    fun selectThread(threadId: String) {
        val target = thread(threadId) ?: return
        if (target.projectId != _selectedProjectId.value) {
            _selectedProjectId.value = target.projectId
            prefs.selectedProjectId = target.projectId
            project(target.projectId)?.let(onProjectChanged)
        }
        selectThreadInternal(threadId)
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
        val preferred = prefs.selectedThreadId?.let(::thread)?.takeIf { it.projectId == projectId }
        val candidate = preferred
            ?: _threads.value.filter { it.projectId == projectId }.maxByOrNull { it.updatedAt }
            ?: createThread(projectId)
        selectThreadInternal(candidate.id)
    }

    private fun selectThreadInternal(threadId: String) {
        _selectedThreadId.value = threadId
        prefs.selectedThreadId = threadId
    }

    private fun createThread(projectId: String): ChatThread {
        val now = System.currentTimeMillis()
        val created = ChatThread(
            id = UUID.randomUUID().toString(),
            projectId = projectId,
            title = "新对话",
            contextTrayVisible = true,
            createdAt = now,
            updatedAt = now,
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
}