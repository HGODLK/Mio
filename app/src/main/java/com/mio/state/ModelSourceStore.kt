package com.mio.state

import android.content.Context
import androidx.core.content.edit
import com.mio.core.model.AgentBackend
import com.mio.core.model.ModelSource
import com.mio.core.model.ModelSourceRef
import com.mio.core.model.NativeModelRouting
import com.mio.dsh.AgentModelChannel
import com.mio.dsh.AgentOption
import com.mio.core.model.ModelLabels
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** 每个后端独立保存模型来源；切换来源不动登录凭据，也不删除服务商记录。 */
class ModelSourceStore(context: Context) {
    private val prefs = context.getSharedPreferences("deskone_model_sources", Context.MODE_PRIVATE)
    private val _sources = MutableStateFlow(loadSources())
    val sources: StateFlow<Map<String, ModelSource>> = _sources.asStateFlow()
    private val _channels = MutableStateFlow(loadChannels())
    val selectedChannels: StateFlow<Map<String, String>> = _channels.asStateFlow()

    private fun loadSources(): Map<String, ModelSource> =
        supportedBackends().mapNotNull { backend ->
            prefs.getString("model_source.${backend.wire}", null)?.let { raw ->
                ModelSource.entries.firstOrNull { it.name == raw || it.wire == raw }?.let { backend.wire to it }
            }
        }.toMap()

    private fun loadChannels(): Map<String, String> =
        supportedBackends().mapNotNull { backend ->
            prefs.getString("provider_channel.${backend.wire}", null)?.takeIf { it.isNotBlank() }?.let { backend.wire to it }
        }.toMap()

    fun storedSource(backend: AgentBackend): ModelSource? = _sources.value[backend.wire]

    fun selectedChannel(backend: AgentBackend): String? = _channels.value[backend.wire]

    fun setSource(backend: AgentBackend, source: ModelSource) {
        if (!ModelSourceCatalog.supportsSource(backend)) return
        prefs.edit { putString("model_source.${backend.wire}", source.name) }
        _sources.update { it + (backend.wire to source) }
    }

    fun selectChannel(backend: AgentBackend, channelId: String) {
        if (!ModelSourceCatalog.supportsSource(backend) || channelId.isBlank()) return
        prefs.edit { putString("provider_channel.${backend.wire}", channelId) }
        _channels.update { it + (backend.wire to channelId) }
    }

    /** 原子切换失败时恢复切换前的已保存来源与渠道；null 表示恢复为“未保存”，继续沿用有效默认。 */
    fun restore(backend: AgentBackend, source: ModelSource?, channelId: String?) {
        if (!ModelSourceCatalog.supportsSource(backend)) return
        prefs.edit {
            if (source == null) remove("model_source.${backend.wire}") else putString("model_source.${backend.wire}", source.name)
            if (channelId == null) remove("provider_channel.${backend.wire}") else putString("provider_channel.${backend.wire}", channelId)
        }
        _sources.update { if (source == null) it - backend.wire else it + (backend.wire to source) }
        _channels.update { if (channelId == null) it - backend.wire else it + (backend.wire to channelId) }
    }

    companion object {
        fun supportedBackends(): List<AgentBackend> = listOf(AgentBackend.CLAUDE_CODE, AgentBackend.CODEX, AgentBackend.DSH)
        const val SOURCE_KEY_PREFIX = "model_source."
    }
}

/** 服务商模式下输入框可选的模型：显示真实模型 ID，请求值对 Claude 需要映射回槽位。 */
data class ProviderModelChoice(
    val modelId: String,
    val requestModelId: String,
    val displayName: String,
)

data class ProviderChoice(
    val id: String,
    val name: String,
    val models: List<ProviderModelChoice>,
)

/** 后端兼容性、来源默认值与候选服务商的纯逻辑。 */
object ModelSourceCatalog {
    fun supportsSource(backend: AgentBackend): Boolean =
        backend in ModelSourceStore.supportedBackends()

    /** 主机给出 fits 时以它为准；旧主机没有 fits 时退回渠道地址与协议判断。 */
    fun isCompatible(backend: AgentBackend, channel: AgentModelChannel): Boolean {
        if (!supportsSource(backend)) return false
        if (backend == AgentBackend.DSH) return channel.hasKey && backend.wire in channel.uses
        if (channel.fits.isNotEmpty()) return backend.wire in channel.fits
        if (!channel.hasKey) return false
        val transport = channel.transport
        if (transport == "gateway") return channel.endpoints.isNotEmpty() && channel.models.isNotEmpty()
        return when (backend) {
            AgentBackend.CLAUDE_CODE -> channel.endpoints.containsKey("anthropic") && channel.models.isNotEmpty()
            AgentBackend.CODEX -> (channel.endpoints.containsKey("responses") || channel.endpoints.containsKey("openai")) && channel.models.isNotEmpty()
            else -> false
        }
    }

