package com.mio.state

import android.content.Context
import com.mio.engine.EngineHost
import com.mio.engine.runtime.AgentHostLaunch
import com.mio.engine.runtime.RuntimeManifest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap

data class ToolchainSpec(
    val id: String,
    val title: String,
    val description: String,
    val packages: List<String>,
    val binary: String,
    val sizePatterns: List<String>,
)

enum class ToolchainPhase { UNKNOWN, NOT_INSTALLED, INSTALLED, INSTALLING, REMOVING, ERROR }

data class ToolchainStatus(
    val phase: ToolchainPhase = ToolchainPhase.UNKNOWN,
    val usedBytes: Long = 0L,
    val progress: Float? = null,
    val message: String? = null,
)

/** 工具链清单只放 Ubuntu 官方包；安装、卸载与空间统计都发生在 guest 里。 */
object ToolchainCatalog {
    val all: List<ToolchainSpec> = listOf(
        ToolchainSpec("office", "Office 生成与验证", "ICU、字体及 Chromium Headless（需要联网下载）",
            listOf("libicu-dev", "fontconfig", "python3-venv", "ca-certificates"),
            "/opt/mio-office/bin/chromium", listOf("libicu-dev", "fontconfig", "python3-venv")),
        ToolchainSpec("java", "Java", "OpenJDK 21 headless", listOf("openjdk-21-jdk-headless"), "javac", listOf("openjdk-21-*")),
        ToolchainSpec("go", "Go", "golang-go 与标准库", listOf("golang-go"), "go", listOf("golang-*")),
        ToolchainSpec("rust", "Rust", "rustc 与 cargo", listOf("rustc", "cargo"), "cargo", listOf("rustc*", "cargo*", "libstd-rust*", "libllvm*")),
        ToolchainSpec("c", "C/C++", "build-essential（gcc / g++ / make）", listOf("build-essential"), "gcc", listOf("build-essential", "gcc*", "g++*", "libstdc++-*-dev", "libc6-dev", "make", "dpkg-dev")),
    )

    fun parseStatus(output: String, specs: List<ToolchainSpec> = all): Map<String, ToolchainStatus> {
        val lines = output.lines()
        return specs.associate { spec ->
            val installed = lines.any { it.trim() == "${spec.id}=1" }
            val kb = lines.firstNotNullOfOrNull { line ->
                val prefix = "${spec.id}_kb="
                if (line.startsWith(prefix)) line.removePrefix(prefix).trim().toLongOrNull() else null
            } ?: 0L
            spec.id to ToolchainStatus(if (installed) ToolchainPhase.INSTALLED else ToolchainPhase.NOT_INSTALLED, usedBytes = kb * 1024L)
        }
    }

    /** guest 内的只读探测脚本；用命令是否存在判断，用 dpkg Installed-Size 统计占用。 */
    fun probeScript(specs: List<ToolchainSpec> = all): String = buildString {
        append("export LC_ALL=C\n")
        for (spec in specs) {
            val exe = spec.binary
            val patterns = spec.sizePatterns.joinToString(" ") { "'$it'" }
            append("if command -v $exe >/dev/null 2>&1; then echo '${spec.id}=1'; fi\n")
            append("kb=$(dpkg-query -W -f='\${Installed-Size}\\n' $patterns 2>/dev/null | awk '{s+=\$1} END {print s+0}'); echo '${spec.id}_kb='\"\$kb\"\n")
        }
    }

    fun installScript(spec: ToolchainSpec): String = if (spec.id == "office") OfficeCheck.install else
        "export DEBIAN_FRONTEND=noninteractive\napt-get update -qq && apt-get install -y --no-install-recommends ${spec.packages.joinToString(" ")}\n"

    fun removeScript(spec: ToolchainSpec): String = if (spec.id == "office") OfficeCheck.remove else
        "export DEBIAN_FRONTEND=noninteractive\napt-get purge -y ${spec.packages.joinToString(" ")} && apt-get autoremove -y\n"
}

/**
 * 按需工具链：直接以 PRoot 进入同一个 rootfs 运行 apt-get（不经 agent-host），
 * 因此不会触发 TerminalController 的 30 秒单次命令超时，也没有改动它的逻辑。
 */
