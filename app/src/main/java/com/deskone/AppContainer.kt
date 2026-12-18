package com.deskone

import android.app.Application
import com.deskone.cdp.CdpLoopbackProxy
import com.deskone.core.runtime.RuntimeManager
import com.deskone.core.storage.AppPreferences
import com.deskone.core.storage.ConversationStore
import com.deskone.core.storage.SecretStore
import com.deskone.data.browser.BrowserController
import com.deskone.data.channel.ChannelRepository
import com.deskone.data.network.HttpSupport
import com.deskone.data.network.ModelGateway
import com.deskone.data.network.ModelGatewayImpl
import com.deskone.data.terminal.TerminalController
import com.deskone.data.tools.LocalToolExecutor
import com.deskone.data.workspace.WorkspaceRepository
import com.deskone.state.ChatCoordinator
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
    val threads: ThreadRepository,
    val workspace: WorkspaceController,
    val office: OfficeController,
    val terminal: TerminalController,
    val chat: ChatCoordinator,
    val channels: ChannelRepository,
    val gateway: ModelGateway,
    val browser: BrowserController,
)

/** 应用级依赖容器。所有持久化与网络控制器在这里一次性接线，UI 不直接创建全局状态。 */
class AppContainer(private val app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val preferences = AppPreferences(app)
    private val secrets = SecretStore(app)
    private val workspaceRepository = WorkspaceRepository(app)
    private val channelRepository = ChannelRepository(preferences, secrets)
    private val httpClient = HttpSupport.client()
    private val modelGateway = ModelGatewayImpl(httpClient)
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
                    workspaceRepository.ensureWorkspaces()
                    conversationStore.load()
                }
                val shell = ShellController(preferences, scope)
                val threadRepository = ThreadRepository(
                    prefs = preferences,
                    store = conversationStore,
                    projects = workspaceRepository.projects,
                    scope = scope,
                    initialThreads = initialThreads,
                )
                val workspaceController = WorkspaceController(workspaceRepository, scope)
                val officeController = OfficeController(app, workspaceRepository, scope)
                val terminalController = TerminalController(workspaceRepository, scope)
                val runtimeManager = RuntimeManager(app, preferences, workspaceRepository)
                val settingsController = SettingsController(preferences, channelRepository, modelGateway, runtimeManager, scope)
                val toolExecutor = LocalToolExecutor(workspaceRepository)
                val chatCoordinator = ChatCoordinator(
                    scope = scope,
                    threads = threadRepository,
                    channels = channelRepository,
                    preferences = preferences,
                    gateway = modelGateway,
                    toolExecutor = toolExecutor,
                    workspaceController = workspaceController,
                )
                threadRepository.onProjectChanged = { project ->
                    workspaceController.setProject(project)
                    officeController.setProject(project)
                    terminalController.setProject(project)
                }
                val initialProject = threadRepository.currentProject()
                workspaceController.setProject(initialProject)
                officeController.setProject(initialProject)
                terminalController.setProject(initialProject)
                graph = AppGraph(
                    shell = shell,
                    settings = settingsController,
                    threads = threadRepository,
                    workspace = workspaceController,
                    office = officeController,
                    terminal = terminalController,
                    chat = chatCoordinator,
                    channels = channelRepository,
                    gateway = modelGateway,
                    browser = browserController,
                )
                _bootstrap.value = BootstrapState(ready = true)
            } catch (error: Exception) {
                _bootstrap.value = BootstrapState(ready = false, error = "初始化失败：${error.message ?: "未知错误"}")
            }
        }
    }

    fun retry() {
        if (_bootstrap.value.error == null) return
        started.set(false)
        start()
    }
}