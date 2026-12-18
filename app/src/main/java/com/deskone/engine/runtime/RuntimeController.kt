// Modified for DeskOne: 从 dsh-go 5f65097 的 RuntimeController 精简为独立 agent-host 的
// 安装、启动、停止与诊断；不再有 DSH profile、direct launch、tawcroot 或安全模式。
package com.deskone.engine.runtime

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class RuntimeController private constructor(private val app: Context) : AgentHostProcess.Listener {
    enum class Phase(val wire: String) {
        NOT_INSTALLED("notInstalled"), INSTALLING("installing"), INSTALLED("installed"),
        STARTING("starting"), RUNNING("running"), STOPPING("stopping"), ERROR("error"),
    }

    fun interface EventSink {
        fun emit(event: Map<String, Any?>)
    }

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "deskone-runtime") }
    private val sinks = LinkedHashSet<EventSink>()
    private val logDir = File(app.filesDir, "runtime/logs")
    private val runtimeLogs = RuntimeLogs(
        File(logDir, "agent-host.log"), SystemClock::elapsedRealtime,
        post = { action -> main.post { action() } },
        deliver = { entries ->
            val event = mapOf("type" to "logs", "entries" to entries.map { it.toMap() })
            synchronized(sinks) { sinks.toList() }.forEach { it.emit(event) }
        },
    )
    val manifest: RuntimeManifest by lazy { RuntimeManifest.load(app) }
    private val installer by lazy { RuntimeInstaller(app, manifest, ::note) }

    @Volatile var phase: Phase = Phase.NOT_INSTALLED
        private set
    @Volatile private var baseUrl: String? = null
    @Volatile private var token: String? = null
    @Volatile private var error: String? = null
    @Volatile private var pendingProcess: AgentHostProcess? = null
    @Volatile private var expectedStop = false
    private val probed = AtomicBoolean(false)

    init {
        worker.execute {
            try {
                val current = installer.isCurrent()
                synchronized(this) { if (phase == Phase.NOT_INSTALLED && error == null) phase = if (current) Phase.INSTALLED else Phase.NOT_INSTALLED }
            } catch (e: Exception) {
                synchronized(this) {
                    if (error == null) { phase = Phase.ERROR; error = "构建产物不可用：${e.message ?: e.javaClass.simpleName}" }
                }
            } finally { probed.set(true) }
        }
    }

    fun addSink(sink: EventSink) = synchronized(sinks) { sinks += sink }
    fun removeSink(sink: EventSink) = synchronized(sinks) { sinks -= sink }

    fun status(): Map<String, Any?> {
        val info = manifest
        return mapOf(
            "phase" to phase.wire,
            "baseUrl" to baseUrl,
            "token" to token,
            "error" to error,
            "bundledVersion" to info.runtimeVersion,
            "installedVersion" to runCatching { installer.installedVersion() }.getOrNull(),
            "agentHostVersion" to info.agentHostVersion,
            "nodeVersion" to info.nodeVersion,
            "abi" to info.abi,
            "recentLogs" to recentLogs(20),
        )
    }

    private fun emitStatus() {
        val event = mapOf("type" to "status", "status" to runCatching { status() }.getOrNull())
        if (event["status"] == null) return
        synchronized(sinks) { sinks.toList() }.forEach { it.emit(event) }
    }

    private fun emitProgress(done: Long, total: Long) {
        val event = mapOf("type" to "progress", "done" to done, "total" to total)
        synchronized(sinks) { sinks.toList() }.forEach { it.emit(event) }
    }

    fun install(dropKept: Boolean = false, onDone: (Throwable?) -> Unit) {
        synchronized(this) {
            if (phase == Phase.INSTALLING) { onDone(null); return }
            if (phase == Phase.STARTING || phase == Phase.RUNNING) { onDone(IllegalStateException("请先停止 Agent 主机")); return }
            phase = Phase.INSTALLING
            error = null
        }
        emitStatus()
        worker.execute {
            try {
                if (!installer.isCurrent()) {
                    try {
                        installer.install(dropKept) { done, total -> emitProgress(done, total) }
                    } catch (blocked: RuntimeUpgradeBlocked) {
                        // 第一轮打包的是 DSH 引擎运行时，身份与现在的独立 agent-host 不同。
                        // 这是跨运行时迁移，不是同一底座的引擎升级：保留旧 /root/workspace 后重新解包。
                        note("[deskone-host] incompatible legacy runtime (${blocked.message}); re-extracting clean runtime")
                        reinstallIncompatibleRuntime()
                    }
                }
                synchronized(this) { phase = Phase.INSTALLED; error = null }
                emitStatus()
                main.post { onDone(null) }
            } catch (e: Throwable) {
                synchronized(this) { phase = Phase.ERROR; error = "解包失败：${e.message ?: e.javaClass.simpleName}" }
                note("[deskone-host] install failed: ${e.message}")
                emitStatus()
                main.post { onDone(e) }
            }
        }
    }

    private fun reinstallIncompatibleRuntime() {
        val base = installer.baseDir
        val oldRoot = installer.rootfs
        val legacyWorkspace = File(oldRoot, "root/workspace")
        val preserved = File(app.filesDir, "runtime-legacy-workspace")
        if (legacyWorkspace.isDirectory && !preserved.exists()) {
            runCatching { legacyWorkspace.copyRecursively(preserved, overwrite = false) }
        }
        for (name in listOf("rootfs", "staging", "rootfs.version", "rootfs.old", "home.carry", "engine.upgrade", "engine.prepare", "engine.done")) {
            File(base, name).deleteRecursively()
        }
        installer.install(dropKept = true) { done, total -> emitProgress(done, total) }
        if (preserved.isDirectory && installer.rootfs.isDirectory) {
            runCatching {
                val target = File(installer.rootfs, "root/workspace")
                preserved.copyRecursively(target, overwrite = false)
                preserved.deleteRecursively()
            }
        }
    }

    /** 启动 agent-host；所有启动方式统一走 PRoot + manifest.launch.argv。 */
    fun start(onDone: (Throwable?) -> Unit = {}) {
        synchronized(this) {
            if (phase == Phase.STARTING || phase == Phase.RUNNING) { onDone(null); return }
            if (phase == Phase.INSTALLING) { onDone(IllegalStateException("运行环境还在解包")); return }
            phase = Phase.STARTING
            error = null
            baseUrl = null
            token = null
            expectedStop = false
        }
        emitStatus()
        AgentHostService.begin(app)
        worker.execute {
            try {
                val info = manifest
                check(installer.isCurrent()) { "运行环境尚未安装" }
                val process = AgentHostProcess(app, info, installer.rootfs, this)
                pendingProcess = process
                process.start()
                main.post { onDone(null) }
            } catch (e: Throwable) {
                fail("启动失败：${e.message ?: e.javaClass.simpleName}")
                main.post { onDone(e) }
            }
        }
    }

    fun stop() {
        val process = pendingProcess ?: run {
            if (phase == Phase.RUNNING || phase == Phase.STARTING) { phase = Phase.INSTALLED; emitStatus() }
            return
        }
        expectedStop = true
        phase = Phase.STOPPING
        emitStatus()
        worker.execute { process.stop(expected = true) }
    }

    fun reset(keep: Set<ResetKeep> = emptySet(), onDone: (Throwable?) -> Unit) {
        stop()
        worker.execute {
            try {
                synchronized(this) { phase = Phase.STOPPING }
                pendingProcess?.stop(expected = true)
                if (!(pendingProcess?.awaitExit(10_000) ?: true)) error("旧进程没有退出")
                runtimeLogs.pauseDisk()
                installer.reset(keep.flatMap { it.paths })
                runtimeLogs.resumeDisk()
                synchronized(this) {
                    pendingProcess = null
                    phase = Phase.NOT_INSTALLED
                    error = null
                    baseUrl = null
                    token = null
                }
                emitStatus()
                main.post { onDone(null) }
            } catch (e: Throwable) {
                synchronized(this) { phase = Phase.ERROR; error = "重置失败：${e.message}" }
                emitStatus()
                main.post { onDone(e) }
            }
        }
    }

    fun recentLogs(lines: Int = 200): List<String> = runtimeLogs.recent(lines)

    fun note(line: String) = runtimeLogs.accept(line, "system")

    private fun fail(reason: String) {
        synchronized(this) {
            phase = Phase.ERROR
            error = reason
            baseUrl = null
            token = null
        }
        note("[deskone-host] $reason")
        AgentHostService.end(app)
        emitStatus()
    }

    // AgentHostProcess.Listener
    override fun onLog(line: String, stream: String) = runtimeLogs.accept(line, stream)

    override fun onReady(source: AgentHostProcess, baseUrl: String, token: String) {
        synchronized(this) {
            if (expectedStop || source !== pendingProcess) return
            this.baseUrl = baseUrl
            this.token = token
            this.error = null
            this.phase = Phase.RUNNING
            note("[deskone-host] ready at $baseUrl")
        }
        emitStatus()
    }

    override fun onStartupFailure(source: AgentHostProcess) {
        val message = source.startupError ?: "主机没有报告就绪"
        synchronized(this) { if (source === pendingProcess) { phase = Phase.ERROR; error = message } }
        AgentHostService.end(app)
        emitStatus()
    }

    override fun onExit(source: AgentHostProcess, code: Int, expected: Boolean) {
        if (source !== pendingProcess) return
        val wasStopping = expected || expectedStop || phase == Phase.STOPPING
        val tail = recentLogs(20)
        synchronized(this) {
            pendingProcess = null
            baseUrl = null
            token = null
            if (wasStopping) {
                phase = Phase.INSTALLED
                error = null
            } else {
                phase = Phase.ERROR
                error = (source.startupError ?: "进程退出（退出码 $code）") + if (tail.isNotEmpty()) "\n最后 20 行日志：\n" + tail.joinToString("\n") else ""
            }
        }
        AgentHostService.end(app)
        emitStatus()
    }

    companion object {
        @Volatile private var instance: RuntimeController? = null
        fun get(app: Context): RuntimeController = instance ?: synchronized(this) {
            instance ?: RuntimeController(app.applicationContext).also { instance = it }
        }
        fun peekPhase(): Phase? = instance?.phase
    }
}
