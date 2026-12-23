package com.mio.core.storage

import com.mio.core.model.AgentBackend
import com.mio.core.model.ChatMessage
import com.mio.core.model.ChatThread
import com.mio.core.model.TitleKind
import com.mio.core.model.DiffLine
import com.mio.core.model.DiffLineType
import com.mio.core.model.FileDiff
import com.mio.core.model.GateStatus
import com.mio.core.model.MessageContentBlock
import com.mio.core.model.MessageRole
import com.mio.core.model.ModelSource
import com.mio.core.model.QuestionGateState
import com.mio.core.model.QuestionOptionState
import com.mio.core.model.ReasoningBlock
import com.mio.core.model.SafetyGateState
import com.mio.core.model.SendState
import com.mio.core.model.TextBlock
import com.mio.core.model.ToolCallBlock
import com.mio.core.model.ToolCallState
import com.mio.core.model.ToolCallStatus
import com.mio.core.model.legacyMessageBlocks
import org.json.JSONArray
import org.json.JSONObject

/** 会话 JSON 编解码保持在纯 JVM 层，便于直接验证旧记录兼容与有序块往返。 */
internal object ConversationCodec {
    fun encodeThreads(threads: List<ChatThread>): String = JSONArray().apply {
        threads.takeLast(80).forEach { put(threadToJson(it)) }
    }.toString()

