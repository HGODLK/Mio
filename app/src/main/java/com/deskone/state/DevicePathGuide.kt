package com.deskone.state

import com.deskone.engine.runtime.PhoneStorage
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 只暴露已授权的挂载点和匹配的共享目录，不把私人文件清单放入提示词。 */
internal suspend fun FeatureSettingsController.devicePathGuide(): String {
    if (!fullAccessActive() || runtimeRestartPending.value) return ""
    val guide = withContext(Dispatchers.IO) {
        val root = File(PhoneStorage.hostRoot())
        if (!root.canRead()) return@withContext ""
        val shared = root.listFiles()?.filter { it.isDirectory }?.map { it.name }.orEmpty()
        devicePathHint(root.path, shared)
    }
    return if (fullAccessActive() && !runtimeRestartPending.value) guide else ""
}

internal fun devicePathHint(root: String, names: List<String>): String {
    val shared = names.filter { it.matches(Regex("""(?i)[$]?mumu[ _-]*(?:shared[ _-]*folders?|共享文件夹|共享目录|shared|共享)""")) }
    return buildString {
        append("已授权手机共享存储，直接使用文件或终端工具访问 /sdcard（同 $root），下载目录为 /sdcard/Download。")
        append("手机绝对路径按原路径访问。查找模拟器共享目录时先列出 /sdcard/ 和 /storage/，不能只检查 /mnt 和 /media。")
        if (shared.isNotEmpty()) {
            append("本机发现 MuMu 共享目录，命令中保留单引号避免变量展开：")
            append(shared.joinToString("、") { "'/sdcard/$it'" })
        }
        append("只处理用户指定的文件，写入前确认目录可写，写入后核对结果。")
    }
}
