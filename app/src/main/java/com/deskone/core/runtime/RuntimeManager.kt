package com.deskone.core.runtime

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Debug
import android.os.Process
import com.deskone.core.model.MemoryStatus
import com.deskone.core.model.RuntimeMode
import com.deskone.core.model.RuntimeStatus
import com.deskone.core.storage.AppPreferences
import com.deskone.data.workspace.WorkspaceRepository
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/** 本地 Linux 引擎管理层：真实导入 rootfs 归档，按上游清单校验并预留启动入口。 */
class RuntimeManager(
    private val context: Context,
    private val prefs: AppPreferences,
    private val workspaceRepository: WorkspaceRepository,
) {
    fun refreshStatus(): RuntimeStatus = RuntimeStatus(
        selectedMode = prefs.runtimeMode,
        importedArchive = prefs.importedArchiveName,
        importedArchiveBytes = prefs.importedArchiveBytes,
        importedSha256 = prefs.importedArchiveSha256,
        rootfsDirectory = prefs.rootfsDirectory,
        manifestPresent = manifestFile() != null,
        lastStartMessage = runCatching { manifestFile() }.getOrNull()?.let { "已发现 runtime/manifest.json" } ?: "实验版未捆绑 Linux rootfs；可在下方导入归档并填写解包目录",
    )

    fun selectMode(mode: RuntimeMode): RuntimeStatus {
        prefs.runtimeMode = mode
        return refreshStatus()
    }

    fun importRootfs(uri: Uri, displayName: String): RuntimeStatus {
        val resolver = context.contentResolver
        val runtimeDir = File(context.filesDir, "runtime").apply { mkdirs() }
        val safeName = displayName.replace(Regex("[^A-Za-z0-9._-]"), "_").takeLast(80).ifBlank { "rootfs.tar.xz" }
        val target = File(runtimeDir, "imported-$safeName")
        val digest = MessageDigest.getInstance("SHA-256")
        var bytes = 0L
        resolver.openInputStream(uri)?.use { input ->
            target.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count <= 0) break
                    output.write(buffer, 0, count)
                    digest.update(buffer, 0, count)
                    bytes += count
                }
            }
        } ?: error("无法读取所选文件")
        prefs.importedArchiveName = safeName
        prefs.importedArchivePath = target.absolutePath
        prefs.importedArchiveBytes = bytes
        prefs.importedArchiveSha256 = digest.digest().joinToString("") { "%02x".format(it) }
        val extracted = File(context.filesDir, "runtime/rootfs")
        if (extracted.isDirectory) prefs.rootfsDirectory = extracted.absolutePath
        return refreshStatus()
    }

    fun setRootfsDirectory(path: String): RuntimeStatus {
        prefs.rootfsDirectory = path.trim().ifBlank { null }
        return refreshStatus()
    }

    fun tryStart(): RuntimeStatus {
        val mode = prefs.runtimeMode
        val manifest = manifestFile()
        val rootfs = prefs.rootfsDirectory?.let(::File)
        val message = when {
            manifest == null -> "启动入口已预留：未发现 assets/runtime/manifest.json，请导入上游完整运行时"
            rootfs == null || !rootfs.isDirectory -> "启动入口已预留：请先把 rootfs 解包到应用可读目录并填写路径"
            mode == RuntimeMode.DIRECT_LAUNCH -> {
                val missing = DirectLaunch.unavailable(rootfs, Build.SUPPORTED_ABIS.firstOrNull() ?: "arm64-v8a")
                if (missing.isNotEmpty()) "DirectLaunch 条件未满足：${missing.take(3).joinToString("、")}" else "DirectLaunch 路径校验通过"
            }
            mode == RuntimeMode.TAWCROOT -> if (!File(rootfs, "opt/node/bin/node").isFile) "tawcroot 条件未满足：缺少 opt/node/bin/node" else "tawcroot 路径校验通过"
            else -> if (!File(rootfs, "opt/node/bin/node").isFile) "PRoot 条件未满足：缺少 opt/node/bin/node" else "PRoot 路径校验通过"
        }
        return refreshStatus().copy(lastStartMessage = message)
    }

    fun memoryStatus(): MemoryStatus {
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(info)
        @Suppress("DEPRECATION")
        val processPss = runCatching {
            activityManager.getProcessMemoryInfo(intArrayOf(Process.myPid()))?.firstOrNull()?.totalPss?.toLong() ?: 0L
        }.getOrDefault(0L)
        return MemoryStatus(
            usedBytes = (info.totalMem - info.availMem).coerceAtLeast(0L),
            totalBytes = info.totalMem,
            appPidBytes = processPss * 1024L,
        )
    }

    private fun manifestFile(): File? {
        val text = runCatching { context.assets.open("runtime/manifest.json").bufferedReader().use { it.readText() } }.getOrNull() ?: return null
        val json = runCatching { JSONObject(text) }.getOrNull() ?: return null
        return if (json.optString("runtimeVersion").isNotBlank()) File("runtime/manifest.json") else null
    }
}