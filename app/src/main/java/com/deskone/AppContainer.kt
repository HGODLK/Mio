package com.deskone

import android.app.Application
import com.deskone.cdp.CdpLoopbackProxy
import com.deskone.core.model.Project
import com.deskone.core.storage.AppPreferences
import com.deskone.core.storage.ConversationStore
import com.deskone.core.storage.SecretStore
import com.deskone.data.browser.BrowserController
import com.deskone.data.terminal.TerminalController
import com.deskone.data.workspace.WorkspaceRepository
import com.deskone.dsh.Workspace
import com.deskone.engine.EngineHost
import com.deskone.state.AgentChatController
import com.deskone.state.DshChatController
import com.deskone.state.DshEngineSession
import com.deskone.state.OfficeController
import com.deskone.state.SettingsController
import com.deskone.state.ShellController
import com.deskone.state.ThreadRepository
import com.deskone.state.WorkspaceController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

data class BootstrapState(val ready: Boolean = false, val error: String? = null)

data class AppGraph(
    val shell: ShellController,
    val settings: SettingsController,
    val engine: DshEngineSession,
    val threads: ThreadRepository,
    val workspace: WorkspaceController,
    val office: OfficeController,
    val terminal: TerminalController,
    val chat: DshChatController,
    val agent: AgentChatController,
    val browser: BrowserController,
)

/** 应用级依赖容器。所有持久化与网络控制器在这里一次性接线，UI 不直接创建全局状态。 */
class AppContainer(private val app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val preferences = AppPreferences(app)
    private val secrets = SecretStore(app)
    private val workspaceRepository = WorkspaceRepository(app)
    private val cdpProxy = CdpLoopbackProxy()
    val browserController = BrowserController(cdpProxy)

    private val _bootstrap = MutableStateFlow(BootstrapState())
    val bootstrap: StateFlow<BootstrapState> = _bootstrap.asStateFlow()

    @Volatile
    var graph: AppGraph? = null
        private set

    private val started = AtomicBoolean(false)

    init {
        cdpProxy.start()
    }

    fun start() {
        if (!started.compareAndSet(false, true)) return
        _bootstrap.value = BootstrapState(ready = false)
        scope.launch {
            try {
                val conversationStore = ConversationStore(app)
                val initialThreads = withContext(Dispatchers.IO) {
                    // 旧版 DeskOne 自己存的模型 Key 与模型渠道已废弃，升级时一并清掉。
                    secrets.purgeLegacyModelKeys()
                    preferences.purgeLegacyModelChannel()
                    workspaceRepository.ensureWorkspaces()
                    conversationStore.load()
                }
                val shell = ShellController(preferences, scope)
                val threadRepository = ThreadRepository(
                    prefs = preferences,
                    store = conversationStore,
                    initialProjects = workspaceRepository.projects,
                    scope = scope,
                    initialThreads = initialThreads,
                )
                val workspaceController = WorkspaceController(workspaceRepository, scope)
                val officeController = OfficeController(app, workspaceRepository, scope)
                val terminalController = TerminalController(workspaceRepository, scope)
                val engineHost = EngineHost(app, scope)
                val engine = DshEngineSession(engineHost, secrets, preferences, scope)
                val settingsController = SettingsController(app, preferences, engineHost, engine, scope)
                val chatController = DshChatController(scope, threadRepository, engine, autoApprove = { !settingsController.safetyGateEnabled.value })
                val agentController = AgentChatController(scope, threadRepository, engine)
                threadRepository.onProjectChanged = { project ->
                    workspaceController.setProject(project)
                    officeController.setProject(project)
                    terminalController.setProject(project)
                }
                val initialProject = threadRepository.currentProject()
                workspaceController.setProject(initialProject)
                officeController.setProject(initialProject)
                terminalController.setProject(initialProject)
                settingsController.refreshMemory()

                scope.launch {
                    engine.workspaces.collect { workspaces ->
                        threadRepository.setProjects(projectsFromWorkspaces(workspaces))
                    }
                }
                scope.launch {
                    engine.sessions.collect { sessions ->
                        threadRepository.mergeRemoteSessions(sessions, engine.archivedSessionIds.value)
                    }
                }
                scope.launch {
                    engine.archivedSessionIds.collect { archived ->
                        threadRepository.mergeRemoteSessions(engine.sessions.value, archived)
                    }
                }

                graph = AppGraph(
                    shell = shell,
                    settings = settingsController,
                    engine = engine,
                    threads = threadRepository,
                    workspace = workspaceController,
                    office = officeController,
                    terminal = terminalController,
                    chat = chatController,
                    agent = agentController,
                    browser = browserController,
                )
                _bootstrap.value = BootstrapState(ready = true)
                engineHost.bootstrap()
            } catch (error: Exception) {
                _bootstrap.value = BootstrapState(ready = false, error = "初始化失败：${error.message ?: "未知错误"}")
            }
        }
    }

    private fun projectsFromWorkspaces(workspaces: List<Workspace>): List<Project> {
        val fromServer = workspaces.map { workspace ->
            Project(
                id = "dsh-${workspace.workspaceId}",
                name = workspace.title.ifBlank { workspace.path.substringAfterLast('/').ifBlank { "工作区" } },
                relativePath = workspace.path,
                workspaceId = workspace.workspaceId,
                guestPath = workspace.path,
            )
        }
        val default = Project("root-workspace", "工作区", "/root/workspace", guestPath = "/root/workspace")
        return listOf(default) + fromServer.filterNot { it.guestPath == default.guestPath }
    }

    fun retry() {
        if (_bootstrap.value.error == null) return
        started.set(false)
        start()
    }
}
