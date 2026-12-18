package com.deskone.state

import android.app.ActivityManager
import android.content.Context
import com.deskone.core.model.AgentBackend
import com.deskone.core.model.MemoryStatus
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

/** 设置弹窗的轻量状态与动作：运行时、主题、内存与上次使用的 Agent。 */
class SettingsController(
    private val context: Context,
    private val preferences: AppPreferences,
    private val engineHost: EngineHost,
    private val scope: CoroutineScope,
) {
    val engineStatus: StateFlow<EngineStatus> = engineHost.status
    val installProgress: StateFlow<Float?> = engineHost.installProgress

    private val _memoryStatus = MutableStateFlow(MemoryStatus())
    val memoryStatus: StateFlow<MemoryStatus> = _memoryStatus.asStateFlow()

    private val _agentBackend = MutableStateFlow(preferences.agentBackend)
    val agentBackend: StateFlow<AgentBackend> = _agentBackend.asStateFlow()

    private val _safetyGateEnabled = MutableStateFlow(preferences.safetyGateEnabled)
    val safetyGateEnabled: StateFlow<Boolean> = _safetyGateEnabled.asStateFlow()

    private val _themeLight = MutableStateFlow(preferences.themeLight)
    val themeLight: StateFlow<Boolean?> = _themeLight.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    fun selectAgentBackend(backend: AgentBackend) {
        if (backend == AgentBackend.NONE) return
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

    fun installRuntime() {
        scope.launch {
            _statusMessage.value = "正在安装运行时"
            engineHost.install()
                .onSuccess {
                    _statusMessage.value = "运行时已解包，正在启动 Agent 主机"
                    engineHost.start()
                }
                .onFailure { _statusMessage.value = "安装失败：${it.message}" }
        }
    }

    fun startRuntime() {
        engineHost.start()
        _statusMessage.value = "正在启动 Agent 主机"
    }

    fun stopRuntime() {
        engineHost.stop()
        _statusMessage.value = "正在停止 Agent 主机"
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
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return MemoryStatus()
        val info = ActivityManager.MemoryInfo()
        manager.getMemoryInfo(info)
        return MemoryStatus(
            usedBytes = (info.totalMem - info.availMem).coerceAtLeast(0L),
            totalBytes = info.totalMem,
            appPidBytes = runCatching {
                File("/proc/self/status").readLines().firstOrNull { it.startsWith("VmRSS:") }
                    ?.split(Regex("""\s+"""))?.getOrNull(1)?.toLongOrNull()?.times(1024L) ?: 0L
            }.getOrDefault(0L),
        )
    }
}