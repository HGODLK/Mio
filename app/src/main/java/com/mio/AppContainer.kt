package com.mio

import android.app.Application
import com.mio.cdp.CdpLoopbackProxy
import com.mio.core.storage.AppPreferences
import com.mio.core.storage.ConversationStore
import com.mio.core.storage.SecretStore
import com.mio.data.browser.BrowserCaptureStore
import com.mio.data.browser.BrowserController
import com.mio.data.terminal.TerminalController
import com.mio.data.terminal.GuestPty
import com.mio.data.workspace.WorkspaceRepository
import com.mio.engine.EngineHost
import com.mio.state.AgentChatController
import com.mio.state.FeatureSettingsController
import com.mio.state.ModelSourceStore
import com.mio.state.OfficeController
import com.mio.state.ProviderController
import com.mio.state.SettingsController
import com.mio.state.ShellController
import com.mio.state.ThreadRepository
import com.mio.state.ToolchainController
import com.mio.state.WorkspaceController
import com.mio.state.WorkspaceManagerController
import com.mio.state.initialization.AgentInitializationController
import com.mio.state.initialization.ModelSwitchCoordinator
import com.mio.state.initialization.PreparedSessionManager
import com.mio.state.initialization.SharedPreferencesPreparedKeyStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

data class BootstrapState(val ready: Boolean = false, val error: String? = null)

data class AppGraph(
    val library: com.mio.tools.Library,
    val shell: ShellController,
    val settings: SettingsController,
    val features: FeatureSettingsController,
    val threads: ThreadRepository,
    val workspace: WorkspaceController,
    val fileBrowser: com.mio.state.FileBrowser,
    val office: OfficeController,
    val documents: OfficeController,
    val terminal: TerminalController,
    val pty: GuestPty,
    val agent: AgentChatController,
    val browser: BrowserController,
    /** 本轮进程内成功的内置浏览器截图（整张/局部）：BrowserRequests 写入，聊天侧按 threadId 读取。 */
    val browserCaptures: BrowserCaptureStore = BrowserCaptureStore(),
    val permissions: com.mio.state.permission.PermissionCenter,
    val browserRequests: com.mio.data.browser.BrowserRequests = com.mio.data.browser.BrowserRequests(browserCaptures, permissions),
    val engine: EngineHost,
    val toolchains: ToolchainController,
    val providers: ProviderController,
    val workspaceManager: WorkspaceManagerController,
    val initialization: AgentInitializationController,
    val exit: com.mio.state.exit.ExitCoordinator,
)

