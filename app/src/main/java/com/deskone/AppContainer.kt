package com.deskone

import android.app.Application
import com.deskone.cdp.CdpLoopbackProxy
import com.deskone.core.storage.AppPreferences
import com.deskone.core.storage.ConversationStore
import com.deskone.core.storage.SecretStore
import com.deskone.data.browser.BrowserCaptureStore
import com.deskone.data.browser.BrowserController
import com.deskone.data.terminal.TerminalController
import com.deskone.data.terminal.GuestPty
import com.deskone.data.workspace.WorkspaceRepository
import com.deskone.engine.EngineHost
import com.deskone.state.AgentChatController
import com.deskone.state.FeatureSettingsController
import com.deskone.state.ModelSourceStore
import com.deskone.state.OfficeController
import com.deskone.state.ProviderController
import com.deskone.state.SettingsController
import com.deskone.state.ShellController
import com.deskone.state.ThreadRepository
import com.deskone.state.ToolchainController
import com.deskone.state.WorkspaceController
import com.deskone.state.WorkspaceManagerController
import com.deskone.state.initialization.AgentInitializationController
import com.deskone.state.initialization.ModelSwitchCoordinator
import com.deskone.state.initialization.PreparedSessionManager
import com.deskone.state.initialization.SharedPreferencesPreparedKeyStore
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
    val library: com.deskone.tools.Library,
    val shell: ShellController,
    val settings: SettingsController,
    val features: FeatureSettingsController,
    val threads: ThreadRepository,
    val workspace: WorkspaceController,
    val office: OfficeController,
    val documents: OfficeController,
    val terminal: TerminalController,
    val pty: GuestPty,
    val agent: AgentChatController,
    val browser: BrowserController,
    /** 本轮进程内成功的内置浏览器截图（整张/局部）：BrowserRequests 写入，聊天侧按 threadId 读取。 */
    val browserCaptures: BrowserCaptureStore = BrowserCaptureStore(),
    val browserRequests: com.deskone.data.browser.BrowserRequests = com.deskone.data.browser.BrowserRequests(browserCaptures),
    val engine: EngineHost,
    val toolchains: ToolchainController,
    val providers: ProviderController,
    val workspaceManager: WorkspaceManagerController,
    val initialization: AgentInitializationController,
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
                    secrets.purgeLegacyModelKeys()
                    preferences.purgeLegacyModelChannel()
                    workspaceRepository.ensureWorkspaces()
                    conversationStore.load()
                }
                val workbench = com.deskone.state.WorkspaceWorkbenchController(preferences)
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
                val officeController = OfficeController(app, workspaceRepository, scope, workbench)
                val documents = OfficeController(app, workspaceRepository, scope, workbench, documents = true)
                val pty = GuestPty(app, scope)
                val terminalController = TerminalController(workspaceRepository, scope)
                val engineHost = EngineHost(app, scope)
                val settingsController = SettingsController(app, preferences, engineHost, scope)
                val featureSettings = FeatureSettingsController(app, preferences, engineHost, scope)
                val library = com.deskone.tools.Library(app, secrets, workspaceRepository, scope)
                val agentController = AgentChatController(
                    usb = com.deskone.usb.UsbDevices(app, scope),
                    library = library,
                    scope = scope,
                    threads = threadRepository,
                    engineHost = engineHost,
                    featureSettings = featureSettings,
                    choices = com.deskone.state.SessionChoices(app),
                    sentImages = com.deskone.state.SentImages(app),
                    modelSources = modelSources,
                    preparedManager = PreparedSessionManager(SharedPreferencesPreparedKeyStore(app)),
                    modelSwitch = ModelSwitchCoordinator(),
                )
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
                    kotlinx.coroutines.flow.combine(featureSettings.fileAccessMode, featureSettings.fullAccessGranted) { _, _ ->
                        featureSettings.fullAccessActive()
                    }.collect { enabled ->
                        if (enabled) threadRepository.setProjects(workspaceRepository.enableDirectAccess())
                    }
                }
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
                    workspaceController.setProject(project)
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
                    office = officeController,
                    documents = documents,
                    terminal = terminalController,
                    pty = pty,
                    agent = agentController,
                    browser = browserController,
                    engine = engineHost,
                    toolchains = toolchainController,
                    providers = providerController,
                    workspaceManager = workspaceManager,
                    initialization = initializationController,
                )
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
