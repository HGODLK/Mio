package com.mio.state

import com.mio.core.storage.SecretVault
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderModelsTest {
    private fun validDraft() = ProviderDraft(
        name = "我的 DeepSeek", protocol = ProviderProtocol.ANTHROPIC, baseUrl = "https://api.deepseek.com/anthropic/",
        newKey = "sk-test-123", keyTouched = true,
        models = ProviderCatalog.template("DeepSeek")!!.models,
        bindings = setOf(ProviderCatalog.TARGET_CLAUDE, ProviderCatalog.TARGET_DSH),
    )

    @Test fun newProviderNeverUsesExistingIdEvenWithSameKeyAndEndpoint() {
        val first = validDraft()
        val saved = ProviderRecord("one", first.name, first.protocol, first.baseUrl, first.models,
            keyTail = first.newKey.takeLast(4), hasKey = true)
        val second = first.copy(name = "另一个服务商")
        val target = second.editTarget(listOf(saved))
        assertNull(target)
        assertFalse(ProviderJson.channelSaveArgs(second, second.newKey, target?.id).has("channelId"))
        val pending = saved.copy(id = "pending-1", pending = true)
        assertNull(second.editTarget(listOf(pending)))
        assertEquals(saved, first.copy(id = "one").editTarget(listOf(saved)))
        assertNull(first.copy(id = "missing").editTarget(listOf(saved)))
        assertEquals(pending.id, first.copy(id = "one").editTarget(listOf(pending.copy(replaceId = "one")))?.id)
    }

    @Test fun validatesRequiredFieldsDuplicatesAndUrlRules() {
        assertNotNull(ProviderValidator.validate(validDraft().copy(name = " "), hasStoredKey = false))
        assertNotNull(ProviderValidator.validate(validDraft(), mapOf("other" to "我的 deepseek"), hasStoredKey = false))
        assertNull(ProviderValidator.validate(validDraft().copy(id = "self"), mapOf("self" to "我的 DeepSeek"), hasStoredKey = false))
        assertNotNull(ProviderValidator.validate(validDraft().copy(baseUrl = "http://api.example.com"), hasStoredKey = false))
        assertNull(ProviderValidator.validate(validDraft().copy(baseUrl = "http://127.0.0.1:8080/v1"), hasStoredKey = false))
        assertNotNull(ProviderValidator.validate(validDraft().copy(baseUrl = "https://u:p@example.com"), hasStoredKey = false))
        assertNotNull(ProviderValidator.validate(validDraft().copy(baseUrl = "https://example.com?x=1"), hasStoredKey = false))
        assertNotNull(ProviderValidator.validate(validDraft().copy(keyTouched = false, newKey = ""), hasStoredKey = false))
        assertNull(ProviderValidator.validate(validDraft().copy(keyTouched = false, newKey = ""), hasStoredKey = true))
        assertNotNull(ProviderValidator.validate(validDraft().copy(newKey = "sk bad"), hasStoredKey = false))
    }

    @Test fun validatesModelNumbersInputTypesAndReasoningTiers() {
        val base = validDraft()
        assertNotNull(ProviderValidator.validate(base.copy(models = emptyList()), hasStoredKey = false))
        assertNotNull(ProviderValidator.validate(base.copy(models = listOf(ModelConfig("m"), ModelConfig("m"))), hasStoredKey = false))
        assertNotNull(ProviderValidator.validate(base.copy(models = listOf(ModelConfig("m", contextWindow = "100", maxOutput = "200"))), hasStoredKey = false))
        assertNotNull(ProviderValidator.validate(base.copy(models = listOf(ModelConfig("m", contextWindow = "abc"))), hasStoredKey = false))
        assertNotNull(ProviderValidator.validate(base.copy(models = listOf(ModelConfig("m", supportsText = false, supportsImage = false))), hasStoredKey = false))
        assertNotNull(ProviderValidator.validate(base.copy(models = listOf(ModelConfig("m", reasoningEnabled = true))), hasStoredKey = false))
        assertNotNull(ProviderValidator.validate(base.copy(models = listOf(ModelConfig("m", reasoningEnabled = true, tiers = listOf(ModelReasoningTier("high", ""))))), hasStoredKey = false))
        assertNull(ProviderValidator.validate(base.copy(models = listOf(ModelConfig("m", reasoningEnabled = true, tiers = listOf(ModelReasoningTier("high", "enabled"))))), hasStoredKey = false))
    }

    @Test fun deepSeekTemplateMatchesRequestedProtocolUrlAndImageSupport() {
        val template = ProviderCatalog.template("DeepSeek")!!
        assertEquals(ProviderProtocol.ANTHROPIC, template.protocol)
        assertEquals("https://api.deepseek.com/anthropic", template.baseUrl)
        assertTrue(template.models.first { it.id == "deepseek-flash" }.supportsImage)
        assertFalse(template.models.first { it.id == "deepseek-v4-pro" }.supportsImage)
        assertEquals(listOf("off", "high"), template.models.first { it.id == "deepseek-flash" }.tiers.map { it.level })
        assertFalse(ProviderCatalog.bindableTargets.any { it.first == "acp:agy" || it.second.contains("Antigravity") })
    }

    @Test fun channelSavePayloadUsesGatewayAndNeverLeaksKeyIntoMetadata() {
        val draft = validDraft()
        val args = ProviderJson.channelSaveArgs(draft, "sk-secret", null)
        assertEquals("gateway", args.getString("transport"))
        assertEquals("https://api.deepseek.com/anthropic", args.getJSONObject("endpoints").getString("anthropic"))
        assertEquals("deepseek-flash", args.getJSONArray("models").getString(0))
        assertEquals("deepseek-flash", args.getJSONObject("modelSlots").getString("default"))
        assertEquals("sk-secret", args.getString("key"))
        val metadata = ProviderJson.recordToJson(ProviderRecord("id", draft.name, draft.protocol, draft.baseUrl, draft.models, keyTail = "cret", hasKey = true))
        assertFalse(metadata.toString().contains("sk-secret"))
        assertFalse(metadata.toString().contains("\"key\""))
        val clear = ProviderJson.channelSaveArgs(validDraft().copy(keyTouched = false, keyRemoved = true), null, "old")
        assertTrue(clear.getBoolean("clearKey"))
        assertEquals("old", clear.getString("channelId"))
        assertFalse(clear.has("key"))
    }

    @Test fun selectionDropsUncheckedModelsAndKeepsCustomFields() {
        val flash = ModelConfig("deepseek-flash", "我的 Flash", "64000", "4096", supportsImage = true)
        val merged = ProviderValidator.selectedModels(listOf(flash, ModelConfig("old")), listOf("deepseek-flash", "new-model", "new-model"))
        assertEquals(listOf("deepseek-flash", "new-model"), merged.map { it.id })
        assertEquals("我的 Flash", merged.first().displayName)
        assertEquals("4096", merged.first().maxOutput)
        assertFalse(merged[1].supportsImage)
        assertEquals("500000", merged[1].contextWindow)
        assertEquals("128000", merged[1].maxOutput)
        val reordered = validDraft().copy(models = merged.reversed())
        val args = ProviderJson.channelSaveArgs(reordered, null, null)
        assertEquals("new-model", args.getJSONObject("modelSlots").getString("default"))
        assertEquals(2, args.getJSONArray("models").length())
    }

    @Test
    fun boundModelsOverrideSessionOptions() {
        val session = listOf(com.mio.dsh.AgentOption("builtin", "默认"))
        val model = ModelConfig("custom", "自定义", reasoningEnabled = true, tiers = ProviderCatalog.standardTiers)
        val record = ProviderRecord("id", "服务商", ProviderProtocol.OPENAI_CHAT, "https://example.com", listOf(model), hasKey = true)
        assertEquals(session, VisualPolicy.modelOptions(null, session))
        val option = VisualPolicy.modelOptions(record, session).single()
        assertEquals("custom", option.id)
        assertEquals("自定义", option.label)
        assertEquals(listOf("off", "low", "medium", "high"), VisualPolicy.reasoningLevels(record, option.id, emptyList()))
        assertTrue(model.tiers.all { it.apiValue.isNotBlank() })
    }

    @Test fun visualPolicyHonoursModelSupportOfficialLoginAndSessionCapability() {
        val record = ProviderRecord("id", "DeepSeek", ProviderProtocol.ANTHROPIC, "https://api.deepseek.com/anthropic", ProviderCatalog.template("DeepSeek")!!.models, hasKey = true)
        assertTrue(VisualPolicy.supportsImages(record, "deepseek-flash", loggedInAccount = false, sessionImages = false))
        assertFalse(VisualPolicy.supportsImages(record, "deepseek-v4-pro", loggedInAccount = false, sessionImages = true))
        for (protocol in ProviderProtocol.entries) {
            assertTrue(VisualPolicy.supportsImages(null, "any", loggedInAccount = true, sessionImages = false))
            assertTrue(VisualPolicy.supportsImages(null, "any", loggedInAccount = false, sessionImages = true))
        }
        assertFalse(VisualPolicy.supportsImages(null, null, loggedInAccount = false, sessionImages = false))
        assertTrue(VisualPolicy.reasoningLevels(record, "deepseek-flash", listOf("low")).containsAll(listOf("off", "high")))
        assertTrue(VisualPolicy.reasoningLevels(record, "deepseek-v4-pro", listOf("low")).isEmpty())
    }

    @Test fun pendingKeyIsEncryptedThroughVaultAndOnlyDeletedAfterHostAck() = runBlocking {
        val vault = MemoryVault()
        val record = ProviderRecord("pending-1", "DeepSeek", ProviderProtocol.ANTHROPIC, "https://api.deepseek.com/anthropic", ProviderCatalog.template("DeepSeek")!!.models, pending = true)
        assertTrue(PendingProviderSync.stageKey(vault, record.id, "sk-pending-secret"))
        assertEquals("sk-pending-secret", vault.get(PendingProviderSync.secretId(record.id)))
        var sent: JSONObject? = null
        val failure = PendingProviderSync.push(record, vault.get(PendingProviderSync.secretId(record.id)), vault, { args -> sent = args; throw IllegalStateException("offline") })
        assertTrue(failure.isFailure)
        assertEquals("sk-pending-secret", sent!!.getString("key"))
        assertNotNull("失败时必须保留暂存", vault.get(PendingProviderSync.secretId(record.id)))

        var savedId: String? = null
        val success = PendingProviderSync.push(record, vault.get(PendingProviderSync.secretId(record.id)), vault, { args ->
            sent = args
            JSONObject().put("channel", JSONObject().put("id", "host-ch-1").put("keyTail", "cret"))
        }, onSaved = { id, _ -> savedId = id })
        assertEquals("host-ch-1", success.getOrThrow())
        assertEquals("host-ch-1", savedId)
        assertEquals("deepseek-flash", sent!!.getJSONArray("models").getString(0))
        assertEquals("sk-pending-secret", sent!!.getString("key"))
        assertNull("成功后必须删除暂存密钥", vault.get(PendingProviderSync.secretId(record.id)))
    }

    private class MemoryVault : SecretVault {
        private val map = mutableMapOf<String, String>()
        override fun put(id: String, value: String?) { if (value == null) map.remove(id) else map[id] = value }
        override fun get(id: String): String? = map[id]
        override fun remove(id: String) { map.remove(id) }
    }
}
