package com.deskone.state

import com.deskone.core.model.AgentBackend
import com.deskone.core.model.ChatMessage
import com.deskone.core.model.ChatThread
import com.deskone.core.model.MessageRole
import com.deskone.core.model.ModelSource
import com.deskone.core.model.TextBlock
import com.deskone.dsh.AgentOption
import com.deskone.dsh.AgentSessionCapabilities
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SessionChoicesTest {
    /** 落盘到临时文件的最小 ChoiceStore：每次读写都走文件，换一个 SessionChoices 实例仍能读到（模拟应用重启）。 */
    private class FileChoiceStore(private val file: File) : ChoiceStore {
        private fun load(): MutableMap<String, String> {
            if (!file.exists()) return mutableMapOf()
            val json = runCatching { JSONObject(file.readText()) }.getOrNull() ?: return mutableMapOf()
            val map = mutableMapOf<String, String>()
            json.keys().forEach { key -> map[key] = json.optString(key) }
            return map
        }

        private fun save(map: Map<String, String>) {
            file.parentFile?.mkdirs()
            file.writeText(JSONObject(map).toString())
        }

        override fun read(key: String): String? = load()[key]

        override fun write(key: String, value: String?) {
            val map = load()
            if (value == null) map.remove(key) else map[key] = value
            save(map)
        }
    }

    private val claudeModes = listOf(
        AgentOption("default", "默认"),
        AgentOption("acceptEdits", "自动接受编辑"),
        AgentOption("plan", "计划"),
        AgentOption("bypassPermissions", "跳过权限"),
    )
    private val dshModes = listOf(
        AgentOption("read-only", "仅可查看"),
        AgentOption("workspace-write", "工作区内修改"),
        AgentOption("danger-full-access", "完全权限"),
    )

    private fun thread(
        id: String,
        backend: AgentBackend,
        source: ModelSource? = null,
        channelId: String? = null,
        channelName: String? = null,
    ) = ChatThread(
        id = id,
        projectId = "p1",
        title = "测试",
        backend = backend,
        modelSource = source,
        modelChannelId = channelId,
        modelChannelName = channelName,
    )

    private fun tempFile(prefix: String): File {
        val dir = Files.createTempDirectory(prefix).toFile()
        return File(dir, "session_choices.json")
    }

    private inline fun withTempFile(prefix: String, block: (File) -> Unit) {
        val file = tempFile(prefix)
        try {
            block(file)
        } finally {
            file.parentFile?.deleteRecursively()
        }
    }

    @Test fun 权限偏好按后端与来源隔离且跨实例保留() = withTempFile("deskone-choices-") { file ->
        val first = SessionChoices(FileChoiceStore(file))
        val official = thread("draft-1", AgentBackend.CLAUDE_CODE, ModelSource.OFFICIAL_LOGIN)
        val relayA = thread("draft-2", AgentBackend.CLAUDE_CODE, ModelSource.PROVIDER, "relay-a", "Relay A")
        val dsh = thread("draft-3", AgentBackend.DSH)

        assertTrue(first.rememberConfirmedMode(official, "bypassPermissions", "bypassPermissions", claudeModes))
        assertTrue(first.rememberConfirmedMode(relayA, "acceptEdits", "acceptEdits", claudeModes))
        assertTrue(first.rememberConfirmedMode(dsh, "danger-full-access", "danger-full-access", dshModes))

        // 模拟应用重启：新实例从同一临时文件读取。
        val restarted = SessionChoices(FileChoiceStore(file))
        assertEquals("bypassPermissions", restarted.savedMode(official))
        assertEquals("acceptEdits", restarted.savedMode(relayA))
        assertNull(restarted.savedMode(thread("draft-x", AgentBackend.CLAUDE_CODE, ModelSource.PROVIDER, "relay-b")))
        assertNull(restarted.savedMode(thread("draft-y", AgentBackend.CODEX, ModelSource.OFFICIAL_LOGIN)))
        assertNull(restarted.savedMode(thread("draft-z", AgentBackend.CLAUDE_CODE, ModelSource.PROVIDER, "relay-c")))
        assertEquals("danger-full-access", restarted.savedMode(dsh))
        // 同后端同来源的新草稿沿用；不同后端互不污染。
        assertEquals("bypassPermissions", restarted.modePlan(thread("draft-new", AgentBackend.CLAUDE_CODE, ModelSource.OFFICIAL_LOGIN), claudeModes, "default").target)
        assertEquals("danger-full-access", restarted.modePlan(thread("draft-dsh", AgentBackend.DSH), dshModes, "read-only").target)
    }

    @Test fun 新草稿恢复计划_支持则下发_不支持回退默认且不覆盖偏好() = withTempFile("deskone-plan-") { file ->
        val choices = SessionChoices(FileChoiceStore(file))
        val draft = thread("draft-1", AgentBackend.CLAUDE_CODE, ModelSource.OFFICIAL_LOGIN)

        // 首次使用：没有保存值，不指定模式也不标记不支持。
        val first = choices.modePlan(draft, claudeModes, "default")
        assertNull(first.saved)
        assertNull(first.target)
        assertFalse(first.unsupported)

        choices.saveMode(draft, "bypassPermissions")
        // 当前已是保存模式：无需重复下发。
        val same = choices.modePlan(draft, claudeModes, "bypassPermissions")
        assertNull(same.target)
        assertFalse(same.unsupported)
        // 新会话当前默认：下发上次确认的跳过权限。
        val restore = choices.modePlan(draft, claudeModes, "default")
        assertEquals("bypassPermissions", restore.target)
        assertFalse(restore.unsupported)

        // 后端不再提供该模式：本次回退平台默认（不发 setMode），但保留用户上次选择不被默认覆盖。
        val withoutBypass = claudeModes.filterNot { it.id == "bypassPermissions" }
        val fallback = choices.modePlan(draft, withoutBypass, "default")
        assertNull(fallback.target)
        assertTrue(fallback.unsupported)
        assertEquals("bypassPermissions", choices.savedMode(draft))
        // 后端重新支持后仍按上次确认的选择恢复。
        assertEquals("bypassPermissions", choices.modePlan(draft, claudeModes, "default").target)
    }

    @Test fun 界面选择必须后端确认且非代确认才记录() = withTempFile("deskone-confirm-") { file ->
        val choices = SessionChoices(FileChoiceStore(file))
        val t = thread("t1", AgentBackend.CLAUDE_CODE, ModelSource.OFFICIAL_LOGIN)

        // 后端未确认实际生效：不记录。
        assertFalse(choices.rememberConfirmedMode(t, "bypassPermissions", "default", claudeModes))
        assertNull(choices.savedMode(t))
        // 主机代确认（synthetic bypass）不是平台模式：不记录。
        assertFalse(choices.rememberConfirmedMode(t, "bypassPermissions", "bypassPermissions", claudeModes, synthetic = true))
        assertNull(choices.savedMode(t))
        // 平台没有提供该模式：不记录。
        assertFalse(choices.rememberConfirmedMode(t, "bypassPermissions", "bypassPermissions", claudeModes.filterNot { it.id == "bypassPermissions" }))
        assertNull(choices.savedMode(t))
        // 真实确认后记录；用户显式改回 default 也记录（default 是真实平台模式）。
        assertTrue(choices.rememberConfirmedMode(t, "bypassPermissions", "bypassPermissions", claudeModes))
        assertEquals("bypassPermissions", choices.savedMode(t))
        assertTrue(choices.rememberConfirmedMode(t, "default", "default", claudeModes))
        assertEquals("default", choices.savedMode(t))
        // 空白请求/空平台列表不写偏好。
        assertFalse(choices.rememberConfirmedMode(t, " ", " ", claudeModes))
        assertFalse(choices.rememberConfirmedMode(t, "plan", "plan", emptyList()))
        assertEquals("default", choices.savedMode(t))
    }

    @Test fun 原生切换事件记录为偏好_忽略合成与不支持模式() = withTempFile("deskone-native-") { file ->
        val choices = SessionChoices(FileChoiceStore(file))
        val t = thread("t1", AgentBackend.CLAUDE_CODE, ModelSource.OFFICIAL_LOGIN)

        assertTrue(choices.rememberNativeMode(t, "acceptEdits", claudeModes))
        assertEquals("acceptEdits", choices.savedMode(t))
        // 主机合成的 mode.changed 不算用户确认；平台没有的模式也不记。
        assertFalse(choices.rememberNativeMode(t, "bypassPermissions", claudeModes, synthetic = true))
        assertFalse(choices.rememberNativeMode(t, "dontAsk", claudeModes))
        assertFalse(choices.rememberNativeMode(t, null, claudeModes))
        assertEquals("acceptEdits", choices.savedMode(t))
        // 通过 /permission 之类切到真实平台模式后更新。
        assertTrue(choices.rememberNativeMode(t, "bypassPermissions", claudeModes))
        assertEquals("bypassPermissions", choices.savedMode(t))

        // 事件解析：取最后一条非合成 mode.changed，忽略合成、notice 等其它事件。
        val events = listOf(
            JSONObject().put("type", "mode.changed").put("modeId", "plan"),
            JSONObject().put("type", "mode.changed").put("modeId", "bypassPermissions").put("synthetic", true),
            JSONObject().put("type", "notice").put("text", "其它提示"),
            JSONObject().put("type", "mode.changed").put("modeId", "default"),
        )
        assertEquals("default", ApprovalPreference.nativeModeChange(events))
        assertNull(
            ApprovalPreference.nativeModeChange(
                listOf(JSONObject().put("type", "mode.changed").put("modeId", "bypassPermissions").put("synthetic", true)),
            ),
        )
        assertNull(ApprovalPreference.nativeModeChange(listOf(JSONObject().put("type", "session.ready").put("permissionMode", "plan"))))
    }

    @Test fun 旧版本无来源维度的键仍可读但不会串给服务商渠道() = withTempFile("deskone-legacy-") { file ->
        val store = FileChoiceStore(file)
        store.write("claude/mode", "bypassPermissions")
        // DSH 的 backend.wire 是 "acp:dsh"，旧键为 acp:dsh/mode；无来源维度。
        store.write("acp:dsh/mode", "danger-full-access")
        val choices = SessionChoices(store)

        val official = thread("draft-old", AgentBackend.CLAUDE_CODE, ModelSource.OFFICIAL_LOGIN)
        assertEquals("bypassPermissions", choices.savedMode(official))
        // 服务商来源不套用旧的无来源键，避免把官方登录的选择误套给渠道。
        assertNull(choices.savedMode(thread("draft-p", AgentBackend.CLAUDE_CODE, ModelSource.PROVIDER, "relay-a")))
        // DSH 无来源维度，沿用旧键。
        assertEquals("danger-full-access", choices.savedMode(thread("dsh-old", AgentBackend.DSH)))

        // 新保存写入带来源的键，旧键保持不变，官方登录读取时 scoped 优先。
        choices.saveMode(official, "plan")
        assertEquals("plan", store.read("claude/mode/official"))
        assertEquals("bypassPermissions", store.read("claude/mode"))
        assertEquals("plan", choices.savedMode(official))
    }

    @Test fun 草稿缓存与权限偏好互不污染且各自可跨实例读取() = withTempFile("deskone-draft-") { file ->
        val store = FileChoiceStore(file)
        val choices = SessionChoices(store)
        val draft = thread("draft-1", AgentBackend.DSH)
        choices.saveMode(draft, "workspace-write")
        choices.drafts.store(
            draft,
            AgentSessionCapabilities(
                model = "deepseek-v4.1-flash",
                models = listOf(AgentOption("deepseek-v4.1-flash", "deepseek-v4.1-flash")),
                mode = "read-only",
                modes = dshModes,
                efforts = listOf(AgentOption("high", "高")),
                effort = "high",
                browserKey = "browser-key",
            ),
        )

        assertEquals(listOf("read-only", "workspace-write", "danger-full-access"), choices.drafts.cachedModes(draft).map { it.id })
        assertEquals(listOf("deepseek-v4.1-flash"), choices.drafts.cachedModels(draft).map { it.id })
        // 草稿首帧缓存里的当前模式不会覆盖“上次确认”的偏好。
        assertEquals("workspace-write", choices.savedMode(draft))

        val restarted = SessionChoices(FileChoiceStore(file))
        assertEquals("workspace-write", restarted.savedMode(draft))
        assertEquals(listOf("read-only", "workspace-write", "danger-full-access"), restarted.drafts.cachedModes(draft).map { it.id })
    }

    @Test fun 过时跳过权限提示只精确匹配原文不误伤其它消息() {
        val text = "上次的「跳过权限」不会带到新会话，本会话照常审批；可用 /permission 重新开启"
        val notice = ChatMessage(id = "n1", role = MessageRole.ASSISTANT, content = text)
        assertTrue(ApprovalPreference.isLegacyBypassNoticeMessage(notice))
        // 旧记录迁移出的单个同一文本块也算；带额外内容/思考/工具/错误的消息不算。
        assertTrue(ApprovalPreference.isLegacyBypassNoticeMessage(notice.copy(blocks = listOf(TextBlock("b1", text)))))
        assertFalse(ApprovalPreference.isLegacyBypassNoticeMessage(notice.copy(content = "$text 额外说明")))
        assertFalse(ApprovalPreference.isLegacyBypassNoticeMessage(notice.copy(error = "其它错误")))
        assertFalse(ApprovalPreference.isLegacyBypassNoticeMessage(notice.copy(thinking = "思考")))
        assertFalse(ApprovalPreference.isLegacyBypassNoticeMessage(notice.copy(toolCalls = listOf(com.deskone.core.model.ToolCallState(id = "c1", name = "bash", argumentsJson = "{}")))))
        assertFalse(ApprovalPreference.isLegacyBypassNoticeMessage(ChatMessage(id = "u1", role = MessageRole.USER, content = text)))
        assertFalse(ApprovalPreference.isLegacyBypassNoticeMessage(ChatMessage(id = "a1", role = MessageRole.ASSISTANT, content = "普通回复")))

        assertTrue(ApprovalPreference.isLegacyBypassNoticeEvent(JSONObject().put("type", "notice").put("level", "warning").put("text", text)))
        assertFalse(ApprovalPreference.isLegacyBypassNoticeEvent(JSONObject().put("type", "notice").put("text", "其它 warning")))
        assertFalse(ApprovalPreference.isLegacyBypassNoticeEvent(JSONObject().put("type", "error").put("text", text)))
        assertFalse(ApprovalPreference.isLegacyBypassNoticeEvent(JSONObject().put("type", "assistant.message").put("text", text)))
    }
}
