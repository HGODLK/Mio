package com.deskone.state

import android.net.Uri
import com.deskone.core.model.AgentBackend
import com.deskone.core.model.ConnectionTestResult
import com.deskone.core.model.MemoryStatus
import com.deskone.core.model.ModelProfile
import com.deskone.core.model.RuntimeMode
import com.deskone.core.model.RuntimeStatus
import com.deskone.core.runtime.RuntimeManager
import com.deskone.core.storage.AppPreferences
import com.deskone.data.channel.ChannelRepository
import com.deskone.data.network.ModelGateway
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 设置弹窗的轻量状态与动作：渠道、Key 测试、运行引擎、安全与主题。 */
class SettingsController(
    private val preferences: AppPreferences,
    private val channels: ChannelRepository,
    private val gateway: ModelGateway,
    private val runtime: RuntimeManager,
    private val scope: CoroutineScope,
) {
    val profiles: StateFlow<List<ModelProfile>> = channels.profiles
    val selectedModelId: StateFlow<String> = channels.selectedId

    private val _connectionTest = MutableStateFlow(ConnectionTestResult())
    val connectionTest: StateFlow<ConnectionTestResult> = _connectionTest.asStateFlow()

    private val _runtimeStatus = MutableStateFlow(runtime.refreshStatus())
    val runtimeStatus: StateFlow<RuntimeStatus> = _runtimeStatus.asStateFlow()

    private val _memoryStatus = MutableStateFlow(runtime.memoryStatus())
    val memoryStatus: StateFlow<MemoryStatus> = _memoryStatus.asStateFlow()

    private val _agentBackend = MutableStateFlow(preferences.agentBackend)
    val agentBackend: StateFlow<AgentBackend> = _agentBackend.asStateFlow()

    private val _safetyGateEnabled = MutableStateFlow(preferences.safetyGateEnabled)
    val safetyGateEnabled: StateFlow<Boolean> = _safetyGateEnabled.asStateFlow()

    private val _themeLight = MutableStateFlow(preferences.themeLight)
    val themeLight: StateFlow<Boolean?> = _themeLight.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    fun saveProfile(profile: ModelProfile, newKey: String?, clearKey: Boolean = false): ModelProfile? {
        val saved = runCatching { channels.saveProfile(profile, newKey, clearKey) }
            .onFailure { _statusMessage.value = "保存渠道失败：${it.message}" }
            .getOrNull() ?: return null
        _statusMessage.value = "已保存并切换到 ${saved.name}"
        _connectionTest.value = ConnectionTestResult()
        return saved
    }

    fun deleteProfile(id: String): Boolean {
        val removed = channels.deleteProfile(id)
        _statusMessage.value = if (removed) "已删除渠道" else "至少保留一个模型渠道"
        return removed
    }

    fun selectModel(id: String) {
        channels.setSelected(id)
        _statusMessage.value = "当前模型：${channels.selectedProfile().modelId}"
    }

    fun effortFor(profileId: String): String = channels.effortFor(profileId)
    fun setEffort(profileId: String, level: String) = channels.setEffort(profileId, level)

    fun testConnection(profile: ModelProfile, draftKey: String?, existingId: String? = null) {
        if (_connectionTest.value.running) return
        val secret = draftKey?.takeIf { it.isNotBlank() } ?: existingId?.let { channels.apiKey(it) }
        _connectionTest.value = ConnectionTestResult(running = true, message = "正在向 ${profile.provider.shortLabel} 端点发起真实请求…")
        _statusMessage.value = null
        scope.launch {
            val result = runCatching { gateway.testConnection(profile, secret) }
                .getOrElse { ConnectionTestResult(running = false, success = false, message = "测试异常：${it.message ?: "未知错误"}") }
            _connectionTest.value = result
        }
    }

    fun clearConnectionTest() {
        _connectionTest.value = ConnectionTestResult()
    }

    fun selectRuntimeMode(mode: RuntimeMode) {
        _runtimeStatus.value = runtime.selectMode(mode)
        _statusMessage.value = "运行引擎已切换为 ${mode.label}"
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
        _statusMessage.value = "正在复制 rootfs 归档…"
        scope.launch {
            val result = runCatching { withContext(Dispatchers.IO) { runtime.importRootfs(uri, displayName) } }
            result.onSuccess {
                _runtimeStatus.value = it
                _statusMessage.value = "已导入 ${it.importedArchive ?: "rootfs"}（${it.importedArchiveBytes / 1024} KB）"
            }.onFailure { _statusMessage.value = "导入失败：${it.message ?: "未知错误"}" }
        }
    }

    fun setRootfsDirectory(path: String) {
        _runtimeStatus.value = runtime.setRootfsDirectory(path)
        _statusMessage.value = if (path.isBlank()) "已清空 rootfs 目录" else "已记录 rootfs 目录"
    }

    fun startRuntime() {
        _runtimeStatus.value = runtime.tryStart()
        _statusMessage.value = _runtimeStatus.value.lastStartMessage
    }

    fun refreshMemory() {
        _memoryStatus.value = runtime.memoryStatus()
    }

    fun clearStatus() {
        _statusMessage.value = null
    }
}