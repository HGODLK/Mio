package com.deskone.data.network

import com.deskone.core.model.ConnectionTestResult
import com.deskone.core.model.ModelProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/** 直接实现 Anthropic Messages 的 HTTP/SSE 流式客户端，含思考等级映射。 */
class AnthropicCompatibleClient(private val client: OkHttpClient) {
    suspend fun stream(
        profile: ModelProfile,
        apiKey: String?,
        systemPrompt: String,
        items: List<ConversationItem>,
        effort: String?,
        tools: List<LlmToolDefinition>,
        sink: StreamSink,
    ): LlmStreamResult {
        val body = buildBody(profile, systemPrompt, items, effort, tools, stream = true)
        val request = buildRequest(profile, apiKey, body)
        val call = client.newCall(request)
        val handle = currentCoroutineContext()[Job]?.invokeOnCompletion { if (it is CancellationException) call.cancel() }
        try {
            return withContext(Dispatchers.IO) { executeStream(call, apiKey, sink) }
        } finally {
            handle?.dispose()
        }
    }

    suspend fun testConnection(profile: ModelProfile, apiKey: String?): ConnectionTestResult {
        val body = JSONObject()
            .put("model", profile.modelId)
            .put("max_tokens", 16)
            .put("stream", false)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", "只回复 OK")))
        val request = buildRequest(profile, apiKey, body)
        val call = client.newCall(request)
        val started = System.currentTimeMillis()
        return try {
            withContext(Dispatchers.IO) {
                call.execute().use { response ->
                    val raw = response.body?.string().orEmpty()
                    if (!response.isSuccessful) throw ModelRequestException("HTTP ${response.code}: ${Redactor.message(raw, apiKey)}", response.code)
                    val json = JSONObject(raw)
                    val content = json.optJSONArray("content")?.let { array ->
                        (0 until array.length()).mapNotNull { i -> array.optJSONObject(i)?.takeIf { it.optText("type") == "text" }?.optText("text") }.joinToString("")
                    }.orEmpty()
                    ConnectionTestResult(false, true, "连接成功，模型返回：${content.take(80).ifBlank { "（空响应）" }}", System.currentTimeMillis() - started)
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (error: Exception) {
            ConnectionTestResult(false, false, Redactor.message(error.message, apiKey), System.currentTimeMillis() - started)
        }
    }

    private fun buildBody(
        profile: ModelProfile,
        systemPrompt: String,
        items: List<ConversationItem>,
        effort: String?,
        tools: List<LlmToolDefinition>,
        stream: Boolean,
    ): JSONObject {
        val messages = JSONArray()
        fun append(role: String, block: JSONObject) {
            val last = if (messages.length() > 0) messages.optJSONObject(messages.length() - 1) else null
            if (last != null && last.optString("role") == role) {
                last.optJSONArray("content")?.put(block) ?: run {
                    val array = JSONArray().put(JSONObject().put("type", "text").put("text", last.optText("content"))).put(block)
                    last.put("content", array)
                }
            } else {
                messages.put(JSONObject().put("role", role).put("content", JSONArray().put(block)))
            }
        }
        items.forEach { item ->
            when (item) {
                is ConversationItem.User -> append("user", JSONObject().put("type", "text").put("text", item.text))
                is ConversationItem.Assistant -> {
                    if (item.text.isNotBlank()) append("assistant", JSONObject().put("type", "text").put("text", item.text))
                    item.toolCalls.forEach { call ->
                        append("assistant", JSONObject()
                            .put("type", "tool_use")
                            .put("id", call.id)
                            .put("name", call.name)
                            .put("input", runCatching { JSONObject(call.argumentsJson) }.getOrDefault(JSONObject())))
                    }
                }
                is ConversationItem.ToolResult -> append("user", JSONObject()
                    .put("type", "tool_result")
                    .put("tool_use_id", item.callId)
                    .put("content", item.content)
                    .put("is_error", item.isError))
            }
        }
        val body = JSONObject()
            .put("model", profile.modelId)
            .put("max_tokens", 32768)
            .put("stream", stream)
            .put("messages", messages)
        if (systemPrompt.isNotBlank()) body.put("system", systemPrompt)
        if (effort?.isNotBlank() == true) {
            val budget = when (effort.lowercase()) {
                "low" -> 1024
                "high" -> 8192
                else -> 16384
            }
            body.put("thinking", JSONObject().put("type", "enabled").put("budget_tokens", budget))
        }
        if (tools.isNotEmpty()) {
            body.put("tools", JSONArray().apply {
                tools.forEach { tool ->
                    put(JSONObject()
                        .put("name", tool.name)
                        .put("description", tool.description)
                        .put("input_schema", tool.parameters))
                }
            })
        }
        return body
    }

    private fun buildRequest(profile: ModelProfile, apiKey: String?, body: JSONObject): Request {
        val builder = HttpSupport.addCommonHeaders(Request.Builder().url(endpoint(profile.baseUrl)))
            .header("anthropic-version", "2023-06-01")
            .post(body.toString().toRequestBody(HttpSupport.JSON_MEDIA_TYPE))
        if (!apiKey.isNullOrBlank()) builder.header("x-api-key", apiKey)
        return builder.build()
    }

    private fun endpoint(base: String): String {
        val trimmed = base.trim().trimEnd('/')
        return when {
            trimmed.endsWith("/v1/messages") || trimmed.endsWith("/messages") -> trimmed
            trimmed.endsWith("/v1") -> "$trimmed/messages"
            else -> "$trimmed/v1/messages"
        }
    }

    private fun executeStream(call: Call, apiKey: String?, sink: StreamSink): LlmStreamResult = runBlocking {
        val text = StringBuilder()
        val thinking = StringBuilder()
        val blocks = sortedMapOf<Int, BlockBuilder>()
        var finishReason: String? = null
        call.execute().use { response ->
            if (!response.isSuccessful) {
                throw ModelRequestException("HTTP ${response.code}: ${HttpSupport.errorText(response, apiKey)}", response.code)
            }
            val source = response.body?.source() ?: throw ModelRequestException("响应正文为空")
            while (!source.exhausted()) {
                val raw = source.readUtf8Line() ?: break
                val line = raw.trim()
                if (!line.startsWith("data:")) continue
                val payload = line.removePrefix("data:").trim()
                if (payload.isEmpty() || payload == "[DONE]") continue
                val json = runCatching { JSONObject(payload) }.getOrNull() ?: continue
                when (json.optText("type")) {
                    "error" -> {
                        val message = json.optJSONObject("error")?.optText("message").orEmpty()
                        throw ModelRequestException(Redactor.message(message, apiKey))
                    }
                    "content_block_start" -> {
                        val index = json.optInt("index")
                        val block = json.optJSONObject("content_block") ?: continue
                        val builder = BlockBuilder(type = block.optText("type"))
                        when (builder.type) {
                            "tool_use" -> {
                                builder.id = block.optText("id")
                                builder.name = block.optText("name")
                                builder.inputObject = block.optJSONObject("input")
                            }
                            "thinking" -> builder.thinking.append(block.optText("thinking"))
                            "text" -> builder.text.append(block.optText("text"))
                        }
                        blocks[index] = builder
                    }
                    "content_block_delta" -> {
                        val index = json.optInt("index")
                        val builder = blocks.getOrPut(index) { BlockBuilder("text") }
                        val delta = json.optJSONObject("delta") ?: continue
                        when (delta.optText("type")) {
                            "thinking_delta" -> {
                                val value = delta.optText("thinking")
                                builder.thinking.append(value); thinking.append(value); sink.onThinking(value)
                            }
                            "text_delta" -> {
                                val value = delta.optText("text")
                                builder.text.append(value); text.append(value); sink.onText(value)
                            }
                            "input_json_delta" -> builder.arguments.append(delta.optText("partial_json"))
                        }
                    }
                    "message_delta" -> {
                        finishReason = json.optJSONObject("delta")?.optText("stop_reason")?.ifBlank { finishReason }
                    }
                }
            }
        }
        val calls = blocks.values.filter { it.type == "tool_use" }.mapIndexedNotNull { index, block ->
            if (block.name.isBlank()) return@mapIndexedNotNull null
            val rawInput = block.arguments.toString()
            val input = block.inputObject?.takeIf { it.length() > 0 } ?: runCatching { JSONObject(rawInput) }.getOrDefault(JSONObject())
            LlmToolCall(block.id.ifBlank { "toolu_$index" }, block.name, input.toString())
        }
        LlmStreamResult(text.toString(), thinking.toString(), calls, finishReason)
    }

    private data class BlockBuilder(
        val type: String,
        var id: String = "",
        var name: String = "",
        var inputObject: JSONObject? = null,
        val text: StringBuilder = StringBuilder(),
        val thinking: StringBuilder = StringBuilder(),
        val arguments: StringBuilder = StringBuilder(),
    )
}