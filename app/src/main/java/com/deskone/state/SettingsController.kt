package com.deskone.state

import android.app.ActivityManager
import android.content.Context
import com.deskone.core.model.AgentBackend
import com.deskone.core.model.EngineModelOption
import com.deskone.core.model.MemoryStatus
import com.deskone.core.model.RuntimeMode
import com.deskone.core.model.RuntimeStatus
import com.deskone.core.storage.AppPreferences
import com.deskone.engine.EngineHost
import com.deskone.engine.EngineStatus
import com.deskone.engine.runtime.ResetKeep
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

/** 设置弹窗的轻量状态与动作：DSH 运行时、模型凭据、安全与主题。 */
class SettingsController(
    private val context: Context,
    private val preferences: AppPreferences,
    private val engineHost: EngineHost,
    private val engine: DshEngineSession,
    private val scope: CoroutineScope,
) {
    val engineStatus: StateFlow<EngineStatus> = engineHost.status
    val installProgress: StateFlow<Float?> = engineHost.installProgress
    val connectionStatus: StateFlow<String?> = engine.statusText
    val connectionError: StateFlow<String?> = engine.error
    val models: StateFlow<List<EngineModelOption>> = engine.models
    val selectedModelKey: StateFlow<String> = engine.selectedModelKey
    val selectedEffort: StateFlow<String> = engine.selectedEffort

    private val _runtimeStatus = MutableStateFlow(RuntimeStatus())
    val runtimeStatus: StateFlow<RuntimeStatus> = _runtimeStatus.asStateFlow()

    private val _memoryStatus = MutableStateFlow(emptyMemoryStatus())
    val memoryStatus: StateFlow<MemoryStatus> = _memoryStatus.asStateFlow()

    private val _agentBackend = MutableStateFlow(preferences.agentBackend)
    val agentBackend: StateFlow<AgentBackend> = _agentBackend.asStateFlow()

    private val _safetyGateEnabled = MutableStateFlow(preferences.safetyGateEnabled)
    val safetyGateEnabled: StateFlow<Boolean> = _safetyGateEnabled.asStateFlow()

    private val _themeLight = MutableStateFlow(preferences.themeLight)
    val themeLight: StateFlow<Boolean?> = _themeLight.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    init {
        scope.launch {
            engineHost.status.collect { status ->
                _runtimeStatus.value = RuntimeStatus(
                    selectedMode = when {
                        status.currentExecutionMode == "tawcroot" || status.tawcEngineEnabled -> RuntimeMode.TAWCROOT
                        status.currentExecutionMode == "direct" || status.directEngineEnabled -> RuntimeMode.DIRECT_LAUNCH
                        else -> RuntimeMode.PROOT
                    },
                    manifestPresent = status.runtimeBundled,
                    lastStartMessage = status.error ?: status.phase,
                )
            }
        }
    }

    fun selectModel(key: String, effort: String? = null) {
        engine.selectModel(key, effort)
        _statusMessage.value = "当前模型：${models.value.firstOrNull { it.key == key }?.displayName ?: key}"
    }

    fun setEffort(effort: String) = engine.selectEffort(effort)

    fun saveProviderKey(ref: String, apiKey: String) {
        if (apiKey.isBlank()) {
            _statusMessage.value = "请输入 API Key"
            return
        }
        scope.launch {
            _statusMessage.value = "正在写入 DSH 凭据库"
            engine.setProviderKey(ref, apiKey)
                .onSuccess { _statusMessage.value = "已保存到 DSH 凭据库" }
                .onFailure { _statusMessage.value = "保存失败：${it.message}" }
        }
    }

    fun clearProviderKey(ref: String) {
        scope.launch {
            engine.clearProviderKey(ref)
                .onSuccess { _statusMessage.value = "已从 DSH 凭据库移除" }
                .onFailure { _statusMessage.value = "移除失败：${it.message}" }
        }
    }

    fun selectAgentBackend(backend: AgentBackend) {
        preferences.agentBackend = backend
        _agentBackend.value = backend
    }

    fun setSafetyGate(enabled: Boolean) {
        preferences.safetyGateEnabled = enabled
        _safetyGateEnabled.value = enabled
    }

    fun setThemeLight(light: Boolean?) {
        preferences.themeLight = light
        _themeLight.value = light
    }

    fun selectRuntimeMode(mode: RuntimeMode) {
        runCatching {
            when (mode) {
                RuntimeMode.DIRECT_LAUNCH -> {
                    engineHost.setTawcEngine(false)
                    engineHost.setDirectEngine(true)
                }
                RuntimeMode.TAWCROOT -> {
                    engineHost.setDirectEngine(false)
                    engineHost.setTawcEngine(true)
                }
                RuntimeMode.PROOT -> {
                    engineHost.setDirectEngine(false)
                    engineHost.setTawcEngine(false)
                }
            }
        }.onSuccess {
            _statusMessage.value = "启动方式已切换为 ${mode.label}"
        }.onFailure {
            _statusMessage.value = "切换失败：${it.message ?: "请先停止引擎"}"
        }
    }

    fun installRuntime() {
        scope.launch {
            _statusMessage.value = "正在安装运行时"
            engineHost.install()
                .onSuccess {
                    _statusMessage.value = "运行时已安装，正在启动"
                    engineHost.start()
                }
                .onFailure { _statusMessage.value = "安装失败：${it.message}" }
        }
    }

    fun startRuntime() {
        engineHost.start()
        _statusMessage.value = "正在启动 DSH 引擎"
    }

    fun stopRuntime() {
        engineHost.stop()
        _statusMessage.value = "正在停止 DSH 引擎"
    }

    fun resetRuntime(keep: Set<ResetKeep> = emptySet()) {
        scope.launch {
            _statusMessage.value = "正在重置运行时"
            engineHost.reset(keep)
                .onSuccess { _statusMessage.value = "运行时已重置" }
                .onFailure { _statusMessage.value = "重置失败：${it.message}" }
        }
    }

    fun recentLogs(lines: Int = 200): List<String> = engineHost.recentLogs(lines)

    fun refreshMemory() {
        _memoryStatus.value = readMemoryStatus()
    }

    fun clearStatus() {
        _statusMessage.value = null
    }

    private fun readMemoryStatus(): MemoryStatus {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return emptyMemoryStatus()
        val info = ActivityManager.MemoryInfo()
        manager.getMemoryInfo(info)
        return MemoryStatus(
            usedBytes = (info.totalMem - info.availMem).coerceAtLeast(0L),
            totalBytes = info.totalMem,
            appPidBytes = appRssBytes(),
        )
    }

    private fun appRssBytes(): Long = runCatching {
        File("/proc/self/status").readLines().firstOrNull { it.startsWith("VmRSS:") }
            ?.split(Regex("""\s+"""))?.getOrNull(1)?.toLongOrNull()?.times(1024L) ?: 0L
    }.getOrDefault(0L)

    private fun emptyMemoryStatus(): MemoryStatus = MemoryStatus()
}
