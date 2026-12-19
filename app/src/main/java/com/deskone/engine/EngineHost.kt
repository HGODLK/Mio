package com.deskone.engine

import android.content.Context
import com.deskone.engine.runtime.AgentHostService
import com.deskone.engine.runtime.ResetKeep
import com.deskone.engine.runtime.RuntimeController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

object EngineLaunchOptions {
    const val PHONE_STORAGE = false
    const val VISUAL_REPLIES = false
    const val PHONE_CONTROL = false
}

data class EngineStatus(
    val phase: String = "notInstalled",
    val baseUrl: String? = null,
    val token: String? = null,
    val installedVersion: String? = null,
    val bundledVersion: String? = null,
    val agentHostVersion: String? = null,
    val nodeVersion: String? = null,
    val error: String? = null,
    val recentLogs: List<String> = emptyList(),
) {
    val ready: Boolean get() = phase == "running" && !baseUrl.isNullOrBlank() && !token.isNullOrBlank()
    val runtimeBundled: Boolean get() = bundledVersion != null
    val running: Boolean get() = phase == "running" || phase == "starting"
    val failureTitle: String? get() = if (phase == "error" || phase == "notInstalled" || phase == "installed") "运行时没起来" else null
    val failureReason: String? get() = error ?: when (phase) {
        "notInstalled" -> "构建缺资源或运行环境尚未安装"
        "installed" -> "运行环境已就绪，等待启动"
        else -> null
    }
}

data class EngineBootstrapStatus(val done: Boolean = false, val error: String? = null, val firstRun: Boolean = false)

