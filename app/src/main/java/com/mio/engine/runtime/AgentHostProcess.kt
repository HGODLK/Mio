// Modified for DeskOne: 从 dsh-go 5f65097 的 DshProcess 精简，只以 proot 运行 manifest.launch.argv。
package com.mio.engine.runtime

import android.content.Context
import com.mio.data.workspace.WorkspaceMount
import android.os.Build
import android.os.Process as AndroidProcess
import android.system.Os
import android.system.OsConstants
import com.mio.core.storage.AppPreferences
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * 以 proot 运行独立 agent-host。就绪判据是真正收到 Bearer 鉴权的健康检查 200，
 * 端点优先取 <dataDir>/host.json，轮询等待期间也可由 stdout 的 token URL 提供。
 */
class AgentHostProcess(
    private val context: Context,
    private val manifest: RuntimeManifest,
    private val rootfs: File,
    private val listener: Listener,
) {
    interface Listener {
        fun onLog(line: String, stream: String)
        fun onReady(source: AgentHostProcess, baseUrl: String, token: String)
        fun onExit(source: AgentHostProcess, code: Int, expected: Boolean)
        fun onStartupFailure(source: AgentHostProcess)
    }

    @Volatile private var process: Process? = null
    @Volatile private var stopping = false
    @Volatile private var expectedExit = false
    @Volatile private var readyReported = false
    @Volatile private var observedLine: String? = null
    @Volatile var startupError: String? = null
        private set
    private var waiter: Thread? = null
    private var stopper: Thread? = null

    fun start(extraEnv: Map<String, String> = emptyMap()) {
        check(process == null) { "already started" }
        // 每次启动读取一次设置快照：全盘挂载与原生提示词只影响本次新进程；
        // 运行中改设置不碰正在运行的进程，由 EngineHost.restart 停旧起新后生效。
        val prefs = AppPreferences(context)
        // Android 10 及以下旧存储模型会把 Android/data、Android/obb 一并暴露，故全盘读取只对 Android 11+ 开放。
        val granted = PhoneStorage.supportsFullRead(Build.VERSION.SDK_INT) && PhoneStorage.isGranted(context)
        val bindPhoneStorage = PhoneStorage.shouldBind(prefs.agentFileAccessMode, granted)
        val projects = com.mio.data.workspace.WorkspaceRepository(context).projects
        val selectedId = prefs.selectedProjectId
        val scoped = if (granted) com.mio.data.workspace.workspaceBinds(
            projects, selectedId, bindPhoneStorage,
        ) else emptyList()
        WorkspaceMount.active = WorkspaceMount.expected(bindPhoneStorage,
            projects.find { it.id == selectedId && it.guestPath in scoped })
        val phoneStorageBinds = (if (bindPhoneStorage) PhoneStorage.binds() else emptyList()) + scoped
        // `/root/手机存储` 快捷方式与本次挂载条件保持一致：仅全盘读取且已授权时存在，否则移除。
        PhoneStorage.syncShortcut(rootfs, bindPhoneStorage)
        val nativePrompt = prefs.promptInjection.effectiveNative
        val environmentGuide = when {
            bindPhoneStorage -> com.mio.state.devicePathGuide()
            scoped.isNotEmpty() -> "当前工作目录直连所选工作区，修改会直接写入原文件。"
            else -> ""
        }
        val hostPrompt = listOf(nativePrompt, environmentGuide).filter { it.isNotBlank() }.joinToString("\n")
        // 规则目录异常不能阻断其他后端启动，也不记录规则正文。
        runCatching { syncAgyRule(rootfs, nativePrompt) }.onFailure {
            android.util.Log.w("DeskOne", "Antigravity 全局规则同步失败")
        }
        runCatching { registerAgyHistory(rootfs) }.onFailure {
            android.util.Log.w("DeskOne", "Antigravity 子代理索引不可用")
        }
        val tmp = File(context.cacheDir, "proot-tmp").apply { mkdirs() }
        val nativeLibDir = context.applicationInfo.nativeLibraryDir
        val hostJson = AgentHostLaunch.hostJsonPath(rootfs)
        // 崩溃残留的 host.json 里也有凭据；启动前清掉，只信这一次主机写出的文件。
        hostJson.delete()
        // 仅给本次主机进程挂载 APK 配套模块，升级时保留原有运行环境与已安装后端。
        val modules = listOf(
            "hub.js", "browser-mcp.mjs", "acp-env.js", "deskone-acp.mjs",
            "channels.js", "api-keys.js", "commands.js", "gateway.js", "login.js",
            "subagent-settings.js", "subagent-messages.js", "agent-install.js", "agy-history.mjs", "mio-login.mjs", "mio-account.mjs", "mio-title.mjs",
        ).map { name ->
            File(tmp, name).also { file ->
                context.assets.open(name).use { input -> file.outputStream().use { input.copyTo(it) } }
            }
        }
        // 覆盖 rootfs 中 vendored ACP 后端，补上 DSH 的 fork/rewind 客户端转发；不触碰基础运行时与已安装后端。
        val vendorOverlay = File(tmp, "deskone-agent-backends.mjs").also { file ->
            context.assets.open("deskone-agent-backends.mjs").use { input -> file.outputStream().use { input.copyTo(it) } }
        }
        val office = runCatching { officeTools(context) }.getOrNull()
        val serial = serialTool(context)
        val tools = deviceTools(context)
        val targets = mutableMapOf(tools.name to DEVICE_TOOLS, serial.name to SERIAL_TOOL, vendorOverlay.name to "/opt/deskone/agent-host/lib/vendor/agent-backends/agent-backends.mjs")
        if (office != null) targets[office.name] = "/opt/deskone/office"
        val argv = AgentHostLaunch.prootArgv(
            nativeLibDir = nativeLibDir,
            rootfs = rootfs,
            tmpDir = tmp.absolutePath,
            manifest = manifest,
            extraEnv = AgentHostLaunch.launchExtraEnv(extraEnv, hostPrompt),
            hostModules = modules + vendorOverlay + serial + tools + listOfNotNull(office),
            overlayTargets = targets,
            phoneStorageBinds = phoneStorageBinds,
        )
        val builder = ProcessBuilder(argv).directory(context.filesDir)
        val env = builder.environment()
        env.clear()
        env.putAll(AgentHostLaunch.hostEnv(manifest, rootfs, tmp.absolutePath, nativeLibDir))
        listener.onLog("[deskone-host] launching proot + agent-host", "system")
        val p = builder.start()
        process = p
        val out = pump(p.inputStream.bufferedReader(), "stdout")
        val err = pump(p.errorStream.bufferedReader(), "stderr")
        waiter = thread(name = "agent-host-wait", isDaemon = true) {
            val code = try { p.waitFor() } catch (_: InterruptedException) { -1 }
            try { out.join(2000); err.join(2000) } catch (_: InterruptedException) {}
            val stopThread = synchronized(this) {
                if (process === p) process = null
                stopper
            }
            stopThread?.join()
            listener.onExit(this, code, expectedExit)
        }
        thread(name = "agent-host-ready", isDaemon = true) { awaitReady(p, hostJson) }
    }

    private fun awaitReady(p: Process, hostJson: File) {
        val deadline = System.currentTimeMillis() + TOKEN_TIMEOUT_MS
        var lastError = ""
        while (System.currentTimeMillis() < deadline && !stopping && p.isAlive) {
            val endpoint = runCatching { AgentHostEndpointParser.fromHostJson(hostJson.readText()) }.getOrNull()
                ?: observedLine?.let(AgentHostEndpointParser::fromLaunchLine)
            if (endpoint != null) {
                val result = runCatching { ping(endpoint) }
                if (result.getOrDefault(false)) {
                    synchronized(this) {
                        if (readyReported || stopping) return
                        readyReported = true
                    }
                    listener.onReady(this, endpoint.baseUrl, endpoint.token)
                    return
                }
                lastError = result.exceptionOrNull()?.message ?: "健康检查未返回 200"
            }
            try { Thread.sleep(100) } catch (_: InterruptedException) { return }
        }
        if (!stopping && p.isAlive) {
            failStart("等待 agent-host 就绪超时（${TOKEN_TIMEOUT_MS / 1000}s）" + lastError.takeIf { it.isNotBlank() }?.let { "：$it" }.orEmpty())
        }
    }

    /** 不经过业务通道的只读探活；每次新连接，避免复用半开池。 */
    internal fun ping(endpoint: AgentHostEndpoint): Boolean {
        val connection = URL("${endpoint.baseUrl}/dsh-go/v1/agent-host?ping=1").openConnection() as HttpURLConnection
        return try {
            connection.connectTimeout = 500
            connection.readTimeout = 1500
            connection.requestMethod = "GET"
            connection.useCaches = false
            connection.setRequestProperty("Authorization", endpoint.bearer)
            connection.responseCode == 200
        } finally {
            connection.disconnect()
        }
    }

    /** 由进程退出、超时或启动异常进入；只清理一次且报告预期的退出。 */
    @Synchronized fun failStart(message: String) {
        if (stopping) return
        startupError = message
        listener.onLog("[deskone-host] start failed: $message", "system")
        listener.onStartupFailure(this)
        stop(expected = false)
    }

    @Synchronized fun stop(expected: Boolean = true) {
        stopping = true
        if (expected) expectedExit = true
        if (stopper != null) return
        val p = process ?: return
        stopper = thread(name = "agent-host-stop", isDaemon = true) {
            try {
                val pid = runCatching { JSONObject(AgentHostLaunch.hostJsonPath(rootfs).readText()).optLong("pid", 0L) }.getOrDefault(0L)
                if (pid > 0 && p.isAlive) {
                    // host.json 是本次启动写出的；确认 UID 后再发 SIGTERM，让 Node 正常关闭子 Agent。
                    runCatching { if (pid <= Int.MAX_VALUE && Os.stat("/proc/$pid").st_uid == AndroidProcess.myUid()) Os.kill(pid.toInt(), OsConstants.SIGTERM) }
                    p.waitFor(5, TimeUnit.SECONDS)
                }
                if (p.isAlive) {
                    p.destroy()
                    p.waitFor(1500, TimeUnit.MILLISECONDS)
                }
            } catch (_: Exception) {
            } finally {
                if (p.isAlive) p.destroyForcibly()
                runCatching { p.waitFor() }
            }
        }
    }

    fun awaitExit(millis: Long = 0L): Boolean {
        val ending = waiter ?: stopper ?: return true
        ending.join(millis)
        return !ending.isAlive
    }

    private fun pump(reader: java.io.BufferedReader, stream: String) = thread(name = "agent-host-$stream", isDaemon = true) {
        try {
            reader.useLines { lines ->
                lines.forEach { line ->
                    listener.onLog(line, stream)
                    if (observedLine == null && AgentHostEndpointParser.fromLaunchLine(line) != null) observedLine = line
                }
            }
        } catch (_: Exception) {
        }
    }

    companion object {
        private const val TOKEN_TIMEOUT_MS = 180_000L
    }
}

/** 一次 sync(2)：复制与重命名落盘后再发布版本标记。 */
internal fun syncFilesystems() {
    val sync = ProcessBuilder("/system/bin/sync").redirectErrorStream(true).start()
    sync.inputStream.use { it.readBytes() }
    val code = sync.waitFor()
    if (code != 0) throw java.io.IOException("sync exited with $code")
}