    fun decodeThreads(raw: String?): List<ChatThread> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            List(array.length()) { index -> threadFromJson(array.getJSONObject(index)) }
        }.getOrDefault(emptyList())
    }

    /**
     * 宽松解码旧 threads.json：单条记录损坏只跳过该条，其它线程照常恢复。
     * 仅用于旧格式迁移与损坏隔离，不改变严格 [decodeThreads] 的语义。
     */
    fun decodeThreadsLenient(raw: String?): List<ChatThread> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            val out = ArrayList<ChatThread>(array.length())
            for (index in 0 until array.length()) {
                val thread = runCatching { threadFromJson(array.getJSONObject(index)) }.getOrNull() ?: continue
                out += thread
            }
            out
        }.getOrDefault(emptyList())
    }

    /** 单线程分片的编码：元素结构与旧 threads.json 数组里的对象完全同构，方便旧数据互读。 */
    fun encodeThread(thread: ChatThread): String = threadToJson(thread).toString()

    /** 解码单个线程分片；兼容误存成旧数组格式的分片（取第一个元素），无法解析时返回 null 由调用方隔离。 */
    fun decodeThread(raw: String?): ChatThread? {
        if (raw.isNullOrBlank()) return null
        return runCatching {
            val trimmed = raw.trim()
            if (trimmed.startsWith("[")) {
                val array = JSONArray(trimmed)
                if (array.length() == 0) null else threadFromJson(array.getJSONObject(0))
            } else {
                threadFromJson(JSONObject(trimmed))
            }
        }.getOrNull()
    }

    fun threadToJson(thread: ChatThread) = JSONObject()
        .put("id", thread.id)
        .put("projectId", thread.projectId)
        .put("title", thread.title)
        .put("contextTrayVisible", thread.contextTrayVisible)
        .put("createdAt", thread.createdAt)
        .put("updatedAt", thread.updatedAt)
        .put("backend", thread.backend.name)
        .put("remoteSessionId", thread.remoteSessionId)
        .put("prepared", thread.prepared)
        .put("modelSource", thread.modelSource?.wire ?: JSONObject.NULL)
        .put("modelChannelId", thread.modelChannelId ?: JSONObject.NULL)
        .put("modelChannelName", thread.modelChannelName ?: JSONObject.NULL)
        .put("editContext", thread.editContext)
        .put("archived", thread.archived)
        .put("titleKind", thread.titleKind?.name ?: JSONObject.NULL)
        .put("messages", JSONArray().apply { thread.messages.forEach { put(messageToJson(it)) } })

    fun threadFromJson(json: JSONObject): ChatThread {
        val messages = json.optJSONArray("messages")?.let { array ->
            List(array.length()) { messageFromJson(array.getJSONObject(it)) }
        }.orEmpty()
        return ChatThread(
            id = json.optString("id"),
            projectId = json.optString("projectId"),
            // 旧版本本地编辑/分叉会在标题前加前缀；标题改用 Agent 整理结果后，读取时清掉历史前缀。
            title = json.optString("title", "新对话").removePrefix("编辑 · ").removePrefix("分叉 · ").ifBlank { json.optString("title", "新对话") },
            messages = messages,
            contextTrayVisible = json.optBoolean("contextTrayVisible", messages.isEmpty()),
            createdAt = json.optLong("createdAt"),
            updatedAt = json.optLong("updatedAt"),
            backend = runCatching { AgentBackend.valueOf(json.optString("backend")) }.getOrDefault(AgentBackend.DSH),
            remoteSessionId = json.optNullableString("remoteSessionId"),
            prepared = json.optBoolean("prepared", false),
            modelSource = ModelSource.fromWire(json.optNullableString("modelSource")),
            modelChannelId = json.optNullableString("modelChannelId"),
            modelChannelName = json.optNullableString("modelChannelName"),
            editContext = json.optNullableString("editContext"),
            archived = json.optBoolean("archived", false),
            titleKind = json.optNullableString("titleKind")?.let { name -> TitleKind.entries.find { it.name == name } },
        )
    }

    fun messageToJson(message: ChatMessage): JSONObject = JSONObject()
        .put("id", message.id)
        .put("role", message.role.name)
        .put("content", message.content)
        .put("thinking", message.thinking)
        .put("thinkingDurationMs", message.thinkingDurationMs)
        .put("streaming", message.streaming)
        .put("interrupted", message.interrupted)
        .put("error", message.error ?: JSONObject.NULL)
        .put("modelId", message.modelId)
        .put("createdAt", message.createdAt)
        .put("durationMs", message.durationMs)
        .put("toolCalls", JSONArray().apply { message.toolCalls.forEach { put(toolToJson(it)) } })
        .put("blocks", JSONArray().apply { message.blocks.forEach { block -> blockToJson(block)?.let { put(it) } } })
        .put("safetyGate", message.safetyGate?.let(::gateToJson) ?: JSONObject.NULL)
        .put("questionGate", message.questionGate?.let(::questionGateToJson) ?: JSONObject.NULL)
        .put("imageIds", JSONArray(message.imageIds))
        .put("clientMessageId", message.clientMessageId ?: JSONObject.NULL)
        .put("nativeAnchor", message.nativeAnchor ?: JSONObject.NULL)
        .put("sendState", message.sendState.name)
        .put("inputTokens", message.inputTokens ?: JSONObject.NULL)
        .put("outputTokens", message.outputTokens ?: JSONObject.NULL)

    fun messageFromJson(json: JSONObject): ChatMessage {
        val tools = json.optJSONArray("toolCalls")?.let { array ->
            List(array.length()) { toolFromJson(array.getJSONObject(it)) }
        }.orEmpty()
        val gate = json.optJSONObject("safetyGate")?.let(::gateFromJson)
        val questionGate = json.optJSONObject("questionGate")?.let(::questionGateFromJson)
        val storedBlocks = if (json.has("blocks")) {
            json.optJSONArray("blocks")?.let { array ->
                List(array.length()) { index -> blockFromJson(array.optJSONObject(index) ?: JSONObject()) }
                    .filterNotNull()
            }.orEmpty()
        } else null
        val loadedState = runCatching { SendState.valueOf(json.optString("sendState")) }.getOrDefault(SendState.SENT)
        val sendState = when {
            json.optString("role") != MessageRole.USER.name -> SendState.SENT
            loadedState == SendState.SENDING || loadedState == SendState.ACCEPTED -> SendState.UNKNOWN
            else -> loadedState
        }
        val base = ChatMessage(
            id = json.optString("id"),
            role = runCatching { MessageRole.valueOf(json.optString("role")) }.getOrDefault(MessageRole.ASSISTANT),
            content = json.optString("content"),
            thinking = json.optString("thinking"),
            thinkingDurationMs = json.optLong("thinkingDurationMs"),
            streaming = false,
            interrupted = json.optBoolean("interrupted"),
            toolCalls = tools,
            blocks = storedBlocks.orEmpty(),
            safetyGate = gate,
            questionGate = questionGate,
            error = json.optNullableString("error"),
            modelId = json.optString("modelId"),
            createdAt = json.optLong("createdAt"),
            durationMs = json.optLong("durationMs"),
            imageIds = json.optJSONArray("imageIds")?.let { ids -> List(ids.length()) { ids.optString(it) }.filter { it.isNotBlank() } }.orEmpty(),
            clientMessageId = json.optNullableString("clientMessageId"),
            nativeAnchor = json.optNullableString("nativeAnchor"),
            sendState = sendState,
            inputTokens = if (json.has("inputTokens") && !json.isNull("inputTokens")) json.optLong("inputTokens") else null,
            outputTokens = if (json.has("outputTokens") && !json.isNull("outputTokens")) json.optLong("outputTokens") else null,
        )
        // blocks 缺失表示旧记录；显式空数组表示只有工具块之外没有内容的新记录，不能再补旧字段。
        return if (storedBlocks == null) base.copy(blocks = legacyMessageBlocks(base)) else base
    }

    private fun blockToJson(block: MessageContentBlock): JSONObject? = when (block) {
        is ReasoningBlock -> JSONObject()
            .put("type", "reasoning").put("id", block.id).put("text", block.text)
            .put("durationMs", block.durationMs).put("startedAtMs", block.startedAtMs).put("running", block.running)
        is TextBlock -> JSONObject().put("type", "text").put("id", block.id).put("text", block.text)
        is ToolCallBlock -> JSONObject().put("type", "tool").put("id", block.id).put("tool", toolToJson(block.tool))
        else -> null
    }

    private fun blockFromJson(json: JSONObject): MessageContentBlock? = when (json.optString("type")) {
        "reasoning" -> ReasoningBlock(
            id = json.optString("id"), text = json.optString("text"), durationMs = json.optLong("durationMs"),
            running = false, startedAtMs = json.optLong("startedAtMs"),
        )
        "text" -> TextBlock(json.optString("id"), json.optString("text"))
        "tool" -> json.optJSONObject("tool")?.let { ToolCallBlock(json.optString("id"), toolFromJson(it)) }
        else -> null
    }

    fun toolToJson(tool: ToolCallState) = JSONObject()
        .put("id", tool.id)
        .put("name", tool.name)
        .put("argumentsJson", tool.argumentsJson)
        .put("status", tool.status.name)
        .put("summary", tool.summary)
        .put("result", tool.result)
        .put("resultTruncated", tool.resultTruncated)
        .put("imageIds", JSONArray(tool.imageIds))
        .put("targetPath", tool.targetPath)
        .put("generationMs", tool.generationMs)
        .put("durationMs", tool.durationMs)
        .put("startedAtMs", tool.startedAtMs)
        .put("endedAtMs", tool.endedAtMs)
        .put("diff", tool.diff?.let(::diffToJson) ?: JSONObject.NULL)

    fun toolFromJson(json: JSONObject) = ToolCallState(
        id = json.optString("id"),
        name = json.optString("name"),
        argumentsJson = json.optString("argumentsJson"),
        status = runCatching { ToolCallStatus.valueOf(json.optString("status")) }.getOrDefault(ToolCallStatus.FAILED),
        summary = json.optString("summary"),
        result = json.optString("result"),
        generationMs = json.optLong("generationMs"),
        resultTruncated = json.optBoolean("resultTruncated", false),
        imageIds = json.optJSONArray("imageIds")?.let { ids ->
            List(ids.length()) { ids.optString(it) }.filter(String::isNotBlank)
        }.orEmpty(),
        diff = json.optJSONObject("diff")?.let(::diffFromJson),
        targetPath = json.optNullableString("targetPath"),
        durationMs = json.optLong("durationMs"),
        startedAtMs = json.optLong("startedAtMs"),
        endedAtMs = json.optLong("endedAtMs"),
    )

    private fun gateToJson(gate: SafetyGateState) = JSONObject()
        .put("id", gate.id).put("toolCallId", gate.toolCallId).put("toolName", gate.toolName)
        .put("targetPath", gate.targetPath).put("reason", gate.reason).put("status", gate.status.name)
        .put("diff", gate.diff?.let(::diffToJson) ?: JSONObject.NULL)

    private fun questionGateToJson(gate: QuestionGateState) = JSONObject()
        .put("eventId", gate.eventId).put("sessionId", gate.sessionId).put("question", gate.question)
        .put("detail", gate.detail)
        .put("options", JSONArray().apply { gate.options.forEach { put(JSONObject().put("label", it.label).put("description", it.description)) } })
        .put("status", gate.status.name).put("selected", JSONArray(gate.selected))

    private fun questionGateFromJson(json: JSONObject): QuestionGateState {
        val options = json.optJSONArray("options")?.let { array ->
            List(array.length()) { index ->
                val item = array.optJSONObject(index) ?: JSONObject()
                QuestionOptionState(item.optString("label"), item.optNullableString("description"))
            }
        }.orEmpty()
        val selected = json.optJSONArray("selected")?.let { array ->
            List(array.length()) { array.optString(it) }.filter { it.isNotEmpty() }
        }.orEmpty()
        return QuestionGateState(
            eventId = json.optString("eventId"), sessionId = json.optString("sessionId"),
            question = json.optString("question"), detail = json.optNullableString("detail"),
            options = options, status = runCatching { GateStatus.valueOf(json.optString("status")) }.getOrDefault(GateStatus.PENDING),
            selected = selected,
        )
    }

    private fun gateFromJson(json: JSONObject) = SafetyGateState(
        id = json.optString("id"), toolCallId = json.optString("toolCallId"), toolName = json.optString("toolName"),
        targetPath = json.optString("targetPath"), reason = json.optString("reason"),
        diff = json.optJSONObject("diff")?.let(::diffFromJson),
        status = runCatching { GateStatus.valueOf(json.optString("status")) }.getOrDefault(GateStatus.DENIED),
    )

    private fun diffToJson(diff: FileDiff) = JSONObject()
        .put("path", diff.path).put("added", diff.added).put("deleted", diff.deleted).put("isBinary", diff.isBinary)
        .put("lines", JSONArray().apply {
            diff.lines.forEach { line ->
                put(JSONObject().put("type", line.type.name)
                    .put("old", line.oldLine ?: JSONObject.NULL)
                    .put("new", line.newLine ?: JSONObject.NULL)
                    .put("text", line.text))
            }
        })

    private fun diffFromJson(json: JSONObject): FileDiff {
        val lines = json.optJSONArray("lines")?.let { array ->
            List(array.length()) { index ->
                val item = array.getJSONObject(index)
                DiffLine(
                    type = runCatching { DiffLineType.valueOf(item.optString("type")) }.getOrDefault(DiffLineType.CONTEXT),
                    oldLine = if (item.isNull("old")) null else item.optInt("old"),
                    newLine = if (item.isNull("new")) null else item.optInt("new"),
                    text = item.optString("text"),
                )
            }
        }.orEmpty()
        return FileDiff(json.optString("path"), lines, json.optInt("added"), json.optInt("deleted"), json.optBoolean("isBinary"))
    }

    /** Android 的 org.json 对 JSONObject.NULL 调 optString 会返回字面量 "null"，这里统一判空并清洗旧误存值。 */
    private fun JSONObject.optNullableString(key: String): String? {
        if (!has(key) || isNull(key)) return null
        val value = optString(key).trim()
        return value.takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
    }
}