/** DeskOne 的独立 agent-host 生命周期入口。 */
class EngineHost(
    private val context: Context,
    private val scope: CoroutineScope,
) {
    private val controller: RuntimeController by lazy { RuntimeController.get(context) }
    private val _status = MutableStateFlow(EngineStatus())
    val status: StateFlow<EngineStatus> = _status.asStateFlow()
    private val _installProgress = MutableStateFlow<Float?>(null)
    val installProgress: StateFlow<Float?> = _installProgress.asStateFlow()
    private val _bootstrapStatus = MutableStateFlow(EngineBootstrapStatus())
    val bootstrapStatus: StateFlow<EngineBootstrapStatus> = _bootstrapStatus.asStateFlow()

    init {
        runCatching {
            controller.addSink { event ->
                when (event["type"]) {
                    "status" -> @Suppress("UNCHECKED_CAST") (event["status"] as? Map<String, Any?>)?.let(::publish)
                    "progress" -> {
                        val done = (event["done"] as? Number)?.toLong() ?: 0L
                        val total = (event["total"] as? Number)?.toLong() ?: 0L
                        _installProgress.value = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else null
                    }
                }
            }
        }
        refresh()
        // 启动/停止可能在子线程完成；定期对齐进程真实状态，避免一次过期事件把界面留在旧阶段。
        scope.launch {
            while (true) {
                delay(700)
                val snapshot = runCatching { withContext(Dispatchers.IO) { controller.status() } }.getOrNull()
                if (snapshot != null) publish(snapshot)
            }
        }
    }

    fun refresh() {
        scope.launch {
            val snapshot = runCatching { withContext(Dispatchers.IO) { controller.status() } }.getOrNull()
            if (snapshot != null) publish(snapshot) else _status.value = EngineStatus(
                phase = "error", error = "构建缺资源：安装包内没有可读取的 runtime/manifest.json",
            )
        }
    }

    /** 供初始化状态机读取真实运行时快照；失败返回 null，不伪造 ready。 */
    suspend fun readStatus(): EngineStatus? {
        val snapshot = runCatching { withContext(Dispatchers.IO) { controller.status() } }.getOrNull() ?: return null
        publish(snapshot)
        return _status.value
    }

    suspend fun install(): Result<Unit> = runCatching {
        _installProgress.value = 0f
        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine<Unit> { continuation ->
                try {
                    controller.install(dropKept = false) { error ->
                        _installProgress.value = null
                        if (error == null) { refresh(); if (continuation.isActive) continuation.resume(Unit) }
                        else if (continuation.isActive) continuation.resumeWithException(error)
                    }
                } catch (error: Throwable) {
                    _installProgress.value = null
                    if (continuation.isActive) continuation.resumeWithException(error)
                }
            }
        }
    }

    fun start() {
        runCatching { controller.start() }.onFailure { error ->
            _status.value = _status.value.copy(phase = "error", error = error.message ?: "启动失败")
        }
    }

    fun stop() = runCatching { controller.stop() }

    fun reset(keep: Set<ResetKeep> = emptySet(), onDone: (Throwable?) -> Unit) {
        runCatching { controller.reset(keep, onDone) }.onFailure(onDone)
    }

    suspend fun reset(keep: Set<ResetKeep>): Result<Unit> = runCatching {
        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine<Unit> { continuation ->
                controller.reset(keep) { error ->
                    if (error == null) { refresh(); if (continuation.isActive) continuation.resume(Unit) }
                    else if (continuation.isActive) continuation.resumeWithException(error)
                }
            }
        }
    }

    fun recentLogs(lines: Int = 200): List<String> = runCatching { controller.recentLogs(lines) }.getOrDefault(emptyList())

    /** 首次进入：有打包产物时自动安装并启动；缺资源只显示原因，不崩溃。 */
    fun bootstrap() {
        _bootstrapStatus.value = EngineBootstrapStatus(done = false)
        scope.launch {
            var firstRun = false
            try {
                val current = runCatching { withContext(Dispatchers.IO) { controller.status() } }.getOrNull()
                if (current == null) {
                    _status.value = EngineStatus(phase = "error", error = "构建缺资源：安装包内没有可读取的 runtime/manifest.json")
                    _bootstrapStatus.value = EngineBootstrapStatus(done = true, error = _status.value.error)
                    return@launch
                }
                publish(current)
                if (_status.value.bundledVersion == null) {
                    _bootstrapStatus.value = EngineBootstrapStatus(done = true, error = "构建缺资源：安装包内没有 runtime 资源")
                    return@launch
                }
                firstRun = _status.value.phase == "notInstalled" || _status.value.installedVersion == null
                if (firstRun) {
                    val installed = install()
                    if (installed.isFailure) {
                        val reason = installed.exceptionOrNull()?.message ?: "运行环境安装失败"
                        _status.value = _status.value.copy(phase = "error", error = reason)
                        _bootstrapStatus.value = EngineBootstrapStatus(done = true, error = reason, firstRun = true)
                        return@launch
                    }
                }
                val refreshed = runCatching { withContext(Dispatchers.IO) { controller.status() } }.getOrNull()
                if (refreshed != null) publish(refreshed)
                if (_status.value.phase == "installed") start()
                _bootstrapStatus.value = EngineBootstrapStatus(done = true, error = null, firstRun = firstRun)
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Throwable) {
                val reason = error.message ?: "运行时启动失败"
                _status.value = _status.value.copy(phase = "error", error = reason)
                _bootstrapStatus.value = EngineBootstrapStatus(done = true, error = reason, firstRun = firstRun)
            }
        }
    }

    private fun publish(map: Map<String, Any?>) {
        @Suppress("UNCHECKED_CAST")
        val logs = (map["recentLogs"] as? List<String>) ?: emptyList()
        _status.value = EngineStatus(
            phase = map.string("phase") ?: "notInstalled",
            baseUrl = map.string("baseUrl"),
            token = map.string("token"),
            installedVersion = map.string("installedVersion"),
            bundledVersion = map.string("bundledVersion"),
            agentHostVersion = map.string("agentHostVersion"),
            nodeVersion = map.string("nodeVersion"),
            error = map.string("error"),
            recentLogs = logs,
        )
    }

    private fun Map<String, Any?>.string(key: String): String? = this[key] as? String
}
