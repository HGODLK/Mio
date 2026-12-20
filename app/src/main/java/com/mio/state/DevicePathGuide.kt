package com.mio.state

import com.mio.engine.runtime.PhoneStorage
import java.io.File

/** 主机启动时仅在全盘挂载模式下生成原生提示，不将文件清单拼入消息。 */
internal fun devicePathGuide(): String {
    val root = File(PhoneStorage.hostRoot())
    if (!root.canRead()) return ""
    val shared = root.listFiles()?.filter { it.isDirectory }?.map { it.name }.orEmpty()
    return devicePathHint(root.path, shared)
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
