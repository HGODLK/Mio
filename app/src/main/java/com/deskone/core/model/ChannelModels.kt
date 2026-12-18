package com.deskone.core.model

/** 模型渠道协议。DSH 走本机或局域网桥接服务，其余两种直接访问兼容端点。 */
enum class ModelProvider(val label: String, val shortLabel: String) {
    DSH("DSH 本机 / 局域网", "DSH"),
    OPENAI_COMPATIBLE("OpenAI 兼容协议", "OpenAI"),
    ANTHROPIC_COMPATIBLE("Anthropic 兼容协议", "Anthropic"),
}

/** 可持久化的模型渠道配置。API Key 不进入该模型，统一保存到设备密钥库。 */
data class ModelProfile(
    val id: String,
    val name: String,
    val modelId: String,
    val provider: ModelProvider,
    val baseUrl: String,
    val contextWindow: Int,
    val reasoningLevels: List<String>,
    val hasApiKey: Boolean = false,
) {
    val isValid: Boolean
        get() = id.isNotBlank() && name.isNotBlank() && modelId.isNotBlank() && baseUrl.isNotBlank() && reasoningLevels.isNotEmpty()
}

/** 首次安装只提供一个真实的本地 DSH 入口；测试渠道由用户在设置中录入。 */
fun defaultModelProfiles(): List<ModelProfile> = listOf(
    ModelProfile(
        id = "dsh-local",
        name = "DSH 本机 Agent",
        modelId = "dsh-local-agent",
        provider = ModelProvider.DSH,
        baseUrl = "http://127.0.0.1:3080",
        contextWindow = 128_000,
        reasoningLevels = listOf("low", "high", "max"),
    ),
)

fun effortTitle(level: String): String = when (level.lowercase()) {
    "low", "minimal" -> "低"
    "medium" -> "中"
    "high" -> "高"
    "max", "xhigh" -> "最大"
    else -> level
}