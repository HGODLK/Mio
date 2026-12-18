package com.deskone.state

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import com.deskone.core.model.AgentBackend
import com.deskone.core.model.ConnectionTestResult
import com.deskone.core.model.MemoryStatus
import com.deskone.core.model.ModelProfile
import com.deskone.core.model.RuntimeMode
import com.deskone.core.model.RuntimeStatus
import com.deskone.core.storage.AppPreferences
import com.deskone.data.channel.ChannelRepository
import com.deskone.engine.EngineHost
import com.deskone.engine.EngineStatus
import com.deskone.engine.runtime.ResetKeep
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** 设置弹窗的轻量状态与动作：DSH 引擎、模型列表、安全与主题。 */
class SettingsController(
    private val context: Context,
    private val preferences: AppPreferences,
    private val channels: ChannelRepository,
    private val engineHost: EngineHost,
    private val scope: CoroutineScope,
) {
    val profiles: StateFlow<List<ModelProfile>> = channels.profiles
    val selectedModelId: StateFlow<String> = channels.selectedId
    val engineStatus: StateFlow<EngineStatus> = engineHost.status
    val installProgress: StateFlow<Float?> = engineHost.installProgress

    private val _connectionTest = MutableStateFlow(ConnectionTestResult())
    val connectionTest: StateFlow<ConnectionTestResult> = _connectionTest.asStateFlow()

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

    fun saveProfile(profile: ModelProfile, newKey: String?, clearKey: Boolean = false): ModelProfile? {
        val saved = runCatching { channels.saveProfile(profile, newKey, clearKey) }
            .onFailure { _statusMessage.value = "保存模型失败：${it.message}" }
            .getOrNull() ?: return null
        _statusMessage.value = "已保存并切换到 ${saved.name}"
        _connectionTest.value = ConnectionTestResult()
        return saved
    }

    fun deleteProfile(id: String): Boolean {
        val removed = channels.deleteProfile(id)
        _statusMessage.value = if (removed) "已删除模型" else "至少保留一个模型"
        return removed
    }

    fun selectModel(id: String) {
        channels.setSelected(id)
        _statusMessage.value = "当前模型：${channels.selectedProfile().modelId}"
    }

    fun effortFor(profileId: String): String = channels.effortFor(profileId)
    fun setEffort(profileId: String, level: String) = channels.setEffort(profileId, level)

    fun testConnection(profile: ModelProfile, draftKey: String?, existingId: String? = null) {
        _connectionTest.value = ConnectionTestResult(
            running = false,
            success = false,
            message = "模型请求由 DSH 引擎处理；引擎就绪后请在模型列表中选择并测试。",
        )
    }

    fun clearConnectionTest() {
        _connectionTest.value = ConnectionTestResult()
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

    fun importRootfs(uri: Uri, displayName: String) {
        _statusMessage.value = "运行时随 APK 打包，不需要手动导入 rootfs。"
    }

    fun setRootfsDirectory(path: String) {
        _statusMessage.value = "运行时目录由 DeskOne 自动管理。"
    }

    fun startRuntime() {
        engineHost.start()
        _statusMessage.value = "正在启动 DSH 引擎"
    }

    fun stopRuntime() {
        engineHost.stop()
        _statusMessage.value = "正在停止 DSH 引擎"
    }

    fun installRuntime() {
        scope.launch {
            _statusMessage.value = "正在安装运行时"
            val result = engineHost.install()
            _statusMessage.value = result.exceptionOrNull()?.let { "安装失败：${it.message}" } ?: "运行时已安装"
        }
    }

    fun resetRuntime(keep: Set<ResetKeep> = emptySet()) {
        scope.launch {
            _statusMessage.value = "正在重置运行时"
            val result = engineHost.reset(keep)
            _statusMessage.value = result.exceptionOrNull()?.let { "重置失败：${it.message}" } ?: "运行时已重置"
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
        val pid = android.os.Process.myPid()
        val pss = manager.runningAppProcesses?.firstOrNull { it.pid == pid }?.pid?.let { 0L } ?: 0L
        return MemoryStatus(
            usedBytes = (info.totalMem - info.availMem).coerceAtLeast(0L),
            totalBytes = info.totalMem,
            appPidBytes = pss,
        )
    }

    private fun emptyMemoryStatus(): MemoryStatus = MemoryStatus()
}
