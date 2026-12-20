package com.mio.state.initialization

import com.mio.core.model.AgentBackend
import com.mio.core.model.ModelSource
import com.mio.core.model.ModelSourceRef
import com.mio.dsh.AgentModelChannel
import com.mio.dsh.AgentOption
import com.mio.state.ModelSourceCatalog
import com.mio.state.ProviderRecord
import com.mio.state.ProviderProtocol
import com.mio.state.ProviderChoice
import com.mio.state.ModelConfig
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelSourceCatalogTest {
    private val relay = AgentModelChannel(
        id = "relay-a", name = "Relay A",
        endpoints = mapOf("anthropic" to "https://a.example", "responses" to "https://a.example/v1"),
        models = listOf("deepseek-v4.1-flash-1214", "gpt-6.1-sol"),
        transport = "gateway", fits = listOf("claude", "codex"), hasKey = true,
    )
    private val claudeOnly = AgentModelChannel(
        id = "relay-b", name = "Claude 专用",
        endpoints = mapOf("anthropic" to "https://b.example"),
        models = listOf("claude-sonnet-4-6"),
        transport = "gateway", fits = listOf("claude"), hasKey = true,
    )
    private val codexOnly = AgentModelChannel(
        id = "relay-c", name = "Codex 专用",
        endpoints = mapOf("responses" to "https://c.example/v1"),
        models = listOf("gpt-6.1-sol"),
        transport = "gateway", fits = listOf("codex"), hasKey = true,
    )
    private val noKey = relay.copy(id = "relay-nokey", name = "未配置密钥", hasKey = false)

    @Test fun 显示名跟随服务商而提交仍使用槽位或模型编号() {
        val rows = listOf("a", "b").map { id ->
            ProviderRecord(id, id, com.mio.state.ProviderProtocol.OPENAI_CHAT, "https://example.org",
                listOf(com.mio.state.ModelConfig("same", "显示$id")))
        }
        val channels = rows.map { relay.copy(id = it.id, models = listOf("same"), uses = listOf("acp:dsh")) }
        for (backend in listOf(AgentBackend.DSH, AgentBackend.CODEX, AgentBackend.CLAUDE_CODE)) {
            val choices = ModelSourceCatalog.providerChoices(backend, channels, rows)
            assertEquals(listOf("显示a", "显示b"), choices.map { it.models.single().displayName })
            assertEquals(if (backend == AgentBackend.CLAUDE_CODE) "default" else "same", choices.first().models.single().requestModelId)
        }
    }

    @Test fun 三种后端支持独立来源() {
        assertTrue(ModelSourceCatalog.supportsSource(AgentBackend.CLAUDE_CODE))
        assertTrue(ModelSourceCatalog.supportsSource(AgentBackend.CODEX))
        assertTrue(ModelSourceCatalog.supportsSource(AgentBackend.DSH))
        assertFalse(ModelSourceCatalog.supportsSource(AgentBackend.ANTIGRAVITY))
        assertFalse(ModelSourceCatalog.supportsSource(AgentBackend.NONE))
    }

    @Test fun 服务商只列出协议兼容且有密钥的渠道() {
        val channels = listOf(relay, claudeOnly, codexOnly, noKey)
        val claude = ModelSourceCatalog.providerChoices(AgentBackend.CLAUDE_CODE, channels, emptyList())
        assertEquals(listOf("relay-a", "relay-b"), claude.map { it.id })
        val codex = ModelSourceCatalog.providerChoices(AgentBackend.CODEX, channels, emptyList())
        assertEquals(listOf("relay-a", "relay-c"), codex.map { it.id })
        assertTrue(ModelSourceCatalog.providerChoices(AgentBackend.DSH, channels, emptyList()).isEmpty())
    }

    @Test fun 同名模型按服务商区分且Claude请求值映射回槽位() {
        val channels = listOf(
            relay.copy(id = "p1", name = "服务商一", models = listOf("claude-sonnet-4-6", "deepseek-v4.1-flash-1214")),
            relay.copy(id = "p2", name = "服务商二", models = listOf("claude-sonnet-4-6")),
        )
        val candidates = ModelSourceCatalog.providerChoices(AgentBackend.CLAUDE_CODE, channels, emptyList())
        assertEquals(2, candidates.size)
        val first = candidates[0].models.first()
        val second = candidates[1].models.first()
        assertEquals(first.displayName, second.displayName) // 同名真实模型 ID
        assertEquals("default", first.requestModelId)
        assertEquals("default", second.requestModelId)
        val secondModel = candidates[0].models[1]
        assertEquals("deepseek-v4.1-flash-1214", secondModel.displayName)
        assertEquals("sonnet", secondModel.requestModelId)
        // Codex 直接使用真实模型 ID 作为请求值。
        val codex = ModelSourceCatalog.providerChoices(AgentBackend.CODEX, listOf(relay), emptyList())
        assertEquals("deepseek-v4.1-flash-1214", codex.single().models.first().requestModelId)
    }

    @Test fun 主机fits为空时按协议和地址回退判断兼容() {
        val oldGateway = AgentModelChannel(
            id = "legacy", name = "旧主机渠道", endpoints = mapOf("anthropic" to "https://x.example"),
            models = listOf("m"), transport = "gateway", fits = emptyList(), hasKey = true,
        )
        assertTrue(ModelSourceCatalog.isCompatible(AgentBackend.CLAUDE_CODE, oldGateway))
        val directAnthropic = oldGateway.copy(id = "direct", transport = "direct", endpoints = mapOf("anthropic" to "https://x.example"))
        assertTrue(ModelSourceCatalog.isCompatible(AgentBackend.CLAUDE_CODE, directAnthropic))
        assertFalse(ModelSourceCatalog.isCompatible(AgentBackend.CODEX, directAnthropic))
        val oldNoKey = oldGateway.copy(id = "nokey", hasKey = false)
        assertFalse(ModelSourceCatalog.isCompatible(AgentBackend.CLAUDE_CODE, oldNoKey))
    }

    @Test fun 来源默认值与显式选择优先规则() {
        val candidates = listOf(ProviderChoice("relay-a", "Relay A", emptyList()))
        assertEquals(ModelSource.OFFICIAL_LOGIN, ModelSourceCatalog.effectiveSource(null, emptyList()))
        assertEquals(ModelSource.PROVIDER, ModelSourceCatalog.effectiveSource(null, candidates))
        assertEquals(ModelSource.OFFICIAL_LOGIN, ModelSourceCatalog.effectiveSource(ModelSource.OFFICIAL_LOGIN, candidates))
        val active = relay.copy(id = "relay-b", uses = listOf("claude"))
        val chosen = ModelSourceCatalog.effectiveChannel(
            AgentBackend.CLAUDE_CODE, ModelSource.PROVIDER, "relay-a",
            listOf(relay, active), listOf(ProviderChoice("relay-a", "A", emptyList()), ProviderChoice("relay-b", "B", emptyList())),
        )
        assertEquals("relay-a", chosen?.id)
        val byActive = ModelSourceCatalog.effectiveChannel(
            AgentBackend.CLAUDE_CODE, ModelSource.PROVIDER, "missing",
            listOf(relay, active), listOf(ProviderChoice("relay-a", "A", emptyList()), ProviderChoice("relay-b", "B", emptyList())),
        )
        assertEquals("relay-b", byActive?.id)
        assertNull(ModelSourceCatalog.effectiveChannel(AgentBackend.CLAUDE_CODE, ModelSource.OFFICIAL_LOGIN, "relay-a", listOf(relay), candidates))
    }

    @Test fun 来源引用存储键与JSON往返保留渠道() {
        val provider = ModelSourceRef(ModelSource.PROVIDER, "relay-a", "Relay A")
        assertEquals("provider-relay-a", provider.storageKey)
        val json = provider.toJson()
        assertEquals(provider, ModelSourceRef.fromJson(json))
        val official = ModelSourceRef(ModelSource.OFFICIAL_LOGIN)
        assertEquals("official", official.storageKey)
        assertEquals(official, ModelSourceRef.fromJson(official.toJson()))
        assertNull(ModelSourceRef.fromJson(JSONObject().put("kind", "provider")))
        assertNull(ModelSourceRef.fromJson(JSONObject().put("kind", "unknown")))
    }

    @Test fun Claude服务商最多只展示并映射四个可寻址槽位() {
        val many = relay.copy(
            id = "many", name = "多模型",
            models = listOf("m1", "m2", "m3", "m4", "m5"),
        )
        val choices = ModelSourceCatalog.providerChoices(AgentBackend.CLAUDE_CODE, listOf(many), emptyList()).single()
        assertEquals(listOf("m1", "m2", "m3", "m4"), choices.models.map { it.modelId })
        assertEquals(listOf("default", "sonnet", "opus", "haiku"), choices.models.map { it.requestModelId })
        // Codex 直接使用真实模型 ID，不受 Claude 四槽位限制。
        val codex = ModelSourceCatalog.providerChoices(AgentBackend.CODEX, listOf(many), emptyList()).single()
        assertEquals(listOf("m1", "m2", "m3", "m4", "m5"), codex.models.map { it.requestModelId })
    }

    @Test fun Claude槽位按渠道默认模型排序与主机保持一致() {
        val channel = relay.copy(
            id = "ordered", name = "默认不在首位",
            models = listOf("m1", "m2", "m3"), modelSlots = mapOf("default" to "m3"),
        )
        val choice = ModelSourceCatalog.providerChoices(AgentBackend.CLAUDE_CODE, listOf(channel), emptyList()).single()
        assertEquals(listOf("m3", "m1", "m2"), choice.models.map { it.modelId })
        assertEquals(listOf("default", "sonnet", "opus"), choice.models.map { it.requestModelId })
    }

    @Test fun 服务商展示模型优先使用主机按来源裁剪后的真实模型ID() {
        val options = listOf(
            AgentOption("default", "deepseek-v4.1-flash-1214"),
            AgentOption("sonnet", "gpt-6.1-sol"),
        )
        assertEquals("gpt-6.1-sol", ModelSourceCatalog.displayModelId(AgentBackend.CLAUDE_CODE, "gpt-6.1-sol", options, providerSource = true, channelModels = listOf("deepseek-v4.1-flash-1214", "gpt-6.1-sol")))
        assertEquals("gpt-6.1-sol", ModelSourceCatalog.actualModelOf(options, "sonnet"))
        assertEquals("sonnet", ModelSourceCatalog.actualModelOf(options, "sonnet")?.let { actual -> options.first { it.label == actual }.id })
        // 官方登录/旧会话仍保留 Claude 槽位回退显示。
        assertEquals("real-claude", ModelSourceCatalog.displayModelId(AgentBackend.CLAUDE_CODE, "sonnet", emptyList(), providerSource = false, channelModels = listOf("real-claude")))
    }
}
