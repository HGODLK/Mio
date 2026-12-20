package com.mio.engine.runtime

import com.mio.core.model.PromptInjectionSettings
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AgentHostLaunchTest {
    private val manifest = RuntimeManifest.fromJson(
        JSONObject().put("runtimeVersion", "r2").put("abi", "arm64-v8a").put("agentHostVersion", "0.1.0").put("rootfs", "rootfs.tar.xz")
            .put("launch", JSONObject().put("argv", JSONArray(listOf(
                "/usr/local/bin/node", "/opt/deskone/agent-host/bin/dsh-go-agents.js", "serve",
                "--host", "127.0.0.1", "--port", "0", "--data", "/root/.deskone/agent-host",
            ))).put("env", JSONObject().put("PROOT_LOADER", "{NATIVE_LIB_DIR}/libproot-loader.so").put("PROOT_TMP_DIR", "{TMP}"))),
    )

    @Test fun prootWrapsManifestGuestArgvAndPassesLoopbackPhoneMarkers() {
        val root = File("/data/user/0/app/files/runtime/rootfs")
        val argv = AgentHostLaunch.prootArgv("/native", root, "/cache/tmp", manifest, mapOf("TZ" to "Asia/Shanghai"))
        val envAt = argv.indexOf("/usr/bin/env")
        assertTrue(argv[0].endsWith("/libproot.so"))
        assertTrue(argv.take(envAt).containsAll(listOf("--link2symlink", "--rootfs=${root.canonicalPath}")))
        assertTrue(argv.take(envAt).containsAll(listOf("-b", "${root.canonicalPath}/var/lib/deskone/shm:/dev/shm")))
        assertTrue(argv.contains("DSH_GO_RUNTIME_ROOT=${root.canonicalPath}"))
        assertTrue(argv.contains("DSH_GO_GATEWAY_HOST=127.0.0.1"))
        assertTrue(argv.contains("TZ=Asia/Shanghai"))
        assertTrue(argv.contains("AGY_CLI_DISABLE_AUTO_UPDATE=true"))
        assertTrue(argv.contains("DISABLE_AUTOUPDATER=1"))
        assertTrue(argv.contains("PI_SKIP_VERSION_CHECK=1"))
        assertEquals(manifest.launchArgv, argv.takeLast(manifest.launchArgv.size))
        // 默认既不挂载手机共享存储，也不注入原生系统提示词变量。
        val defaultBinds = bindsBeforeEnv(argv)
        assertFalse(defaultBinds.any { it.endsWith(":/sdcard") || it == "/storage" || it.endsWith(":/storage") })
        assertFalse(argv.any { it.startsWith("DESKONE_NATIVE_SYSTEM_PROMPT=") })
    }

    @Test fun phoneStorageBindsArePassedInOrderWithDashBBeforeEnv() {
        val root = File("/data/user/0/app/files/runtime/rootfs")
        val baseline = AgentHostLaunch.prootArgv("/native", root, "/cache/tmp", manifest)
        assertEquals(baseline, AgentHostLaunch.prootArgv("/native", root, "/cache/tmp", manifest, phoneStorageBinds = emptyList()))

        val phoneStorageBinds = listOf("/storage/emulated/0:/sdcard", "/storage", "/mnt/shared/MuMuShared")
        val argv = AgentHostLaunch.prootArgv(
            "/native", root, "/cache/tmp", manifest,
            phoneStorageBinds = phoneStorageBinds,
        )
        val envAt = argv.indexOf("/usr/bin/env")
        assertTrue(envAt > 0)
        // 原有固定 bind 保持不动，手机存储 bind 按传入顺序追加，且每条都以 -b 成对出现在 /usr/bin/env 之前。
        assertEquals(bindsBeforeEnv(baseline) + phoneStorageBinds, bindsBeforeEnv(argv))
        assertEquals(
            phoneStorageBinds.flatMap { listOf("-b", it) },
            argv.take(envAt).takeLast(phoneStorageBinds.size * 2),
        )
        phoneStorageBinds.forEach { bind ->
            val at = argv.indexOf(bind)
            assertTrue(at > 0)
            assertEquals("-b", argv[at - 1])
            assertTrue(at < envAt)
            assertEquals(1, argv.count { it == bind })
        }
        // guest 命令入口与末尾参数不受影响。
        assertEquals(listOf("/usr/bin/env", "-i"), argv.drop(envAt).take(2))
        assertEquals(manifest.launchArgv, argv.takeLast(manifest.launchArgv.size))
    }

    @Test fun launchExtraEnvKeepsDesktopFlagsAndAddsNativePromptOnlyWhenNonEmpty() {
        val base = AgentHostLaunch.launchExtraEnv(mapOf("TZ" to "Asia/Shanghai"), "")
        assertEquals("Asia/Shanghai", base["TZ"])
        assertEquals("1", base["DESKONE_BROWSER"])
        assertEquals("1", base["DESKONE_ACP"])
        // 桌面开关仍由宿主固定开启，调用方传入的同名值不会覆盖。
        assertEquals("1", AgentHostLaunch.launchExtraEnv(mapOf("DESKONE_BROWSER" to "0", "DESKONE_ACP" to "0"), "")["DESKONE_BROWSER"])
        assertEquals("1", AgentHostLaunch.launchExtraEnv(mapOf("DESKONE_ACP" to "0"), "")["DESKONE_ACP"])
        // 空提示词不注入变量，连空字符串也不传。
        assertFalse(base.containsKey("DESKONE_NATIVE_SYSTEM_PROMPT"))

        val prompt = "你是 DeskOne 助手。\n先读代码再回答。"
        val withPrompt = AgentHostLaunch.launchExtraEnv(mapOf("TZ" to "Asia/Shanghai"), prompt)
        assertEquals(prompt, withPrompt["DESKONE_NATIVE_SYSTEM_PROMPT"])
        assertEquals("1", withPrompt["DESKONE_BROWSER"])
        assertEquals("1", withPrompt["DESKONE_ACP"])
        assertEquals("Asia/Shanghai", withPrompt["TZ"])
        assertEquals(setOf("TZ", "DESKONE_BROWSER", "DESKONE_ACP", "DESKONE_NATIVE_SYSTEM_PROMPT"), withPrompt.keys)
    }

    @Test fun nativeSystemPromptEnvReachesGuestOnlyWhenProvided() {
        val root = File("/data/user/0/app/files/runtime/rootfs")
        val prompt = "你是 DeskOne 助手。\n先读代码再回答。"
        val plain = AgentHostLaunch.prootArgv(
            "/native", root, "/cache/tmp", manifest,
            extraEnv = AgentHostLaunch.launchExtraEnv(emptyMap(), ""),
        )
        assertFalse(plain.any { it.startsWith("DESKONE_NATIVE_SYSTEM_PROMPT=") })
        assertTrue(plain.contains("DESKONE_BROWSER=1"))
        assertTrue(plain.contains("DESKONE_ACP=1"))

        val withPrompt = AgentHostLaunch.prootArgv(
            "/native", root, "/cache/tmp", manifest,
            extraEnv = AgentHostLaunch.launchExtraEnv(emptyMap(), prompt),
        )
        val envAt = withPrompt.indexOf("/usr/bin/env")
        val assignmentAt = withPrompt.indexOf("DESKONE_NATIVE_SYSTEM_PROMPT=$prompt")
        assertTrue(assignmentAt > envAt + 1)
        // 变量赋值位于 env -i 之后、guest 命令之前，整段多行提示词保持为一个 argv 元素。
        assertTrue(assignmentAt < withPrompt.size - manifest.launchArgv.size)
        assertEquals(1, withPrompt.count { it.startsWith("DESKONE_NATIVE_SYSTEM_PROMPT=") })
        assertTrue(withPrompt.contains("DESKONE_BROWSER=1"))
        assertTrue(withPrompt.contains("DESKONE_ACP=1"))
        assertEquals(manifest.launchArgv, withPrompt.takeLast(manifest.launchArgv.size))
    }

    @Test fun disabledOrBlankNativePromptNeverReachesLaunchEnv() {
        val disabled = PromptInjectionSettings(nativeEnabled = false, nativeText = "保留但不启用").effectiveNative
        val blank = PromptInjectionSettings(nativeEnabled = true, nativeText = "  \n\t ").effectiveNative
        assertFalse(AgentHostLaunch.launchExtraEnv(emptyMap(), disabled).containsKey("DESKONE_NATIVE_SYSTEM_PROMPT"))
        assertFalse(AgentHostLaunch.launchExtraEnv(emptyMap(), blank).containsKey("DESKONE_NATIVE_SYSTEM_PROMPT"))

        val enabled = PromptInjectionSettings(nativeEnabled = true, nativeText = "  规则一\n规则二  ").effectiveNative
        assertEquals("规则一\n规则二", AgentHostLaunch.launchExtraEnv(emptyMap(), enabled)["DESKONE_NATIVE_SYSTEM_PROMPT"])
    }

    @Test fun legacyManifestStillReadsVersionAndPortPlaceholderBecomesZero() {
        val root = File("/tmp/rootfs")
        val alt = RuntimeManifest.fromJson(
            JSONObject().put("runtimeVersion", "old").put("dshVersion", "0.3").put("abi", "arm64-v8a").put("rootfs", "rootfs.tar.xz")
                .put("launch", JSONObject().put("argv", JSONArray(listOf("{PORT}"))).put("env", JSONObject())),
        )
        assertEquals("0.3", alt.agentHostVersion)
        assertEquals(listOf("0"), AgentHostLaunch.prootArgv("/native", root, "/tmp", alt).takeLast(1))
        val env = AgentHostLaunch.hostEnv(manifest, root, "/tmp", "/native")
        assertEquals("/native/libproot-loader.so", env["PROOT_LOADER"])
        assertEquals("/tmp", env["PROOT_TMP_DIR"])
        assertFalse(env.keys.any { it == "Origin" })
    }

    /** 解析 `/usr/bin/env` 之前由 `-b` 引入的全部 bind 值。 */
    private fun bindsBeforeEnv(argv: List<String>): List<String> {
        val envAt = argv.indexOf("/usr/bin/env")
        assertTrue("argv 应包含 /usr/bin/env", envAt > 0)
        val binds = mutableListOf<String>()
        var index = 0
        while (index < envAt) {
            if (argv[index] == "-b") {
                assertTrue("每个 -b 后面都应跟 bind 值", index + 1 < envAt)
                binds += argv[index + 1]
                index += 2
            } else {
                index += 1
            }
        }
        return binds
    }
}