    fun providerChoices(
        backend: AgentBackend,
        channels: List<AgentModelChannel>,
        providers: List<ProviderRecord>,
    ): List<ProviderChoice> {
        if (!supportsSource(backend)) return emptyList()
        val records = providers.associateBy { it.id }
        val result = ArrayList<ProviderChoice>()
        val seen = HashSet<String>()
        for (channel in channels) {
            if (!channel.hasKey || !isCompatible(backend, channel)) continue
            val configured = records[channel.id]
            val ids = if (channel.models.isNotEmpty()) channel.models else configured?.models?.map { it.id.trim() }.orEmpty()
            val models = modelChoices(backend, ids, channel.modelSlots["default"]).named(configured)
            if (models.isEmpty()) continue
            seen += channel.id
            result += ProviderChoice(channel.id, configured?.name?.takeIf { it.isNotBlank() } ?: channel.name, models)
        }
        // 主机列表暂时不可用时，本地保存的可用服务商仍可展示；真正打开会话时由主机再校验。
        for (record in providers) {
            if (record.id in seen || record.pending || !record.available || !record.hasKey) continue
            if (channels.isNotEmpty() && channels.none { it.id == record.id }) continue
            if (!record.bindings.contains(backend.wire)) continue
            val models = modelChoices(backend, record.models.map { it.id.trim() }).named(record)
            if (models.isNotEmpty()) result += ProviderChoice(record.id, record.name, models)
        }
        return result
    }

    private fun List<ProviderModelChoice>.named(record: ProviderRecord?) = map { choice ->
        val name = record?.models?.firstOrNull { it.id.trim() == choice.modelId }?.displayName?.trim()
        if (name.isNullOrBlank()) choice else choice.copy(displayName = name)
    }

    private fun modelChoices(backend: AgentBackend, rawIds: List<String>, defaultModel: String? = null): List<ProviderModelChoice> {
        val raw = rawIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        // 与主机一致：渠道默认模型排第一，Claude 槽位按这个顺序映射到 default/sonnet/opus/haiku。
        val preferred = defaultModel?.trim()
        val ids = if (!preferred.isNullOrEmpty() && preferred in raw) listOf(preferred) + raw.filter { it != preferred } else raw
        if (backend == AgentBackend.CLAUDE_CODE) {
            // Claude Code 只能寻址 default/sonnet/opus/haiku 四个槽位；超出部分不展示，绝不静默回退到第一个模型。
            return ids.take(NativeModelRouting.claudeSlots.size).mapIndexed { index, modelId ->
                ProviderModelChoice(modelId = modelId, requestModelId = NativeModelRouting.claudeSlots[index], displayName = modelId)
            }
        }
        return ids.map { modelId -> ProviderModelChoice(modelId = modelId, requestModelId = modelId, displayName = modelId) }
    }

    fun candidatesFor(backend: AgentBackend, channels: List<AgentModelChannel>, providers: List<ProviderRecord>): List<ProviderChoice> =
        providerChoices(backend, channels, providers)

    /**
     * 新对话的有效来源：用户显式保存的选择优先；未保存过时，有可用服务商则沿用旧的“绑定服务商”习惯，
     * 否则走官方登录。设置页会把解析结果写回，之后用户切换会一直生效。
     */
    fun effectiveSource(stored: ModelSource?, candidates: List<ProviderChoice>): ModelSource =
        stored ?: if (candidates.isNotEmpty()) ModelSource.PROVIDER else ModelSource.OFFICIAL_LOGIN

    fun effectiveChannel(
        backend: AgentBackend,
        source: ModelSource,
        storedChannelId: String?,
        channels: List<AgentModelChannel>,
        candidates: List<ProviderChoice>,
    ): ProviderChoice? {
        if (source != ModelSource.PROVIDER) return null
        return candidates.firstOrNull { it.id == storedChannelId }
            ?: candidates.firstOrNull { channel -> channels.firstOrNull { it.id == channel.id }?.uses?.contains(backend.wire) == true }
            ?: candidates.firstOrNull()
    }

    fun effectiveRef(
        backend: AgentBackend,
        stored: ModelSource?,
        storedChannelId: String?,
        channels: List<AgentModelChannel>,
        providers: List<ProviderRecord>,
    ): ModelSourceRef? {
        if (!supportsSource(backend)) return null
        val candidates = candidatesFor(backend, channels, providers)
        val source = effectiveSource(stored, candidates)
        if (source == ModelSource.OFFICIAL_LOGIN) return ModelSourceRef(ModelSource.OFFICIAL_LOGIN)
        val channel = effectiveChannel(backend, source, storedChannelId, channels, candidates) ?: return null
        return ModelSourceRef(ModelSource.PROVIDER, channel.id, channel.name)
    }

    /** 展示用的真实模型 ID：服务商会话优先用 host 按来源裁剪后的能力选项，不做大小写或后缀美化。 */
    fun displayModelId(
        backend: AgentBackend,
        capsModel: String?,
        options: List<AgentOption>,
        providerSource: Boolean,
        channelModels: List<String>,
    ): String {
        val raw = ModelLabels.extractModelId(capsModel.orEmpty())
        if (raw.isBlank()) return ""
        if (providerSource) {
            options.firstOrNull { it.id == raw }?.let { option ->
                val label = ModelLabels.extractModelId(option.label.orEmpty())
                if (label.isNotBlank()) return label
            }
            return raw
        }
        if (backend == AgentBackend.CLAUDE_CODE && channelModels.isNotEmpty()) {
            NativeModelRouting.claudeSlotMap(channelModels)[raw]?.let { return it }
        }
        return raw
    }

    /** 用户选中某个模型选项时，后端实际应生效的真实模型 ID。 */
    fun actualModelOf(options: List<AgentOption>, requestId: String): String? {
        val option = options.firstOrNull { it.id == requestId } ?: return null
        return ModelLabels.extractModelId(option.label.orEmpty()).takeIf { it.isNotBlank() } ?: ModelLabels.extractModelId(option.id)
    }
}
