package com.deskone.data.channel

import com.deskone.core.model.ModelProfile
import com.deskone.core.storage.AppPreferences
import com.deskone.core.storage.SecretStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

/** 模型渠道元数据与加密凭据的统一入口。 */
class ChannelRepository(
    private val prefs: AppPreferences,
    private val secrets: SecretStore,
) {
    private val _profiles = MutableStateFlow(loadProfilesWithSecretState())
    val profiles: StateFlow<List<ModelProfile>> = _profiles.asStateFlow()

    private val initialProfileId = prefs.selectedModelId.takeIf { id -> _profiles.value.any { it.id == id } }
        ?: _profiles.value.first().id
    private val _selectedId = MutableStateFlow(initialProfileId)
    val selectedId: StateFlow<String> = _selectedId.asStateFlow()
    private val _selectedEffort = MutableStateFlow(effortFor(initialProfileId))
    val selectedEffort: StateFlow<String> = _selectedEffort.asStateFlow()

    fun selectedProfile(): ModelProfile =
        _profiles.value.firstOrNull { it.id == _selectedId.value } ?: _profiles.value.first()

    fun profile(id: String): ModelProfile? = _profiles.value.firstOrNull { it.id == id }

    fun apiKey(id: String): String? = secrets.get("channel_key_$id")

    fun hasApiKey(id: String): Boolean = secrets.has("channel_key_$id")

    fun setSelected(id: String) {
        if (_profiles.value.none { it.id == id }) return
        _selectedId.value = id
        prefs.selectedModelId = id
        val effort = effortFor(id)
        prefs.setEffort(id, effort)
        _selectedEffort.value = effort
    }

    fun saveProfile(profile: ModelProfile, newKey: String?, clearKey: Boolean = false): ModelProfile {
        val normalized = profile.copy(
            id = profile.id.ifBlank { "channel-${UUID.randomUUID()}" },
            reasoningLevels = profile.reasoningLevels.map { it.trim().lowercase() }.filter { it.isNotBlank() }.distinct()
                .ifEmpty { listOf("low", "high", "max") },
            contextWindow = profile.contextWindow.coerceAtLeast(1024),
        )
        if (clearKey) secrets.remove("channel_key_${normalized.id}")
        else if (!newKey.isNullOrBlank()) secrets.put("channel_key_${normalized.id}", newKey.trim())
        val stored = normalized.copy(hasApiKey = hasApiKey(normalized.id))
        val updated = _profiles.value.toMutableList()
        val index = updated.indexOfFirst { it.id == stored.id }
        if (index >= 0) updated[index] = stored else updated += stored
        _profiles.value = updated
        prefs.saveProfiles(updated)
        setSelected(stored.id)
        return stored
    }

    fun deleteProfile(id: String): Boolean {
        if (_profiles.value.size <= 1 || _profiles.value.none { it.id == id }) return false
        val remaining = _profiles.value.filterNot { it.id == id }
        secrets.remove("channel_key_$id")
        _profiles.value = remaining
        prefs.saveProfiles(remaining)
        if (_selectedId.value == id) setSelected(remaining.first().id)
        return true
    }

    fun effortFor(profileId: String): String {
        val profile = profile(profileId) ?: return "high"
        val levels = profile.reasoningLevels
        val saved = prefs.effortFor(profileId)
        return saved?.takeIf { it in levels } ?: levels.firstOrNull { it == "high" } ?: levels[levels.size / 2]
    }

    fun setEffort(profileId: String, effort: String) {
        val profile = profile(profileId) ?: return
        if (effort in profile.reasoningLevels) {
            prefs.setEffort(profileId, effort)
            if (_selectedId.value == profileId) _selectedEffort.value = effort
        }
    }

    private fun loadProfilesWithSecretState(): List<ModelProfile> =
        prefs.loadProfiles().map { it.copy(hasApiKey = hasApiKey(it.id)) }
}