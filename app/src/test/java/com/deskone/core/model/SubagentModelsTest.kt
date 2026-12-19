package com.deskone.core.model

import com.deskone.dsh.SubagentSettingsSnapshot
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 子代理配置的纯逻辑与持久化 JSON 编解码测试。 */
class SubagentModelsTest {

    @Test fun defaultsKeepInheritAndNestedAllowed() {
        val config = SubagentRuntimeConfig()
        assertEquals("", config.model)
        assertEquals("", config.effort)
        assertEquals(0, config.maxConcurrent)
        assertEquals(SubagentPermission.INHERIT, config.permission)
        assertTrue(config.allowNested)
        assertFalse(config.instructionsEnabled)
        assertEquals("", config.effectiveInstructions)
    }

    @Test fun codecRoundTripsAndNormalizes() {
        val original = SubagentRuntimeConfig(
            model = "  claude-haiku-4-5  ",
            effort = "high",
            maxConcurrent = 3,
            permission = SubagentPermission.READ_ONLY,
            allowNested = false,
            instructionsEnabled = true,
            instructions = "  只读审查\u0000，不要修改文件  ",
        )
        val encoded = SubagentRuntimeConfigCodec.encode(original)
        val decoded = SubagentRuntimeConfigCodec.decode(encoded)
        assertEquals("claude-haiku-4-5", decoded.model)
        assertEquals("high", decoded.effort)
        assertEquals(3, decoded.maxConcurrent)
        assertEquals(SubagentPermission.READ_ONLY, decoded.permission)
        assertFalse(decoded.allowNested)
        assertTrue(decoded.instructionsEnabled)
        assertEquals("  只读审查，不要修改文件  ", decoded.instructions)
        assertEquals("只读审查，不要修改文件", decoded.effectiveInstructions)

        // 坏数据与未知权限回退安全默认值。
        assertEquals(SubagentRuntimeConfig(), SubagentRuntimeConfigCodec.decode(null))
        assertEquals(SubagentRuntimeConfig(), SubagentRuntimeConfigCodec.decode("not json"))
        val unknown = SubagentRuntimeConfigCodec.decode("""{"permission":"root","maxConcurrent":99,"effort":"turbo","model":" m "}""")
        assertEquals(SubagentPermission.INHERIT, unknown.permission)
        assertEquals(SubagentRuntimeConfig.MaxConcurrent, unknown.maxConcurrent)
        assertEquals("", unknown.effort)
        assertEquals("m", unknown.model)
        // 未真实支持的权限档位不会被本地设置保留成选中态。
        assertEquals(SubagentPermission.INHERIT, SubagentRuntimeConfig(permission = SubagentPermission.WORKSPACE).normalized().permission)
        assertEquals(SubagentPermission.READ_ONLY, SubagentRuntimeConfig(permission = SubagentPermission.READ_ONLY).normalized().permission)
    }

    @Test fun instructionsDisabledAndBlankDoNotInject() {
        val off = SubagentRuntimeConfig(instructionsEnabled = false, instructions = "规则")
        assertEquals("", off.effectiveInstructions)
        val blank = SubagentRuntimeConfig(instructionsEnabled = true, instructions = "  \n")
        assertEquals("", blank.effectiveInstructions)
        val long = SubagentRuntimeConfig(instructionsEnabled = true, instructions = "x".repeat(25000))
        assertEquals(SubagentRuntimeConfig.MaxInstructionsChars, long.normalized().instructions.length)
    }

    @Test fun supportTableMatchesRealBackendInterfaces() {
        val claude = SubagentSupport.forBackend("claude")
        assertTrue(claude.model)
        assertTrue(claude.effort)
        assertTrue(claude.maxConcurrent)
        assertTrue(claude.nested)
        assertTrue(claude.instructions)
        assertTrue(claude.permission)

        val codex = SubagentSupport.forBackend("codex")
        assertFalse(codex.model)
        assertFalse(codex.effort)
        assertTrue(codex.maxConcurrent)
        assertTrue(codex.nested)
        assertFalse(codex.instructions)
        assertFalse(codex.permission)

        assertTrue(SubagentSupport.anyPermissionSupported)
        assertFalse(SubagentSupport.forBackend("acp:dsh").any)
        assertFalse(SubagentSupport.forBackend("acp:agy").any)
    }

    @Test fun hostSnapshotParsesSettingsAndCapabilities() {
        val json = JSONObject(
            """
            {
              "settings": {"model":"m1","effort":"high","maxConcurrent":2,"permission":"inherit","allowNested":false,"instructionsEnabled":true,"instructions":"只读"},
              "capabilities": {
                "claude": {"model":true,"effort":true,"maxConcurrent":true,"permission":false,"nested":true,"instructions":true},
                "codex": {"model":false,"effort":false,"maxConcurrent":true,"permission":false,"nested":true,"instructions":false},
                "acp:dsh": {"model":false,"effort":false,"maxConcurrent":false,"permission":false,"nested":false,"instructions":false}
              }
            }
            """.trimIndent(),
        )
        val snapshot = SubagentSettingsSnapshot.fromJson(json)
        assertEquals("m1", snapshot.config.model)
        assertEquals(2, snapshot.config.maxConcurrent)
        assertFalse(snapshot.config.allowNested)
        assertTrue(snapshot.config.instructionsEnabled)
        assertTrue(snapshot.capabilities.getValue("claude").instructions)
        assertTrue(snapshot.capabilities.getValue("codex").nested)
        assertFalse(snapshot.capabilities.getValue("codex").model)
        assertFalse(snapshot.capabilities.getValue("acp:dsh").any)
    }
}