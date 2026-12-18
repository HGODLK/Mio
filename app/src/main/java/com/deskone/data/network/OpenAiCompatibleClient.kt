package com.deskone.data.network

import com.deskone.core.model.ConnectionTestResult
import com.deskone.core.model.ModelProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import kotlin.coroutines.coroutineContext

/** 直接实现 OpenAI Chat Completions 的 HTTP/SSE 流式客户端。 */
class OpenAiCompatibleClient(private val client: OkHttpClient) {
    suspend fun stream(
        profile: ModelProfile,
        apiKey: String?,
        systemPrompt: String,
        items: List<ConversationItem>,
        effort: String?,
        tools: List<LlmToolDefinition>,
        sink: StreamSink,
    ): LlmStreamResult {
        val body = buildRequest(profile, systemPrompt, items, effort, tools, stream = true)
        val request = buildHttpRequest(profile, apiKey, body)
        val call = client.newCall(request)
        val cancelHandle = currentCoroutineContext()[kotlinx.coroutines.Job]?.invokeOnCompletion { cause ->
            if (cause is CancellationException) call.cancel()
        }
        try {
            return withContext(Dispatchers.IO) { executeStream(call, apiKey, sink) }
        } finally {
            cancelHandle?.dispose()
        }
    }

    suspend fun testConnection(profile: ModelProfile, apiKey: String?): ConnectionTestResult {
        val body = JSONObject()
            .put("model", profile.modelId)
            .put("stream", false)
            .put("max_tokens", 16)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", "只回复 OK")))
        val request = buildHttpRequest(profile, apiKey, body)
        val call = client.newCall(request)
        val started = System.currentTimeMillis()
        return try {
            withContext(Dispatchers.IO) {
                call.execute().use { response ->
                    val text = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        throw ModelRequestException("HTTP ${response.code}: ${Redactor.message(text, apiKey)}", response.code)
                    }
                    val json = JSONObject(text)
                    val content = json.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")?.optText("content").orEmpty()
                    ConnectionTestResult(false, true, "连接成功，模型返回：${content.take(80).ifBlank { "（空响应）" }}", System.currentTimeMillis() - started)
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (error: Exception) {
            ConnectionTestResult(false, false, Redactor.message(error.message, apiKey), System.currentTimeMillis() - started)
        }
    }

    private fun buildRequest(
        profile: ModelProfile,
        systemPrompt: String,
        items: List<ConversationItem>,
        effort: String?,
        tools: List<LlmToolDefinition>,
        stream: Boolean,
    ): JSONObject {
        val messages = JSONArray()
        if (systemPrompt.isNotBlank()) messages.put(JSONObject().put("role", "system").put("content", systemPrompt))
        items.forEach { item ->
            when (item) {
                is ConversationItem.User -> messages.put(JSONObject().put("role", "user").put("content", item.text))
                is ConversationItem.Assistant -> {
                    val msg = JSONObject().put("role", "assistant").put("content", item.text)
                    if (item.toolCalls.isNotEmpty()) {
                        msg.put("tool_calls", JSONArray().apply {
                            item.toolCalls.forEach { call ->
                                put(JSONObject()
                                    .put("id", call.id)
                                    .put("type", "function")
                                    .put("function", JSONObject().put("name", call.name).put("arguments", call.argumentsJson.ifBlank { "{}" })))
                            }
                        })
                    }
                    messages.put(msg)
                }
                is ConversationItem.ToolResult -> messages.put(
                    JSONObject()
                        .put("role", "tool")
                        .put("tool_call_id", item.callId)
                        .put("content", item.content),
                )
            }
        }
        val body = JSONObject()
            .put("model", profile.modelId)
            .put("stream", stream)
            .put("messages", messages)
        if (effort?.isNotBlank() == true) body.put("reasoning_effort", effort)
        if (tools.isNotEmpty()) {
            body.put("tools", JSONArray().apply {
                tools.forEach { definition ->
                    put(JSONObject()
                        .put("type", "function")
                        .put("function", JSONObject()
                            .put("name", definition.name)
                            .put("description", definition.description)
                            .put("parameters", definition.parameters)))
                }
            })
            body.put("tool_choice", "auto")
        }
        return body
    }

    private fun buildHttpRequest(profile: ModelProfile, apiKey: String?, body: JSONObject): Request {
        val url = endpoint(profile.baseUrl, "chat/completions")
        val builder = HttpSupport.addCommonHeaders(Request.Builder().url(url))
            .post(body.toString().toRequestBody(HttpSupport.JSON_MEDIA_TYPE))
        if (!apiKey.isNullOrBlank()) builder.header("Authorization", "Bearer $apiKey")
        return builder.build()
    }

    private fun endpoint(base: String, suffix: String): String {
        val trimmed = base.trim().trimEnd('/')
        if (trimmed.endsWith("/$suffix")) return trimmed
        return "$trimmed/$suffix"
    }

    private fun executeStream(call: Call, apiKey: String?, sink: StreamSink): LlmStreamResult = runBlockingIo {
        val text = StringBuilder()
        val thinking = StringBuilder()
        val toolBuilders = linkedMapOf<Int, ToolBuilder>()
        var finishReason: String? = null
        call.execute().use { response ->
            if (!response.isSuccessful) {
                throw ModelRequestException("HTTP ${response.code}: ${HttpSupport.errorText(response, apiKey)}", response.code)
            }
            val source = response.body?.source() ?: throw ModelRequestException("响应正文为空")
            while (!source.exhausted()) {
                coroutineContext.ensureActive()
                val raw = source.readUtf8Line() ?: break
                val line = raw.trim()
                if (line.isEmpty() || line.startsWith(":")) continue
                val payload = when {
                    line.startsWith("data:") -> line.removePrefix("data:").trim()
                    line.startsWith("{") -> line
                    else -> continue
                }
                if (payload == "[DONE]") break
                val json = runCatching { JSONObject(payload) }.getOrNull() ?: continue
                parseError(json, apiKey)?.let { throw ModelRequestException(it) }
                val choices = json.optJSONArray("choices")
                if (choices == null || choices.length() == 0) {
                    parseNonStreaming(json, text, thinking, toolBuilders)
                    continue
                }
                val choice = choices.optJSONObject(0) ?: continue
                val delta = choice.optJSONObject("delta") ?: choice.optJSONObject("message") ?: continue
                val reason = delta.optText("reasoning_content").ifBlank { delta.optText("reasoning") }
                if (reason.isNotEmpty()) {
                    thinking.append(reason); sink.onThinking(reason)
                }
                val content = delta.optText("content")
                if (content.isNotEmpty()) {
                    text.append(content); sink.onText(content)
                }
                delta.optJSONArray("tool_calls")?.let { array ->
                    for (index in 0 until array.length()) {
                        val item = array.optJSONObject(index) ?: continue
                        val slot = item.optInt("index", index)
                        val builder = toolBuilders.getOrPut(slot) { ToolBuilder() }
                        builder.id = item.optText("id")
                        item.optJSONObject("function")?.let { function ->
                            builder.name += function.optText("name")
                            builder.arguments.append(function.optText("arguments"))
                        }
                    }
                }
                choice.optText("finish_reason").takeIf { it.isNotBlank() }?.let { finishReason = it }
            }
        }
        LlmStreamResult(text.toString(), thinking.toString(), finalizeTools(toolBuilders), finishReason)
    }

    private fun parseNonStreaming(
        json: JSONObject,
        text: StringBuilder,
        thinking: StringBuilder,
        tools: MutableMap<Int, ToolBuilder>,
    ) {
        val message = json.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message") ?: return
        val reason = message.optText("reasoning_content").ifBlank { message.optText("reasoning") }
        if (reason.isNotEmpty()) thinking.append(reason)
        val content = message.optText("content")
        if (content.isNotEmpty()) text.append(content)
        message.optJSONArray("tool_calls")?.let { array ->
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val builder = ToolBuilder()
                builder.id = item.optText("id")
                item.optJSONObject("function")?.let {
                    builder.name = it.optText("name")
                    builder.arguments.append(it.optText("arguments"))
                }
                tools[i] = builder
            }
        }
    }

    private fun parseError(json: JSONObject, apiKey: String?): String? {
        val error = json.optJSONObject("error") ?: return null
        return Redactor.message(error.optString("message").ifBlank { error.toString() }, apiKey)
    }

    private fun finalizeTools(builders: Map<Int, ToolBuilder>): List<LlmToolCall> = builders.toSortedMap().mapNotNull { (index, builder) ->
        if (builder.name.isBlank()) return@mapNotNull null
        LlmToolCall(
            id = builder.id.ifBlank { "call_${index}_${System.currentTimeMillis()}" },
            name = builder.name,
            argumentsJson = builder.arguments.toString().ifBlank { "{}" },
        )
    }

    private data class ToolBuilder(
        var id: String = "",
        var name: String = "",
        val arguments: StringBuilder = StringBuilder(),
    )

    private inline fun <T> runBlockingIo(crossinline block: suspend () -> T): T {
        return kotlinx.coroutines.runBlocking { block() }
    }
}