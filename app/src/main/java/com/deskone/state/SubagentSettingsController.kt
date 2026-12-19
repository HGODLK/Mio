package com.deskone.state

import android.content.Context
import com.deskone.AppGraph
import com.deskone.core.model.SubagentRuntimeConfig
import com.deskone.core.model.SubagentFeatureSupport
import com.deskone.core.model.SubagentSupport
import com.deskone.core.storage.SubagentPreferences
import com.deskone.dsh.AgentChannel
import com.deskone.dsh.DshClient
import com.deskone.dsh.DshRemoteException
import com.deskone.dsh.saveSubagentSettings
import com.deskone.engine.EngineHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 子代理设置的轻量控制器：保存到独立偏好文件，并在 Agent 主机就绪或设置变化时推送到主机。
 * 主机不可用时只更新本地状态；主机重新就绪后会自动补发，不需要重启运行时。
 * 真正生效在后端新会话/新子代理创建时，因此字体输入期间做短暂防抖，避免每个字符写一次主机文件。
 */
class SubagentSettingsController internal constructor(
    context: Context,
    private val engineHost: EngineHost,
    private val channelProvider: () -> AgentChannel?,
    private val scope: CoroutineScope,
) {
    private val preferences = SubagentPreferences(context)

    private val _config = MutableStateFlow(preferences.config)
    val config: StateFlow<SubagentRuntimeConfig> = _config.asStateFlow()

    private val _capabilities = MutableStateFlow(SubagentSupport.known)
    val capabilities: StateFlow<Map<String, SubagentFeatureSupport>> = _capabilities.asStateFlow()

    private val _syncStatus = MutableStateFlow<String?>(null)
    val syncStatus: StateFlow<String?> = _syncStatus.asStateFlow()

    private val syncMutex = Mutex()
    private var pushJob: Job? = null
    private var lastSynced: SubagentRuntimeConfig? = null

    init {
        // 主机每次进入 running 都补发一次本地配置，覆盖应用离线期间修改和主机数据丢失两种情况。
        scope.launch {
            engineHost.status.map { it.ready }.distinctUntilChanged().collect { ready ->
                // 新主机进程的持久化文件可能被重置或丢失，进入 running 时总是重发本地设置。
                lastSynced = null
                if (ready) requestPush(0L) else _syncStatus.value = "Agent 主机未运行，连接后自动同步"
            }
        }
        // 主机已在运行且第一次打开设置页时也同步一次。
        if (engineHost.status.value.ready) requestPush(0L)
    }

    fun update(next: SubagentRuntimeConfig) {
        val normalized = next.normalized()
        val previous = _config.value
        if (previous == normalized) return
        preferences.config = normalized
        _config.value = normalized
        requestPush(350L)
    }

    private fun requestPush(delayMs: Long) {
        pushJob?.cancel()
        pushJob = scope.launch {
            if (delayMs > 0L) delay(delayMs)
            syncMutex.withLock { pushNow() }
        }
    }

    private suspend fun pushNow() {
        val current = _config.value
        if (lastSynced == current) {
            _syncStatus.value = "已同步到 Agent 主机"
            return
        }
        val status = engineHost.status.value
        if (!status.ready) {
            _syncStatus.value = "Agent 主机未运行，连接后自动同步"
            return
        }
        val baseUrl = status.baseUrl.orEmpty()
        val token = status.token.orEmpty()
        if (baseUrl.isBlank() || token.isBlank()) {
            _syncStatus.value = "Agent 主机地址尚未就绪，连接后自动同步"
            return
        }
        var temporary: AgentChannel? = null
        try {
            val channel = channelProvider()?.takeIf { !it.isClosed() } ?: AgentChannel(
                DshClient.create(baseUrl, token, scope = scope),
                scope,
            ).also { temporary = it }
            val snapshot = channel.saveSubagentSettings(current)
            if (snapshot.capabilities.isNotEmpty()) _capabilities.value = snapshot.capabilities
            lastSynced = current
            _syncStatus.value = "已同步到 Agent 主机"
        } catch (error: Exception) {
            _syncStatus.value = when (error) {
                is DshRemoteException -> if (error.code == "agent-backends/unknown-op") {
                    "当前 Agent 主机版本尚不支持子代理配置，已保存在本机"
                } else {
                    "同步 Agent 主机失败：${error.message ?: error.code}"
                }
                else -> "同步 Agent 主机失败：${error.message ?: "未知错误"}"
            }
        } finally {
            temporary?.let { runCatching { it.dispose() } }
        }
    }

    companion object {
        @Volatile private var cached: Pair<EngineHost, SubagentSettingsController>? = null

        /** 设置页使用：同一主机实例复用控制器，主机就绪后自动补发配置。 */
        fun obtain(context: Context, graph: AppGraph): SubagentSettingsController {
            val appContext = context.applicationContext
            synchronized(this) {
                cached?.let { (engine, controller) ->
                    if (engine === graph.engine) return controller
                }
                val created = SubagentSettingsController(
                    appContext,
                    graph.engine,
                    { graph.agent.channelOrNull() },
                    CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
                )
                cached = graph.engine to created
                return created
            }
        }
    }
}