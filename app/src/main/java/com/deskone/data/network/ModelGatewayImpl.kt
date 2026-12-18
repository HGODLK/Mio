package com.deskone.data.network

import com.deskone.core.model.ConnectionTestResult
import com.deskone.core.model.ModelProfile
import com.deskone.core.model.ModelProvider

/** 按渠道协议分派测试与流式会话。 */
class ModelGatewayImpl(client: okhttp3.OkHttpClient) : ModelGateway {
    private val openAi = OpenAiCompatibleClient(client)
    private val anthropic = AnthropicCompatibleClient(client)
    private val dsh = DshBridgeClient(client)

    override suspend fun stream(
        profile: ModelProfile,
        apiKey: String?,
        systemPrompt: String,
        items: List<ConversationItem>,
        effort: String?,
        tools: List<LlmToolDefinition>,
        sink: StreamSink,
    ): LlmStreamResult = when (profile.provider) {
        ModelProvider.OPENAI_COMPATIBLE -> openAi.stream(profile, apiKey, systemPrompt, items, effort, tools, sink)
        ModelProvider.ANTHROPIC_COMPATIBLE -> anthropic.stream(profile, apiKey, systemPrompt, items, effort, tools, sink)
        ModelProvider.DSH -> throw ModelRequestException(
            "当前 DSH 渠道用于本机/局域网桥接连接验证；请在设置中选择 OpenAI 或 Anthropic 兼容模型渠道进行流式对话",
        )
    }

    override suspend fun testConnection(profile: ModelProfile, apiKey: String?): ConnectionTestResult = when (profile.provider) {
        ModelProvider.OPENAI_COMPATIBLE -> openAi.testConnection(profile, apiKey)
        ModelProvider.ANTHROPIC_COMPATIBLE -> anthropic.testConnection(profile, apiKey)
        ModelProvider.DSH -> dsh.testConnection(profile, apiKey)
    }
}