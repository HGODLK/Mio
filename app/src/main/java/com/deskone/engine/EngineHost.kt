package com.deskone.engine

import android.content.Context
import com.deskone.engine.runtime.ResetKeep
import com.deskone.engine.runtime.RuntimeController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine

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
    val dshVersion: String? = null,
    val nodeVersion: String? = null,
    val error: String? = null,
    val mode: String = "normal",
    val currentExecutionMode: String? = null,
    val directEngineEnabled: Boolean = false,
    val directEngineAvailable: Boolean = false,
    val tawcEngineEnabled: Boolean = false,
    val tawcEngineAvailable: Boolean = false,
) {
    val ready: Boolean get() = phase == "running" && !baseUrl.isNullOrBlank()
    val runtimeBundled: Boolean get() = bundledVersion != null
    val running: Boolean get() = phase == "running" || phase == "starting"
}

/** DeskOne 的运行时宿主入口，包装上游 RuntimeController，不暴露 Flutter 通道类型。 */
class EngineHost(
    private val context: Context,
    private val scope: CoroutineScope,
) {
    private val controller: RuntimeController by lazy { RuntimeController.get(context) }
    private val _status = MutableStateFlow(EngineStatus())
    val status: StateFlow<EngineStatus> = _status.asStateFlow()

    private val _installProgress = MutableStateFlow<Float?>(null)
    val installProgress: StateFlow<Float?> = _installProgress.asStateFlow()

    init {
        runCatching {
            controller.addSink { event ->
                when (event["type"]) {
                    "status" -> {
                        @Suppress("UNCHECKED_CAST")
                        (event["status"] as? Map<String, Any?>)?.let { publish(it) }
                    }
                    "progress" -> {
                        val done = (event["done"] as? Number)?.toLong() ?: 0L
                        val total = (event["total"] as? Number)?.toLong() ?: 0L
                        _installProgress.value = if (total > 0) (done.toFloat() / total.toFloat()).coerceIn(0f, 1f) else null
                    }
                }
            }
        }
        refresh()
    }

    fun refresh() {
        scope.launch {
            val snapshot = runCatching { withContext(Dispatchers.IO) { controller.status() } }.getOrNull()
            if (snapshot != null) publish(snapshot)
            else _status.value = _status.value.copy(
                phase = "error",
                error = "运行时未打包",
            )
        }
    }

    suspend fun install(): Result<Unit> = runCatching {
        _installProgress.value = 0f
        withContext(Dispatchers.Main) {
            suspendCoroutine<Unit> { continuation ->
                try {
                    controller.install(dropKept = false) { error ->
                        _installProgress.value = null
                        if (error == null) {
                            refresh()
                            continuation.resume(Unit)
                        } else {
                            continuation.resumeWithException(error)
                        }
                    }
                } catch (error: Throwable) {
                    _installProgress.value = null
                    continuation.resumeWithException(error)
                }
            }
        }
    }

    fun start() {
        runCatching {
            controller.start(
                env = emptyMap(),
                phoneStorage = EngineLaunchOptions.PHONE_STORAGE,
                mode = null,
                visualReplies = EngineLaunchOptions.VISUAL_REPLIES,
            )
        }.onFailure { error ->
            _status.value = _status.value.copy(phase = "error", error = error.message ?: "启动失败")
        }
    }

    fun stop() {
        runCatching { controller.stop() }
    }

    fun reset(keep: Set<ResetKeep>, onDone: (Throwable?) -> Unit) {
        runCatching { controller.reset(keep, onDone) }
            .onFailure(onDone)
    }

    suspend fun reset(keep: Set<ResetKeep>): Result<Unit> = runCatching {
        withContext(Dispatchers.Main) {
            suspendCoroutine<Unit> { continuation ->
                try {
                    controller.reset(keep) { error ->
                        if (error == null) {
                            refresh()
                            continuation.resume(Unit)
                        } else {
                            continuation.resumeWithException(error)
                        }
                    }
                } catch (error: Throwable) {
                    continuation.resumeWithException(error)
                }
            }
        }
    }

    fun recentLogs(lines: Int = 200): List<String> = runCatching { controller.recentLogs(lines) }.getOrDefault(emptyList())

    fun setDirectEngine(enabled: Boolean) {
        runCatching { controller.setDirectEngine(enabled) }
            .onFailure { _status.value = _status.value.copy(error = it.message) }
            .onSuccess { refresh() }
    }

    fun setTawcEngine(enabled: Boolean) {
        runCatching { controller.setTawcEngine(enabled) }
            .onFailure { _status.value = _status.value.copy(error = it.message) }
            .onSuccess { refresh() }
    }

    /** 首次进入：有打包产物时自动安装并启动；没有产物时只显示“运行时未打包”，不崩溃。 */
    fun bootstrap() {
        scope.launch {
            val current = withContext(Dispatchers.IO) {
                runCatching { controller.status() }.getOrNull()
            }
            if (current == null) {
                _status.value = EngineStatus(phase = "error", error = "运行时未打包")
                return@launch
            }
            publish(current)
            if (_status.value.bundledVersion == null) return@launch
            if (_status.value.phase == "notInstalled" || _status.value.installedVersion == null) {
                val result = install()
                if (result.isFailure) return@launch
            }
            val refreshed = runCatching { withContext(Dispatchers.IO) { controller.status() } }.getOrNull()
            if (refreshed != null) publish(refreshed)
            if (_status.value.phase == "installed") start()
        }
    }

    private fun publish(map: Map<String, Any?>) {
        _status.value = EngineStatus(
            phase = map.string("phase") ?: "notInstalled",
            baseUrl = map.string("baseUrl"),
            token = map.string("token"),
            installedVersion = map.string("installedVersion"),
            bundledVersion = map.string("bundledVersion"),
            dshVersion = map.string("dshVersion"),
            nodeVersion = map.string("nodeVersion"),
            error = map.string("error"),
            mode = map.string("mode") ?: "normal",
            currentExecutionMode = map.string("currentExecutionMode"),
            directEngineEnabled = map["directEngineEnabled"] == true,
            directEngineAvailable = map["directEngineAvailable"] == true,
            tawcEngineEnabled = map["tawcEngineEnabled"] == true,
            tawcEngineAvailable = map["tawcEngineAvailable"] == true,
        )
    }

    private fun Map<String, Any?>.string(key: String): String? = this[key] as? String
}
