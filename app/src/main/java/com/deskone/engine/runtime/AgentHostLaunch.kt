// Modified for DeskOne: 由 dsh-go 5f65097 的 proot 启动模板改写，只启动 manifest.launch.argv。
package com.deskone.engine.runtime

import java.io.File

/** 组装 proot 与 guest 环境；纯函数，便于单测 argv，不接触 Android API。 */
object AgentHostLaunch {
    const val INFO_ROOT_MARKER = "DSH_GO_RUNTIME_ROOT"
    /** 宿主侧原生系统提示词在 guest 环境中的变量名；仅非空时注入。 */
    const val NATIVE_SYSTEM_PROMPT_ENV = "DESKONE_NATIVE_SYSTEM_PROMPT"

    fun expand(value: String, rootfs: File, nativeLibDir: String, tmpDir: String, port: Int? = null): String {
        val vars = buildMap {
            put("{NATIVE_LIB_DIR}", nativeLibDir)
            put("{ROOTFS}", rootfs.canonicalPath)
            put("{TMP}", tmpDir)
            if (port != null) put("{PORT}", port.toString())
        }
        return vars.entries.fold(value) { acc, (key, replacement) -> acc.replace(key, replacement) }
    }

    /** 注意：manifest 的 launch.argv 是 guest 命令；proot 前缀统一在这里生成。 */
    fun guestEnv(rootfs: File, extra: Map<String, String> = emptyMap()): LinkedHashMap<String, String> = linkedMapOf(
        "HOME" to "/root",
        "USER" to "root",
        "LOGNAME" to "root",
        "SHELL" to "/bin/bash",
        "PATH" to "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin:$DEVICE_TOOLS/bin",
        "LD_LIBRARY_PATH" to "$DEVICE_TOOLS/lib",
        "PYTHONPATH" to "$DEVICE_TOOLS/python",
        "DESK_DEVICE_SOCKET" to deviceSocket,
        "ADB_SERVER_SOCKET" to "localfilesystem:/tmp/deskone-adb",
        "LANG" to "C.UTF-8",
        "TERM" to "xterm-256color",
        "TMPDIR" to "/tmp",
        "XDG_DATA_DIRS" to "/usr/local/share:/usr/share:/system",
        "AGY_CLI_DISABLE_AUTO_UPDATE" to "true",
        "DISABLE_AUTOUPDATER" to "1",
        "PI_SKIP_VERSION_CHECK" to "1",
        "NO_UPDATE_NOTIFIER" to "1",
        "NPM_CONFIG_UPDATE_NOTIFIER" to "false",
        "NODE_OPTIONS" to "--dns-result-order=ipv4first",
        "DSH_GO_GATEWAY_HOST" to "127.0.0.1",
        INFO_ROOT_MARKER to rootfs.canonicalPath,
    ).apply { putAll(extra) }

    /**
     * 传给 guest 的额外环境：桌面开关固定开启；原生系统提示词只在非空时注入，
     * 避免空变量让后端误以为配置了一份提示词。
     */
    fun launchExtraEnv(extra: Map<String, String> = emptyMap(), nativePrompt: String = ""): LinkedHashMap<String, String> =
        linkedMapOf<String, String>().apply {
            putAll(extra)
            put("DESKONE_BROWSER", "1")
            put("DESKONE_ACP", "1")
            if (nativePrompt.isNotEmpty()) put(NATIVE_SYSTEM_PROMPT_ENV, nativePrompt)
        }

    fun prootArgv(
        nativeLibDir: String,
        rootfs: File,
        tmpDir: String,
        manifest: RuntimeManifest,
        extraEnv: Map<String, String> = emptyMap(),
        guestArgv: List<String> = manifest.launchArgv,
        hostModules: List<File> = emptyList(),
        overlayTargets: Map<String, String> = emptyMap(),
        phoneStorageBinds: List<String> = emptyList(),
    ): List<String> {
        require(guestArgv.isNotEmpty()) { "runtime manifest has no launch.argv" }
        val root = rootfs.canonicalPath
        val tmp = File(tmpDir).absolutePath
        val argv = ArrayList<String>()
        argv += "$nativeLibDir/libproot.so"
        argv += listOf("--kill-on-exit", "--link2symlink", "--sysvipc", "-L", "-0", "--rootfs=$root", "--cwd=/root")
        hostModules.forEach { file ->
            val target = overlayTargets[file.name] ?: ("/opt/deskone/agent-host/lib/agents/" + file.name)
            argv += listOf("-b", file.absolutePath + ":" + target)
        }
        argv += listOf("-b", "/dev")
        argv += listOf("-b", "/dev/urandom:/dev/random")
        argv += listOf("-b", "/proc")
        argv += listOf("-b", "/proc/self/fd:/dev/fd")
        argv += listOf("-b", "/proc/self/fd/0:/dev/stdin")
        argv += listOf("-b", "/proc/self/fd/1:/dev/stdout")
        argv += listOf("-b", "/proc/self/fd/2:/dev/stderr")
        argv += listOf("-b", "/sys")
        argv += listOf("-b", "$root/var/lib/deskone/empty:/sys/fs/selinux")
        argv += listOf("-b", "$root/var/lib/deskone/shm:/dev/shm")
        argv += listOf("-b", "/system")
        argv += listOf("-b", "/apex")
        // 全盘读取时才由调用方传入手机共享存储映射（host:guest 或 host），默认不挂载。
        phoneStorageBinds.forEach { bind -> argv += listOf("-b", bind) }
        argv += listOf("/usr/bin/env", "-i")
        guestEnv(rootfs, extraEnv).forEach { (key, value) -> argv += "$key=$value" }
        guestArgv.forEach { arg ->
            // agent-host 的 manifest 使用 --port 0，让主机自己选回环端口并在 stdout/host.json 报告。
            val chosen = if (arg == "{PORT}") "0" else arg
            argv += expand(chosen, rootfs, nativeLibDir, tmp)
        }
        return argv
    }

    fun hostEnv(manifest: RuntimeManifest, rootfs: File, tmpDir: String, nativeLibDir: String): LinkedHashMap<String, String> =
        linkedMapOf(
            "PATH" to "/system/bin:/system/xbin",
            "HOME" to rootfs.absolutePath,
            "TMPDIR" to tmpDir,
            "ANDROID_ROOT" to (System.getenv("ANDROID_ROOT") ?: "/system"),
            "ANDROID_DATA" to (System.getenv("ANDROID_DATA") ?: "/data"),
            "PROOT_TMP_DIR" to tmpDir,
        ).apply {
            manifest.launchEnv.forEach { (key, value) -> put(key, expand(value, rootfs, nativeLibDir, tmpDir)) }
        }

    fun hostJsonPath(rootfs: File): File = File(rootfs, "root/.deskone/agent-host/host.json")
}
