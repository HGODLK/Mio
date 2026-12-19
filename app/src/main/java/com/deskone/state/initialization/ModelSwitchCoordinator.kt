package com.deskone.state.initialization

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

data class ModelSwitchState(
    val threadId: String? = null,
    val switching: Boolean = false,
    val targetModelId: String? = null,
    val error: String? = null,
)

/**
 * 串行化真实的后端模型切换并只让最后一次选择更新界面：
 * 快速连点时旧请求在拿到锁后发现已被新序号取代，就不再用旧结果覆盖 UI；
 * 真正失败时由调用方在同一锁内回滚，状态里的 error 只用于提示。
 */
class ModelSwitchCoordinator {
    private val _state = MutableStateFlow(ModelSwitchState())
    val state: StateFlow<ModelSwitchState> = _state.asStateFlow()
    private val mutex = Mutex()
    private val latest = ConcurrentHashMap<String, Long>()
    private val counter = AtomicLong(0)

    fun isSwitching(threadId: String): Boolean = _state.value.let { it.switching && it.threadId == threadId }

    fun clearError() {
        if (!_state.value.switching) _state.value = ModelSwitchState()
    }

    fun clearThread(threadId: String) {
        latest.remove(threadId)
        if (_state.value.threadId == threadId) _state.value = ModelSwitchState()
    }

    /**
     * 执行一次切换；apply 成功返回后端最终确认的模型 ID，失败返回 failure（调用方须已完成回滚）。
     * 返回 null 表示本次请求已被更新的选择取代，调用方不要更新 UI 或提示失败。
     */
    suspend fun switchModel(
        threadId: String,
        targetModelId: String,
        apply: suspend () -> Result<String>,
    ): Result<String>? {
        val seq = counter.incrementAndGet()
        latest[threadId] = seq
        _state.value = ModelSwitchState(threadId = threadId, switching = true, targetModelId = targetModelId)
        return mutex.withLock {
            if (latest[threadId] != seq) return@withLock null
            val result = runCatching { apply() }.getOrElse { Result.failure(it) }
            if (latest[threadId] != seq) return@withLock null
            result.onSuccess { confirmed ->
                _state.value = ModelSwitchState(threadId = threadId, switching = false, targetModelId = confirmed)
            }.onFailure { error ->
                _state.value = ModelSwitchState(threadId = threadId, switching = false, error = error.message ?: "切换模型失败")
            }
            result
        }
    }
}
