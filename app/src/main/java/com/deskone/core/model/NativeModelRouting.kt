package com.deskone.core.model

/**
 * Claude Code 原生会话只接受 default/sonnet/opus/haiku 等模型槽位，不直接接受渠道里的真实模型 ID。
 * 渠道保存时按服务商模型顺序写入槽位，界面选择模型时再换回对应槽位，避免切换静默失败。
 */
object NativeModelRouting {
    val claudeSlots = listOf("default", "sonnet", "opus", "haiku")

    fun claudeSlotMap(models: List<String>): Map<String, String> {
        val ids = models.map { it.trim() }.filter { it.isNotEmpty() }
        val fallback = ids.firstOrNull() ?: return emptyMap()
        return claudeSlots.withIndex().associate { (index, slot) -> slot to ids.getOrElse(index) { fallback } }
    }

    fun sessionModelId(backend: AgentBackend?, requestedProviderModel: String, providerModels: List<String>): String {
        if (backend != AgentBackend.CLAUDE_CODE) return requestedProviderModel
        val index = providerModels.indexOf(requestedProviderModel)
        return claudeSlots.getOrNull(index) ?: requestedProviderModel
    }
}
