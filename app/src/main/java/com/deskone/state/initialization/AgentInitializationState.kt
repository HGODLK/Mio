package com.deskone.state.initialization

import com.deskone.core.model.AgentBackend
import com.deskone.dsh.AgentOption

/** 冷启动和换模型/来源后"输入框是否真的可用"的唯一判据。 */
sealed interface AgentInitializationState {
    data object Idle : AgentInitializationState
    data object PreparingRuntime : AgentInitializationState
    data object ConnectingHost : AgentInitializationState
    data object ResolvingBackend : AgentInitializationState
    data object ResolvingProvider : AgentInitializationState
    data object PreparingSession : AgentInitializationState
    data object ResolvingCapabilities : AgentInitializationState
    data object ApplyingPreferences : AgentInitializationState

    data class Ready(val options: ResolvedSessionOptions) : AgentInitializationState
    data class Failed(val reason: String, val retryable: Boolean) : AgentInitializationState
    data object ConfigurationRequired : AgentInitializationState

    val isReady: Boolean get() = this is Ready
    val isTerminalError: Boolean get() = this is Failed
}

/** 真实能力解析后的最终配置；所有字段都来自后端确认，不使用 DraftOptions 推测值冒充。 */
data class ResolvedSessionOptions(
    val backendId: String,
    val providerId: String?,
    val modelId: String,
    val modelDisplayName: String,
    val availableModels: List<AgentOption>,
    val permissionModes: List<AgentOption>,
    val selectedPermission: String?,
    val reasoningLevels: List<AgentOption>,
    val selectedReasoning: String?,
    val supportsImages: Boolean,
    val sessionKey: String?,
    val threadId: String? = null,
    val prepared: Boolean = false,
    val modelSource: com.deskone.core.model.ModelSource? = null,
    val modelChannelId: String? = null,
    val modelChannelName: String? = null,
) {
    val backend: AgentBackend get() = AgentBackend.fromWire(backendId)
}

/** 任务书规定的各阶段超时（毫秒）。 */
object InitializationTimeouts {
    const val RUNTIME_START_MS = 30_000L
    const val RUNTIME_FIRST_UNPACK_MS = 180_000L
    const val HOST_CONNECT_MS = 10_000L
    const val BACKEND_STATUS_MS = 15_000L
    const val SESSION_PREPARE_MS = 60_000L
    const val CAPABILITIES_MS = 15_000L
    const val MODEL_SWITCH_MS = 30_000L
    /** 超过这个时间仍停留在遮罩时，才允许显示极简状态文字与取消入口。 */
    const val SLOW_HINT_MS = 10_000L
}