/** 应用级依赖容器。所有持久化与网络控制器在这里一次性接线，UI 不直接创建全局状态。 */
class AppContainer(private val app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val preferences = AppPreferences(app)
    private val secrets = SecretStore(app)
    private val workspaceRepository = WorkspaceRepository(app)
    private val cdpProxy = CdpLoopbackProxy()
    val browserController = BrowserController(cdpProxy)
    val modelSources by lazy { ModelSourceStore(app) }

    private val _bootstrap = MutableStateFlow(BootstrapState())
    val bootstrap: StateFlow<BootstrapState> = _bootstrap.asStateFlow()

    @Volatile var graph: AppGraph? = null
        private set
    private val started = AtomicBoolean(false)

    private val exitActions = com.mio.state.exit.MioExit(app, cdpProxy) { checkNotNull(graph) }

    init {
        if (!com.mio.state.exit.ExitMarker.exited) cdpProxy.start()
    }

    /** 用户打开界面：解除主动退出状态。系统复用旧进程与全新进程都从这里恢复，各只启动一次。 */
    fun onOpened() {
        if (com.mio.state.exit.ExitMarker.exited && graph == null) {
            com.mio.state.exit.ExitMarker.set(false)
            cdpProxy.start()
        }
        graph?.exit?.onReopened()
        start()
    }

    fun start() {
        if (!started.compareAndSet(false, true)) return
        _bootstrap.value = BootstrapState(ready = false)
        scope.launch {
            try {
                val conversationStore = ConversationStore(app)
                val initialThreads = withContext(Dispatchers.IO) {
                    secrets.purgeLegacyModelKeys()
                    preferences.purgeLegacyModelChannel()
                    workspaceRepository.ensureWorkspaces()
                    conversationStore.load()
                }
                val workbench = com.mio.state.WorkspaceWorkbenchController(preferences)
                workbench.pruneMissing(workspaceRepository.projects.map { it.id })
                val shell = ShellController(preferences, scope, workbench)
                val threadRepository = ThreadRepository(
                    prefs = preferences,
                    store = conversationStore,
                    initialProjects = workspaceRepository.projects,
                    scope = scope,
                    initialThreads = initialThreads,
                )
                val workspaceController = WorkspaceController(workspaceRepository, scope, workbench)
                val fileBrowser = com.mio.state.FileBrowser(workspaceController, workspaceRepository, scope)
                val officeController = OfficeController(app, workspaceRepository, scope, workbench)
                val documents = OfficeController(app, workspaceRepository, scope, workbench, documents = true)
                val pty = GuestPty(app, scope)
                val terminalController = TerminalController(workspaceRepository, scope)
                val engineHost = EngineHost(app, scope)
                val settingsController = SettingsController(app, preferences, engineHost, scope)
                val featureSettings = FeatureSettingsController(app, preferences, engineHost, scope)
                val permissions = com.mio.state.permission.PermissionCenter.of(
                    app.getSharedPreferences("mio_permissions", android.content.Context.MODE_PRIVATE))
                val library = com.mio.tools.Library(app, secrets, workspaceRepository, scope, permissions)
                val agentController = AgentChatController(
                    claudeProjects = com.mio.engine.files.GuestFiles.rootfs(app).resolve("root/.claude/projects"),
                    activeBackend = settingsController.agentBackend,
                    usb = com.mio.usb.UsbDevices(app, scope, permissions),
                    permissions = permissions,
                    library = library,
                    scope = scope,
                    threads = threadRepository,
                    engineHost = engineHost,
                    featureSettings = featureSettings,
                    choices = com.mio.state.SessionChoices(app),
                    sentImages = com.mio.state.SentImages(app),
                    modelSources = modelSources,
                    preparedManager = PreparedSessionManager(SharedPreferencesPreparedKeyStore(app)),
                    modelSwitch = ModelSwitchCoordinator(),
                )
                agentController.usb.approvals.context = {
                    threadRepository.selectedProjectId.value to threadRepository.selectedThreadId.value
                }
                featureSettings.runtimeBusy = { agentController.runningThreads.value.isNotEmpty() }
                scope.launch {
                    agentController.runningThreads.collect { running ->
                        if (running.isEmpty()) featureSettings.applyPendingRestart()
                    }
                }
                val toolchainController = ToolchainController(app, engineHost, scope)
                val providerController = ProviderController(app, scope, agentController, engineHost, secrets)
                val workspaceManager = WorkspaceManagerController(app, workspaceRepository, threadRepository, scope, workbench)
                scope.launch {
                    featureSettings.fullAccessGranted.collect { enabled ->
                        if (enabled) threadRepository.setProjects(workspaceRepository.enableDirectAccess())
                    }
                }
                featureSettings.observeWorkspaceMount(threadRepository)
                val initializationController = AgentInitializationController(
                    scope = scope,
                    engineHost = engineHost,
                    agent = agentController,
                    threads = threadRepository,
                    settings = settingsController,
                    providers = providerController,
                    modelSources = modelSources,
                    preferences = preferences,
                )
                threadRepository.onDraftInvalidated = { old ->
                    scope.launch { agentController.releasePreparedFor(old.id) }
                }
                threadRepository.onProjectChanged = { project ->
                    fileBrowser.onWorkspaceSelected(project)
                    officeController.setProject(project)
                    documents.setProject(project)
                    terminalController.setProject(project)
                    pty.select(project)
                }
                agentController.reportAction = { text -> shell.showToast(text) }
                agentController.onWorkspaceChanged = { projectId ->
                    if (threadRepository.selectedProjectId.value == projectId) {
                        workspaceController.refresh()
                        officeController.refresh()
                        documents.refresh()
                    }
                    threadRepository.project(projectId)?.let(workspaceManager::sync)
                }
                val initialProject = threadRepository.currentProject()
                workspaceController.setProject(initialProject)
                officeController.setProject(initialProject)
                documents.setProject(initialProject)
                terminalController.setProject(initialProject)
                pty.select(initialProject)
                settingsController.refreshMemory()

                graph = AppGraph(
                    library = library,
                    shell = shell,
                    settings = settingsController,
                    features = featureSettings,
                    threads = threadRepository,
                    workspace = workspaceController,
                    fileBrowser = fileBrowser,
                    office = officeController,
                    documents = documents,
                    terminal = terminalController,
                    pty = pty,
                    agent = agentController,
                    browser = browserController,
                    permissions = permissions,
                    engine = engineHost,
                    toolchains = toolchainController,
                    providers = providerController,
                    workspaceManager = workspaceManager,
                    initialization = initializationController,
                    exit = com.mio.state.exit.ExitCoordinator(scope, exitActions),
                )
                exitActions.restoreDrafts()
                com.mio.notification.ReplyDrafts.of(app).reconcile(threadRepository.threads.value)
                _bootstrap.value = BootstrapState(ready = true)
                agentController.initialize()
                toolchainController.start()
                initializationController.start()
            } catch (error: Exception) {
                _bootstrap.value = BootstrapState(ready = false, error = "初始化失败：${error.message ?: "未知错误"}")
            }
        }
    }

    fun retry() {
        if (_bootstrap.value.error != null) {
            started.set(false)
            start()
        } else {
            graph?.initialization?.retry()
        }
    }
}
