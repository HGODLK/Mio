package com.deskone.state

import com.deskone.core.model.EngineModelOption
import com.deskone.core.model.defaultEffortFor
import com.deskone.core.storage.AppPreferences
import com.deskone.core.storage.SecretStore
import com.deskone.dsh.DshClient
import com.deskone.dsh.DshCookie
import com.deskone.dsh.DshCookieStore
import com.deskone.dsh.DshSessionApi
import com.deskone.dsh.HostEvent
import com.deskone.dsh.ModelCatalog
import com.deskone.dsh.SessionSummary
import com.deskone.dsh.Workspace
import com.deskone.dsh.WorkspaceUpdate
import com.deskone.engine.EngineHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

class SecretDshCookieStore(private val secrets: SecretStore) : DshCookieStore {
    override fun load(): DshCookie? = secrets.get(KEY)?.let { raw ->
        runCatching {
            val json = JSONObject(raw)
            DshCookie(
                name = json.getString("name"),
                value = json.getString("value"),
                authority = json.getString("authority"),
                expiresAt = if (json.has("expiresAt") && !json.isNull("expiresAt")) json.optLong("expiresAt") else null,
            )
        }.getOrNull()
    }

    override fun save(cookie: DshCookie) {
        secrets.put(KEY, JSONObject()
            .put("name", cookie.name)
            .put("value", cookie.value)
            .put("authority", cookie.authority)
            .put("expiresAt", cookie.expiresAt ?: JSONObject.NULL)
            .toString())
    }

    override fun clear() = secrets.remove(KEY)

    private companion object { const val KEY = "dsh_web_cookie_v1" }
}

