package com.mio.engine.runtime

import java.io.File

/** 整套重装的真实阶段；用户目录在放回之前始终保留在环境之外。 */
enum class RecoveryStage(val label: String) {
    CLEANING("清理旧环境，用户目录已单独保留"),
    UNPACKING("解包新环境，用户目录已单独保留"),
    RESTORING("放回用户目录"),
    RESTORED("用户目录已恢复"),
}

/**
 * 运行环境无法原位升级、必须整套重装时，保住用户的 /root（登录、会话、工作区）。
 * 只在同一文件系统内改名，不复制，因此不受剩余空间影响；任何一步失败都抛出，
 * 由调用方停下，绝不在没有保住数据时删除旧环境。
 */
internal class RuntimeHomeCarry(private val base: File, private val carry: File) {
    private val rootfs = File(base, "rootfs")
    private val home = File(rootfs, "root")
    // 清理未完成的标记：存在期间残缺的旧环境不能参与安装或升级判断。
    private val retiring = File(base, "runtime.retiring")
    val interrupted: Boolean get() = retiring.exists()

    /** 从磁盘标记判断真实进度，进程重启后仍然准确；没有未完成的重装时为空。 */
    fun pending(): RecoveryStage? = when {
        interrupted -> RecoveryStage.CLEANING
        carry.isDirectory && !rootfs.isDirectory -> RecoveryStage.UNPACKING
        carry.isDirectory -> RecoveryStage.RESTORING
        else -> null
    }

    /** 把用户目录移出旧环境，再清掉旧环境。上次中断留下的 carry 才是用户数据，不能被覆盖。 */
    fun retire() {
        base.mkdirs()
        check(retiring.exists() || retiring.createNewFile()) { "无法开始重装，原环境未删除" }
        val sources = listOf(File(base, "home.carry"), home).filter { it.isDirectory }
        for (source in sources) {
            val target = if (!carry.exists()) carry else spare()
            check(source.renameTo(target)) { "无法保留用户目录，已停止重装，原环境未删除" }
        }
        for (name in listOf("rootfs", "staging", "rootfs.version", "rootfs.old", "home.carry", "engine.upgrade", "engine.prepare", "engine.done")) {
            val file = File(base, name)
            file.deleteRecursivelySafely()
            check(!file.exists()) { "旧环境清理未完成，请重试" }
        }
        check(retiring.delete()) { "旧环境清理未完成，请重试" }
    }

    /** 新环境装好后放回用户目录；重装中途被杀时，下次安装或启动会继续。 */
    fun restore() {
        if (!carry.isDirectory || !rootfs.isDirectory || interrupted) return
        // 恢复完成前主机不会启动，因此这里的 home 只会是刚解包的默认内容。
        val fresh = home.takeIf { it.exists() }?.let { current ->
            spare().also { check(current.renameTo(it)) { "无法恢复用户目录，数据仍保留在 ${carry.name}" } }
        }
        check(carry.renameTo(home)) { "无法恢复用户目录，数据仍保留在 ${carry.name}" }
        fresh?.deleteRecursivelySafely()
    }

    /** 重置前把未放回的用户目录归位，让“保留项”照常生效，其余随旧环境一起删除。 */
    fun prepareReset() {
        if (interrupted) retire()
        if (carry.isDirectory) rootfs.mkdirs()
        restore()
    }

    /** 重置完成后清掉历次中断留下的副本，避免旧登录信息残留。 */
    fun forget() {
        carry.parentFile?.listFiles { file -> file.name == carry.name || file.name.startsWith(carry.name + ".") }
            ?.forEach { it.deleteRecursivelySafely() }
    }

    private fun spare(): File = generateSequence(1) { it + 1 }
        .map { File(carry.parentFile, "${carry.name}.$it") }.first { !it.exists() }
}
