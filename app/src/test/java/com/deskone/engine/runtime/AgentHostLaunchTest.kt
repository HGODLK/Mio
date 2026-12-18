package com.deskone.engine.runtime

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
}
