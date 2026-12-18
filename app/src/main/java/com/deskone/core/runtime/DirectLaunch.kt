package com.deskone.core.runtime

import java.io.File

/**
 * 按上游 DirectLaunch 的关键约束校验 rootfs 与 glibc loader 路径。
 * 该入口只做路径规划和条件检查，不在 Windows 上执行任何 Linux 运行时脚本。
 */
object DirectLaunch {
    const val PRELOAD = "opt/dsh-go/direct/preload.mjs"

    fun loaderPath(abi: String): String = when (abi) {
        "x86_64" -> "opt/dsh-go/direct/ld-linux-x86-64.so.2"
        else -> "opt/dsh-go/direct/ld-linux-aarch64.so.1"
    }

    fun unavailable(rootfs: File, abi: String): List<String> = buildList {
        val required = listOf(
            PRELOAD,
            "opt/dsh-go/direct/dns.mjs",
            "opt/dsh-go/direct/modules.mjs",
            "opt/dsh-go/direct/native-addons.json",
            loaderPath(abi),
            "opt/node/bin/node",
        )
        required.filterNot { File(rootfs, it).isFile }.forEach { add("缺少 $it") }
    }

    fun launchArgv(rootfs: File, template: List<String>): List<String> =
        template.map { arg -> arg.replace("{rootfs}", rootfs.absolutePath) }
}