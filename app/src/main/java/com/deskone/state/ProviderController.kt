package com.deskone.state

import android.content.Context
import com.deskone.core.storage.SecretVault
import com.deskone.core.storage.SecretStore
import com.deskone.dsh.AgentChannelTestResult
import com.deskone.dsh.AgentModelChannel
import com.deskone.dsh.AgentModelChannels
import com.deskone.engine.EngineHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 服务商管理：元数据保存在本机普通偏好里，密钥只经 AndroidKeyStore 加密。
 * 运行时不可用时整份待保存请求留在本机；主机就绪后自动 channel-save、绑定 Agent 并删除暂存密钥。
 */
class ProviderController(
    context: Context,
    private val scope: CoroutineScope,
    private val agent: AgentChatController,
    private val engineHost: EngineHost,
    private val vault: SecretVault = SecretStore(context),
) {
    private val prefs = context.getSharedPreferences("deskone_providers", Context.MODE_PRIVATE)
    private val _local = MutableStateFlow(ProviderJson.listFromJson(prefs.getString(KEY_RECORDS, null)))
    private val _providers = MutableStateFlow<List<ProviderRecord>>(emptyList())
    val providers: StateFlow<List<ProviderRecord>> = _providers.asStateFlow()
    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice.asStateFlow()
    private val _working = MutableStateFlow<Set<String>>(emptySet())
    val working: StateFlow<Set<String>> = _working.asStateFlow()
    private val syncing = AtomicBoolean(false)
    private val opMutex = Mutex()
    private var hostChannels = AgentModelChannels()

    init {
        agent.modelProfiles = { _providers.value.ifEmpty { _local.value } }
        scope.launch { agent.channels.collect { channels -> hostChannels = channels; rebuild() } }
        scope.launch {
            engineHost.status.collect { status ->
                if (status.ready) {
                    delay(350)
                    agent.refreshChannels()
                    flushPending()
                }
            }
        }
        rebuild()
    }

    private fun persist() {
        prefs.edit().putString(KEY_RECORDS, ProviderJson.listToJson(_local.value)).apply()
    }

    private fun pendingKeyId(id: String): String = PendingProviderSync.secretId(id)

    private fun hostRecord(channel: AgentModelChannel): ProviderRecord {
        val local = _local.value.firstOrNull { !it.pending && it.id == channel.id }
        val protocol = local?.protocol ?: ProviderProtocol.fromWire(channel.endpoints.keys.firstOrNull())
        val baseUrl = local?.baseUrl?.takeIf { it.isNotBlank() } ?: channel.endpoints[protocol.wire] ?: channel.endpoints.values.firstOrNull().orEmpty()
        val models = local?.models?.takeIf { it.isNotEmpty() } ?: channel.models.map { ModelConfig(id = it, displayName = it, supportsText = true) }
        val bindings = channel.uses.filter { target -> ProviderCatalog.bindableTargets.any { it.first == target } }.toSet()
        val hasKey = !channel.keyTail.isNullOrBlank()
        return ProviderRecord(
            id = channel.id, name = local?.name?.takeIf { it.isNotBlank() } ?: channel.name, protocol = protocol, baseUrl = baseUrl,
            models = models, bindings = bindings, keyTail = channel.keyTail ?: local?.keyTail, hasKey = hasKey,
            pending = false, available = hasKey,
        )
    }

    private fun rebuild() {
        val local = _local.value
        val pending = local.filter { it.pending }
        val replaced = pending.mapNotNull { it.replaceId }.toSet()
        val hostById = hostChannels.channels.associateBy { it.id }
        val merged = ArrayList<ProviderRecord>()
        for (channel in hostChannels.channels) {
            if (channel.id in replaced) continue
            if (pending.any { it.replaceId == channel.id }) continue
            merged += hostRecord(channel)
        }
        for (saved in local.filter { !it.pending }) {
            if (saved.id in replaced) continue
            if (hostById.containsKey(saved.id)) continue
            // 运行时没起来或主机暂时没列出时，本地仍展示上次保存的服务商（不可用状态）。
            merged += saved.copy(available = false)
        }
        for (item in pending) {
            merged += item.copy(available = false)
        }
        _providers.value = merged
    }

    private fun replaceRecord(record: ProviderRecord) {
        _local.update { list -> list.filterNot { it.id == record.id } + record }
        persist(); rebuild()
    }

    fun notice(message: String?) { _notice.value = message }

    fun draftFor(id: String): ProviderDraft? {
        val record = _providers.value.firstOrNull { it.id == id } ?: return null
        return ProviderDraft(
            id = record.id, name = record.name, protocol = record.protocol, baseUrl = record.baseUrl,
            keyTouched = false, keyRemoved = false, models = record.models, bindings = record.bindings,
            replaceId = record.replaceId ?: if (record.pending) null else record.id,
        )
    }

    /** 校验通过返回 null 并异步保存；返回字符串表示表单有误，不关闭编辑页。 */
    fun submit(draft: ProviderDraft): String? {
        val existing = _providers.value.firstOrNull { it.id == draft.id || it.replaceId == draft.id }
        val names = buildMap {
            hostChannels.channels.forEach { put(it.id, it.name) }
            _local.value.forEach { if (it.id != existing?.id && it.id != existing?.replaceId) put(it.id, it.name) }
        }
        val pendingSecret = existing?.pending == true && vault.get(pendingKeyId(existing.id)) != null
        val hasStoredKey = pendingSecret || (existing != null && !existing.pending && existing.hasKey && !draft.keyRemoved)
        val error = ProviderValidator.validate(draft, names, hasStoredKey)
        if (error != null) return error
        val clean = draft.copy(models = draft.models.map { it.copy(id = it.id.trim()) }, name = draft.name.trim(), baseUrl = ProviderValidator.normalizeBaseUrl(draft.baseUrl) ?: draft.baseUrl.trim().trimEnd('/'))
        scope.launch { save(clean, existing) }
        return null
    }

    private suspend fun save(draft: ProviderDraft, existing: ProviderRecord?) {
        val key = draft.newKey.trim().takeIf { draft.keyTouched && it.isNotEmpty() }
        val channel = agent.channelOrNull()
        if (channel == null || !engineHost.status.value.ready) {
            if (draft.keyRemoved && existing?.pending == true) { _notice.value = "待保存的服务商不能删除密钥，可直接删除服务商"; return }
            stagePending(draft, existing, key)
            return
        }
        _working.update { it + (existing?.id ?: "new") }
        try {
            val replaceId = if (existing?.pending == true) existing.replaceId else existing?.id
            val args = ProviderJson.channelSaveArgs(draft, key, replaceId)
            val result = channel.request("channel-save", args, 2 * 60_000L) ?: JSONObject()
            val saved = result.optJSONObject("channel") ?: result
            val serverId = saved.optString("id").takeIf { it.isNotBlank() } ?: error("channel-save 没有返回服务商 ID")
            val errors = applyBindings(channel, serverId, existing?.bindings.orEmpty(), draft.bindings)
            val savedTail = saved.optString("keyTail").takeIf { it.isNotBlank() }
            val hasKey = savedTail != null && !draft.keyRemoved
            val record = ProviderRecord(
                id = serverId, name = draft.name, protocol = draft.protocol, baseUrl = draft.baseUrl,
                models = draft.models, bindings = draft.bindings.filter { target -> errors.none { it.first == target } }.toSet(),
                keyTail = savedTail, hasKey = hasKey, pending = false, available = hasKey,
            )
            _local.update { list -> list.filterNot { it.id == serverId || it.id == draft.id || it.id == existing?.id || (existing?.pending == true && it.id == existing.id) } + record }
            if (existing?.pending == true) vault.remove(pendingKeyId(existing.id))
            persist(); rebuild(); agent.refreshChannels()
            _notice.value = if (errors.isEmpty()) "已保存服务商" else "已保存，但绑定失败：" + errors.joinToString("；") { "${it.first}: ${it.second}" }
        } catch (error: Throwable) {
            _notice.value = "保存服务商失败：${error.message ?: error.javaClass.simpleName}"
        } finally { _working.update { it - (existing?.id ?: "new") } }
    }

    private fun stagePending(draft: ProviderDraft, existing: ProviderRecord?, key: String?) {
        val id = if (existing?.pending == true) existing.id else "pending-${UUID.randomUUID()}"
        if (key != null) {
            if (!PendingProviderSync.stageKey(vault, id, key)) { _notice.value = "密钥暂存失败：AndroidKeyStore 不可用"; return }
        } else if (existing?.pending == true && vault.get(pendingKeyId(id)) == null && !draft.keyRemoved) {
            _notice.value = "密钥暂存失败：找不到已暂存的密钥"; return
        }
        val replaceId = when {
            existing?.pending == true -> existing.replaceId
            else -> existing?.id ?: draft.replaceId?.takeIf { it.isNotBlank() && !it.startsWith("pending-") }
        }
        val hadKey = existing?.hasKey == true || vault.get(pendingKeyId(id)) != null
        val record = ProviderRecord(
            id = id, name = draft.name, protocol = draft.protocol, baseUrl = draft.baseUrl, models = draft.models,
            bindings = draft.bindings, keyTail = existing?.keyTail, hasKey = hadKey && !draft.keyRemoved,
            pending = true, replaceId = replaceId, available = false, clearKey = draft.keyRemoved,
        )
        _local.update { list -> list.filterNot { it.id == id } + record }
        persist(); rebuild()
        _notice.value = "已暂存，运行时启动后会自动保存"
    }

    private fun flushPending() {
        if (!syncing.compareAndSet(false, true)) return
        scope.launch {
            try {
                for (record in _local.value.filter { it.pending }) {
                    val channel = retryChannel() ?: break
                    try {
                        val key = vault.get(pendingKeyId(record.id))
                        var saved = JSONObject()
                        val pushed = PendingProviderSync.push(record, key, vault, { args ->
                            channel.request("channel-save", args, 2 * 60_000L) ?: JSONObject()
                        }, onSaved = { _, reply -> saved = reply })
                        val serverId = pushed.getOrThrow()
                        val oldBindings = _local.value.firstOrNull { it.id == record.replaceId && !it.pending }?.bindings.orEmpty()
                        val errors = applyBindings(channel, serverId, oldBindings, record.bindings)
                        val tail = saved.optString("keyTail").takeIf { it.isNotBlank() }
                        val savedRecord = ProviderRecord(
                            id = serverId, name = record.name, protocol = record.protocol, baseUrl = record.baseUrl,
                            models = record.models, bindings = record.bindings.filter { target -> errors.none { it.first == target } }.toSet(),
                            keyTail = tail, hasKey = tail != null && !record.clearKey, pending = false, available = tail != null && !record.clearKey,
                        )
                        _local.update { list -> list.filterNot { it.id == record.id || it.id == record.replaceId } + savedRecord }
                        persist(); rebuild()
                        _notice.value = if (errors.isEmpty()) "已暂存的服务商已自动保存" else "已自动保存，但绑定失败：" + errors.joinToString("；") { "${it.first}: ${it.second}" }
                        agent.refreshChannels()
                    } catch (error: Throwable) {
                        _notice.value = "已暂存的服务商自动保存失败：${error.message ?: error.javaClass.simpleName}（暂存保留）"
                    }
                }
            } finally { syncing.set(false) }
        }
    }

    private suspend fun retryChannel(): com.deskone.dsh.AgentChannel? {
        repeat(20) {
            agent.channelOrNull()?.let { return it }
            delay(150)
        }
        return null
    }

    /** 返回绑定失败的 (agent, message)，成功绑定的不包含在内。 */
    private suspend fun applyBindings(channel: com.deskone.dsh.AgentChannel, channelId: String, old: Set<String>, next: Set<String>): List<Pair<String, String>> {
        val errors = ArrayList<Pair<String, String>>()
        if (channelId.startsWith("pending-")) return ProviderCatalog.bindableTargets.map { it.first to "运行时没起来" }
        for (target in (old - next)) {
            runCatching { channel.channelUse(null, target, false) }.onFailure { errors += target to (it.message ?: "解除绑定失败") }
        }
        for (target in next) {
            runCatching { channel.channelUse(channelId, target, true) }.onFailure { errors += target to (it.message ?: "绑定失败") }
        }
        return errors
    }

    fun delete(record: ProviderRecord) {
        scope.launch {
            val targets = listOfNotNull(record.id, record.replaceId, _local.value.firstOrNull { it.replaceId == record.id }?.replaceId).distinct()
            _local.update { list -> list.filterNot { it.id in targets } }
            if (record.pending) vault.remove(pendingKeyId(record.id))
            persist(); rebuild()
            val hostBackendId = targets.firstOrNull { it != record.id } ?: record.id.takeIf { !it.startsWith("pending-") }
            if (record.pending) vault.remove(pendingKeyId(record.id))
            if (hostBackendId != null && !hostBackendId.startsWith("pending-")) {
                val channel = agent.channelOrNull()
                if (channel == null) _notice.value = "已从本机移除；运行时没起来，主机端记录会在下次连接后保留"
                else runCatching { channel.channelRemove(hostBackendId) }.onSuccess { _notice.value = "已删除服务商"; agent.refreshChannels() }
                    .onFailure { _notice.value = "删除服务商失败：${it.message}" }
            } else _notice.value = "已删除暂存服务商"
        }
    }

    fun discoverModels(draft: ProviderDraft, onResult: (Result<List<String>>) -> Unit) {
        val channel = agent.channelOrNull()
        if (channel == null) { onResult(Result.failure(IllegalStateException("运行时没起来：Agent 主机尚未就绪"))); return }
        val base = ProviderValidator.normalizeBaseUrl(draft.baseUrl) ?: run { onResult(Result.failure(IllegalArgumentException("Base URL 格式不正确"))); return }
        val pending = draft.id?.takeIf { it.startsWith("pending-") }
        val key = when {
            draft.keyRemoved -> null
            draft.keyTouched -> draft.newKey.trim().takeIf { it.isNotEmpty() }
            pending != null -> vault.get(pendingKeyId(pending))
            else -> null
        }
        val saved = if (pending == null) draft.id else draft.replaceId
        if (key == null && (draft.keyRemoved || draft.keyTouched || saved == null)) {
            onResult(Result.failure(IllegalArgumentException("请先填写 API 密钥"))); return
        }
        scope.launch {
            runCatching {
                channel.channelModels(
                    channelId = saved?.takeIf { key == null },
                    endpoints = mapOf(draft.protocol.wire to base), key = key,
                )
            }.onSuccess { onResult(Result.success(it)) }.onFailure { onResult(Result.failure(it)) }
        }
    }

    fun testConnection(draft: ProviderDraft, onResult: (Result<AgentChannelTestResult>) -> Unit) {
        val channel = agent.channelOrNull()
        if (channel == null) { onResult(Result.failure(IllegalStateException("运行时没起来：Agent 主机尚未就绪"))); return }
        val base = ProviderValidator.normalizeBaseUrl(draft.baseUrl) ?: run { onResult(Result.failure(IllegalArgumentException("Base URL 格式不正确"))); return }
        val pending = draft.id?.takeIf { it.startsWith("pending-") }
        val key = when {
            draft.keyRemoved -> null
            draft.keyTouched -> draft.newKey.trim().takeIf { it.isNotEmpty() }
            pending != null -> vault.get(pendingKeyId(pending))
            else -> null
        }
        val saved = if (pending == null) draft.id else draft.replaceId
        if (key == null && (draft.keyRemoved || draft.keyTouched || saved == null)) {
            onResult(Result.failure(IllegalArgumentException("请先填写 API 密钥"))); return
        }
        scope.launch {
            runCatching {
                channel.channelTest(
                    channelId = saved?.takeIf { key == null },
                    protocol = draft.protocol.wire, baseUrl = base, key = key,
                    model = ProviderValidator.modelIds(draft.models).firstOrNull(),
                )
            }.onSuccess { onResult(Result.success(it)) }.onFailure { onResult(Result.failure(it)) }
        }
    }

    private companion object { const val KEY_RECORDS = "provider_records_v1" }
}