class ToolchainController(
    private val context: Context,
    private val engineHost: EngineHost,
    private val scope: CoroutineScope,
) {
    private val _statuses = MutableStateFlow<Map<String, ToolchainStatus>>(emptyMap())
    val statuses: StateFlow<Map<String, ToolchainStatus>> = _statuses.asStateFlow()
    private val jobs = ConcurrentHashMap<String, kotlinx.coroutines.Job>()
    private var started = false
    private val rootfs get() = File(context.filesDir, "runtime/rootfs")

    fun start() {
        if (started) return
        started = true
        scope.launch {
            engineHost.status.collect { status -> if (status.installedVersion != null || status.ready) refresh() }
        }
    }

    fun refresh() {
        if (!rootfs.isDirectory) return
        scope.launch {
            val output = runGuest(ToolchainCatalog.probeScript(), 30_000L).first
            val parsed = ToolchainCatalog.parseStatus(output)
            _statuses.update { current ->
                parsed.mapValues { (id, next) ->
                    val currentStatus = current[id]
                    if (currentStatus != null && currentStatus.phase in setOf(ToolchainPhase.INSTALLING, ToolchainPhase.REMOVING)) currentStatus else next
                }
            }
        }
    }

    fun install(id: String) {
        val spec = ToolchainCatalog.all.firstOrNull { it.id == id } ?: return
        runCommand(spec, install = true)
    }

    fun uninstall(id: String) {
        val spec = ToolchainCatalog.all.firstOrNull { it.id == id } ?: return
        runCommand(spec, install = false)
    }

    private fun runCommand(spec: ToolchainSpec, install: Boolean) {
        if (jobs[spec.id]?.isActive == true) return
        if (!rootfs.isDirectory) {
            _statuses.update { it + (spec.id to ToolchainStatus(ToolchainPhase.ERROR, message = "运行时没起来：运行环境尚未解包")) }
            return
        }
        val initial = ToolchainPhase.INSTALLING.takeIf { install } ?: ToolchainPhase.REMOVING
        _statuses.update { it + (spec.id to ToolchainStatus(initial, progress = if (install) 0f else null, message = if (install) "准备 apt-get…" else "正在卸载…")) }
        jobs[spec.id] = scope.launch {
            val script = if (install) ToolchainCatalog.installScript(spec) else ToolchainCatalog.removeScript(spec)
            var lines = 0
            val (output, code) = withContext(Dispatchers.IO) {
                if (install && spec.id == "office") {
                    try {
                        OfficeCheck.fonts(context, rootfs)
                    } catch (_: java.io.IOException) {
                        return@withContext "无法准备 Office 字体，请检查可用空间" to -1
                    }
                }
                runGuest(script, timeoutMs = 30 * 60_000L) { line ->
                    lines += 1
                    val progress = if (install) (lines / 80f).coerceIn(0f, 0.95f) else null
                    _statuses.update { it + (spec.id to ToolchainStatus(initial, progress = progress, message = line.take(160))) }
                }
            }
            if (code == 0) {
                val probe = withContext(Dispatchers.IO) { runGuest(ToolchainCatalog.probeScript(listOf(spec)), 30_000L).first }
                val next = ToolchainCatalog.parseStatus(probe, listOf(spec))[spec.id] ?: ToolchainStatus(ToolchainPhase.UNKNOWN)
                _statuses.update { it + (spec.id to if (install) next else next.copy(phase = ToolchainPhase.NOT_INSTALLED, usedBytes = 0L)) }
            } else {
                val tail = output.lines().filter { it.isNotBlank() }.takeLast(2).joinToString(" ").take(240)
                _statuses.update { it + (spec.id to ToolchainStatus(ToolchainPhase.ERROR, message = (if (install) "安装失败" else "卸载失败") + "（退出码 $code）：$tail")) }
            }
            jobs.remove(spec.id)
        }
    }

    private fun runGuest(script: String, timeoutMs: Long, onLine: (String) -> Unit = {}): Pair<String, Int> {
        val manifest = runCatching { RuntimeManifest.load(context) }.getOrNull() ?: return "构建缺资源：runtime/manifest.json 不存在" to -2
        val tmp = File(context.cacheDir, "proot-tmp").apply { mkdirs() }
        val argv = AgentHostLaunch.prootArgv(
            context.applicationInfo.nativeLibraryDir, rootfs, tmp.absolutePath, manifest,
            extraEnv = mapOf("DEBIAN_FRONTEND" to "noninteractive"),
            guestArgv = listOf("/bin/sh", "-c", script),
        )
        val builder = ProcessBuilder(argv).directory(context.filesDir)
        builder.environment().apply {
            clear()
            putAll(AgentHostLaunch.hostEnv(manifest, rootfs, tmp.absolutePath, context.applicationInfo.nativeLibraryDir))
        }
        val process = runCatching { builder.redirectErrorStream(true).start() }.getOrElse { return "启动工具链命令失败：${it.message}" to -1 }
        val output = StringBuilder()
        val reader = Thread {
            runCatching {
                process.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        synchronized(output) { output.appendLine(line) }
                        onLine(line)
                    }
                }
            }
        }.also { it.isDaemon = true; it.start() }
        val deadline = System.currentTimeMillis() + timeoutMs
        while (process.isAlive && System.currentTimeMillis() < deadline) {
            Thread.sleep(80)
        }
        val timedOut = process.isAlive
        if (timedOut) process.destroyForcibly()
        val code = runCatching { process.waitFor() }.getOrDefault(-1)
        reader.join(1500)
        val text = synchronized(output) { output.toString() }
        return text to (if (timedOut) -3 else code)
    }
}
