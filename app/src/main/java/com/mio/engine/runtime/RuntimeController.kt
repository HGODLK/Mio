// Modified for DeskOne: 从 dsh-go 5f65097 的 RuntimeController 精简为独立 agent-host 的
// 安装、启动、停止与诊断；不再有 DSH profile、direct launch、tawcroot 或安全模式。
package com.mio.engine.runtime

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
    /** 用户主动退出后为 true，任何入口都不能再启动主机。 */
    @Volatile private var held = false
    @Volatile private var restored = false
    private val probed = AtomicBoolean(false)
    private val homeCarry by lazy { RuntimeHomeCarry(installer.baseDir, File(app.filesDir, "runtime-home-carry")) }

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
            "recovery" to recovery()?.name,
            "recentLogs" to recentLogs(20),
        )
    }

    /** 本次运行内真正放回过用户目录才报告已恢复，失败或中断仍显示未完成的阶段。 */
    private fun recovery(): RecoveryStage? = runCatching { homeCarry.pending() }.getOrNull()
        ?: RecoveryStage.RESTORED.takeIf { restored }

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
                        if (homeCarry.interrupted) homeCarry.retire()
                        installer.install(dropKept) { done, total -> emitProgress(done, total) }
                    } catch (blocked: RuntimeUpgradeBlocked) {
                        // 旧环境无法原位升级（跨运行时、换底座或升级记录损坏）：保留整个 /root 后重新解包。
                        note("[deskone-host] incompatible legacy runtime (${blocked.message}); re-extracting clean runtime")
                        reinstallIncompatibleRuntime()
                    }
                }
                restoreUserHome()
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

    /** 用户目录整体移出后才清旧环境，保留失败会直接抛出，不继续删除。 */
    private fun reinstallIncompatibleRuntime() {
        homeCarry.retire()
        installer.install(dropKept = true) { done, total -> emitProgress(done, total) }
    }

    private fun restoreUserHome() {
        val carried = homeCarry.pending() != null
        homeCarry.restore()
        if (carried && homeCarry.pending() == null) restored = true
        // 旧版本重装中断时留下的工作区副本：只补缺失文件，全部成功后才删除。
        val legacy = File(app.filesDir, "runtime-legacy-workspace")
        if (!legacy.isDirectory) return
        runCatching {
            val target = File(installer.rootfs, "root/workspace")
            legacy.walkTopDown().filter { it.isFile }.forEach { file ->
                val copy = File(target, file.relativeTo(legacy).path)
                if (!copy.exists()) file.copyTo(copy)
            }
            legacy.deleteRecursivelySafely()
        }.onFailure { note("[deskone-host] legacy workspace kept: ${it.message}") }
    }

    /** 启动 agent-host；所有启动方式统一走 PRoot + manifest.launch.argv。 */
    fun start(onDone: (Throwable?) -> Unit = {}) {
        synchronized(this) {
            if (held) { onDone(IllegalStateException("Mio 已退出")); return }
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
                restoreUserHome()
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

    fun release() { held = false }

    /**
     * 主动退出：停止主机并等它真正退出，返回仍在运行的对象。阻塞调用，需在 IO 线程执行。
     * 启动与停止都在同一个单线程队列里，排到这里时进程已经登记或已经失败，不会漏掉启动中的主机。
     */
    fun shutdown(timeoutMs: Long): List<String> {
        synchronized(this) { held = true }
        val stopped = try {
            worker.submit<Boolean> {
                val process = pendingProcess
                if (process == null) true else {
                    synchronized(this) { expectedStop = true; phase = Phase.STOPPING }
                    process.stop(expected = true)
                    process.awaitExit(timeoutMs)
                }
            }.get(timeoutMs + 5_000, java.util.concurrent.TimeUnit.MILLISECONDS)
        } catch (_: java.util.concurrent.TimeoutException) { false }
        if (!stopped) return listOf("Agent 主机")
        synchronized(this) {
            pendingProcess = null
            baseUrl = null
            token = null
            if (phase in setOf(Phase.STOPPING, Phase.STARTING, Phase.RUNNING)) phase = Phase.INSTALLED
        }
        AgentHostService.end(app)
        emitStatus()
        return emptyList()
    }

    fun reset(keep: Set<ResetKeep> = emptySet(), onDone: (Throwable?) -> Unit) {
        stop()
        worker.execute {
            try {
                synchronized(this) { phase = Phase.STOPPING }
                pendingProcess?.stop(expected = true)
                if (!(pendingProcess?.awaitExit(10_000) ?: true)) error("旧进程没有退出")
                runtimeLogs.pauseDisk()
                homeCarry.prepareReset()
                installer.reset(keep.flatMap { it.paths })
                homeCarry.forget()
                restored = false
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