/** DeskOne 与 DSH Host 的连接会话：引擎就绪后登录、连 mux、加载模型/工作区/会话。 */
class DshEngineSession(
    private val engineHost: EngineHost,
    secrets: SecretStore,
    private val prefs: AppPreferences,
    private val scope: CoroutineScope,
) {
    private val cookieStore = SecretDshCookieStore(secrets)

    private val _client = MutableStateFlow<DshClient?>(null)
    val client: StateFlow<DshClient?> = _client.asStateFlow()
    private val _api = MutableStateFlow<DshSessionApi?>(null)
    val api: StateFlow<DshSessionApi?> = _api.asStateFlow()

    private val _statusText = MutableStateFlow<String?>(null)
    val statusText: StateFlow<String?> = _statusText.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _models = MutableStateFlow<List<EngineModelOption>>(emptyList())
    val models: StateFlow<List<EngineModelOption>> = _models.asStateFlow()
    private val _selectedModelKey = MutableStateFlow(prefs.dshModelKey.orEmpty())
    val selectedModelKey: StateFlow<String> = _selectedModelKey.asStateFlow()
    private val _selectedEffort = MutableStateFlow(prefs.dshEffort.orEmpty())
    val selectedEffort: StateFlow<String> = _selectedEffort.asStateFlow()

    private val _sessions = MutableStateFlow<List<SessionSummary>>(emptyList())
    val sessions: StateFlow<List<SessionSummary>> = _sessions.asStateFlow()
    private val _workspaces = MutableStateFlow<List<Workspace>>(emptyList())
    val workspaces: StateFlow<List<Workspace>> = _workspaces.asStateFlow()
    private val _archivedSessionIds = MutableStateFlow<Set<String>>(emptySet())
    val archivedSessionIds: StateFlow<Set<String>> = _archivedSessionIds.asStateFlow()
    private val _pinnedSessionIds = MutableStateFlow<Set<String>>(emptySet())
    val pinnedSessionIds: StateFlow<Set<String>> = _pinnedSessionIds.asStateFlow()

    private val _hostEvents = MutableSharedFlow<HostEvent>(extraBufferCapacity = 128)
    val hostEvents: SharedFlow<HostEvent> = _hostEvents.asSharedFlow()

    @Volatile private var activeBaseUrl: String? = null
    @Volatile private var activeToken: String? = null
    private var collectorJob: Job? = null

    init {
        scope.launch {
            engineHost.status.collectLatest { status -> bind(status.ready, status.baseUrl, status.token, status.phase, status.error) }
        }
    }

    private suspend fun bind(ready: Boolean, baseUrl: String?, token: String?, phase: String, error: String?) {
        if (!ready || baseUrl.isNullOrBlank() || token.isNullOrBlank()) {
            closeClient()
            _statusText.value = when (phase) {
                "installing" -> "正在安装运行时"
                "installed" -> "运行时已就绪，等待启动"
                "starting" -> "正在启动 DSH 引擎"
                "running" -> "正在连接 DSH 引擎"
                else -> error ?: "DSH 引擎未就绪"
            }
            return
        }
        if (_client.value != null && activeBaseUrl == baseUrl && activeToken == token) return

        closeClient()
        _statusText.value = "正在登录 DSH 引擎"
        _error.value = null
        val client = DshClient.create(baseUrl, cookieStore = cookieStore, scope = scope)
        client.connection.launchToken = token
        val persisted = client.connection.cookie
        if (persisted != null && (persisted.authority != client.connection.authority || persisted.isExpired())) {
            client.connection.cookie = null
        }
        try {
            withTimeout(20_000L) { client.connect(15_000L) }
            val api = DshSessionApi(client)
            activeBaseUrl = baseUrl
            activeToken = token
            _client.value = client
            _api.value = api
            _statusText.value = "DSH 已连接"
            refreshModels()
            refreshSessions()
            collectorJob = scope.launch {
                supervisorScope {
                    launch { client.mux.hostEvents.collect { event -> onHostEvent(event) } }
                    launch { client.generations.drop(1).collect { refreshModels(); refreshSessions() } }
                    launch { api.watchWorkspaces().collect { updateWorkspaces(it) } }
                }
            }
        } catch (error: Throwable) {
            _error.value = error.message ?: "连接 DSH 引擎失败"
            _statusText.value = "连接失败"
            runCatching { client.close() }
        }
    }

    private fun closeClient() {
        collectorJob?.cancel()
        collectorJob = null
        val old = _client.value
        _client.value = null
        _api.value = null
        activeBaseUrl = null
        activeToken = null
        if (old != null) scope.launch { runCatching { old.close() } }
    }

    private fun onHostEvent(event: HostEvent) {
        when (event) {
            is HostEvent.SessionAdded -> upsertSession(event.summary)
            is HostEvent.SessionRemoved -> _sessions.value = _sessions.value.filterNot { it.sessionId == event.sessionId }
            is HostEvent.SessionStatus -> _sessions.value = _sessions.value.map {
                if (it.sessionId == event.sessionId) it.copy(running = event.running) else it
            }
            is HostEvent.SessionActivity -> _sessions.value = _sessions.value.map {
                if (it.sessionId == event.sessionId) it.copy(updatedAt = event.updatedAt) else it
            }
            else -> Unit
        }
        _hostEvents.tryEmit(event)
    }

    private fun upsertSession(summary: SessionSummary) {
        val current = _sessions.value
        val index = current.indexOfFirst { it.sessionId == summary.sessionId }
        _sessions.value = if (index >= 0) current.toMutableList().also { it[index] = summary } else current + summary
    }

    private fun updateWorkspaces(update: WorkspaceUpdate) {
        when (update) {
            is WorkspaceUpdate.Baseline -> {
                _workspaces.value = update.workspaces
                _archivedSessionIds.value = update.archivedSessionIds.toSet()
                _pinnedSessionIds.value = update.pinnedSessionIds.toSet()
            }
            is WorkspaceUpdate.Upsert -> {
                val list = _workspaces.value.toMutableList()
                val index = list.indexOfFirst { it.workspaceId == update.workspace.workspaceId }
                if (index >= 0) list[index] = update.workspace else list += update.workspace
                _workspaces.value = list
            }
            is WorkspaceUpdate.Removed -> _workspaces.value = _workspaces.value.filterNot { it.workspaceId == update.workspaceId }
            is WorkspaceUpdate.Archived -> _archivedSessionIds.value = update.archivedSessionIds.toSet()
            is WorkspaceUpdate.Pinned -> _pinnedSessionIds.value = update.pinnedSessionIds.toSet()
            else -> Unit
        }
    }

    fun refreshModels() {
        val api = _api.value ?: return
        scope.launch {
            runCatching { api.listModels() }.onSuccess(::applyCatalog).onFailure { _error.value = it.message }
        }
    }

    private fun applyCatalog(catalog: ModelCatalog) {
        val providerNames = catalog.groups.associate { it.providerId to it.name }
        val options = catalog.models.map { info ->
            EngineModelOption(
                provider = info.provider,
                providerName = providerNames[info.provider] ?: info.provider,
                modelId = info.id,
                name = info.name,
                reasoningLevels = info.efforts.map { it.id },
                defaultEffort = info.defaultEffort,
            )
        }
        _models.value = options
        val savedKey = prefs.dshModelKey
        val selected = options.firstOrNull { it.key == savedKey }
            ?: catalog.defaultSelection?.let { selection -> options.firstOrNull { it.provider == selection.provider && it.modelId == selection.model } }
            ?: options.firstOrNull()
        _selectedModelKey.value = selected?.key.orEmpty()
        _selectedEffort.value = selected?.let { defaultEffortFor(it, prefs.dshEffort) }.orEmpty()
    }

    fun refreshSessions() {
        val api = _api.value ?: return
        scope.launch {
            runCatching { api.listSessions() }.onSuccess { list ->
                _sessions.value = list.sortedByDescending { it.updatedAt }
            }
        }
    }

    fun selectModel(key: String, effort: String? = null) {
        val option = _models.value.firstOrNull { it.key == key } ?: return
        _selectedModelKey.value = key
        prefs.dshModelKey = key
        val nextEffort = effort?.takeIf { it in option.reasoningLevels } ?: defaultEffortFor(option, prefs.dshEffort)
        _selectedEffort.value = nextEffort
        if (nextEffort.isNotBlank()) prefs.dshEffort = nextEffort
    }

    fun selectEffort(effort: String) {
        val option = _models.value.firstOrNull { it.key == _selectedModelKey.value } ?: return
        if (effort !in option.reasoningLevels) return
        _selectedEffort.value = effort
        prefs.dshEffort = effort
    }

    suspend fun applyModelToSession(sessionId: String): Result<Unit> {
        val api = _api.value ?: return Result.failure(IllegalStateException("DSH 引擎未连接"))
        val option = _models.value.firstOrNull { it.key == _selectedModelKey.value } ?: return Result.success(Unit)
        val effort = _selectedEffort.value.takeIf { it.isNotBlank() && option.reasoningSupported }
        return runCatching { api.selectModel(sessionId, option.provider, option.modelId, effort) }.map { Unit }
    }

    suspend fun setProviderKey(ref: String, apiKey: String): Result<Unit> = runCatching {
        val api = _api.value ?: error("DSH 引擎未连接")
        api.setProviderKey(apiKey, ref)
        refreshModels()
    }

    suspend fun clearProviderKey(ref: String): Result<Unit> = runCatching {
        val api = _api.value ?: error("DSH 引擎未连接")
        api.clearProviderKey(ref)
        refreshModels()
    }

    suspend fun renameSession(sessionId: String, title: String): Result<String> = runCatching {
        val api = _api.value ?: error("DSH 引擎未连接")
        val value = api.renameSession(sessionId, title)
        refreshSessions()
        value
    }

    suspend fun archiveSession(sessionId: String): Result<Unit> = runCatching {
        val api = _api.value ?: error("DSH 引擎未连接")
        _archivedSessionIds.value = api.archiveSession(sessionId, stopActivity = true).toSet()
    }

    suspend fun unarchiveSession(sessionId: String): Result<Unit> = runCatching {
        val api = _api.value ?: error("DSH 引擎未连接")
        _archivedSessionIds.value = api.unarchiveSession(sessionId).toSet()
    }
}
