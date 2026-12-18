package com.deskone.core.storage

import android.content.Context
import com.deskone.core.model.AgentBackend
import com.deskone.core.model.ChatMessage
import com.deskone.core.model.QuestionGateState
import com.deskone.core.model.QuestionOptionState
import com.deskone.core.model.ChatThread
import com.deskone.core.model.DiffLine
import com.deskone.core.model.DiffLineType
import com.deskone.core.model.FileDiff
import com.deskone.core.model.GateStatus
import com.deskone.core.model.MessageRole
import com.deskone.core.model.SafetyGateState
import com.deskone.core.model.ToolCallState
import com.deskone.core.model.ToolCallStatus
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** 会话持久化：仅保存本地文本历史，不保存 API Key。 */
class ConversationStore(context: Context) {
    private val file = File(context.filesDir, "state/threads.json")

    fun load(): List<ChatThread> {
        if (!file.isFile) return emptyList()
        return runCatching {
            val array = JSONArray(file.readText())
            List(array.length()) { index -> threadFromJson(array.getJSONObject(index)) }
        }.getOrDefault(emptyList())
    }

    fun save(threads: List<ChatThread>) {
        file.parentFile?.mkdirs()
        val array = JSONArray()
        threads.takeLast(80).forEach { array.put(threadToJson(it)) }
        val temp = File(file.parentFile, "${file.name}.tmp")
        temp.writeText(array.toString())
        if (!temp.renameTo(file)) {
            file.writeText(array.toString())
            temp.delete()
        }
    }

    private fun threadToJson(thread: ChatThread) = JSONObject()
        .put("id", thread.id)
        .put("projectId", thread.projectId)
        .put("title", thread.title)
        .put("contextTrayVisible", thread.contextTrayVisible)
        .put("createdAt", thread.createdAt)
        .put("updatedAt", thread.updatedAt)
        .put("backend", thread.backend.name)
        .put("remoteSessionId", thread.remoteSessionId)
        .put("archived", thread.archived)
        .put("messages", JSONArray().apply { thread.messages.forEach { put(messageToJson(it)) } })

    private fun threadFromJson(json: JSONObject): ChatThread {
        val messages = json.optJSONArray("messages")?.let { array ->
            List(array.length()) { messageFromJson(array.getJSONObject(it)) }
        }.orEmpty()
        return ChatThread(
            id = json.optString("id"),
            projectId = json.optString("projectId"),
            title = json.optString("title", "新对话"),
            messages = messages,
            contextTrayVisible = json.optBoolean("contextTrayVisible", messages.isEmpty()),
            createdAt = json.optLong("createdAt"),
            updatedAt = json.optLong("updatedAt"),
            backend = runCatching { AgentBackend.valueOf(json.optString("backend")) }.getOrDefault(AgentBackend.DSH),
            remoteSessionId = json.optString("remoteSessionId").ifBlank { null },
            archived = json.optBoolean("archived", false),
        )
    }

    private fun messageToJson(message: ChatMessage) = JSONObject()
        .put("id", message.id)
        .put("role", message.role.name)
        .put("content", message.content)
        .put("thinking", message.thinking)
        .put("thinkingDurationMs", message.thinkingDurationMs)
        .put("streaming", message.streaming)
        .put("error", message.error)
        .put("modelId", message.modelId)
        .put("createdAt", message.createdAt)
        .put("durationMs", message.durationMs)
        .put("toolCalls", JSONArray().apply { message.toolCalls.forEach { put(toolToJson(it)) } })
        .put("safetyGate", message.safetyGate?.let(::gateToJson) ?: JSONObject.NULL)
        .put("questionGate", message.questionGate?.let(::questionGateToJson) ?: JSONObject.NULL)

    private fun messageFromJson(json: JSONObject): ChatMessage {
        val tools = json.optJSONArray("toolCalls")?.let { array ->
            List(array.length()) { toolFromJson(array.getJSONObject(it)) }
        }.orEmpty()
        val gate = json.optJSONObject("safetyGate")?.let(::gateFromJson)
        val questionGate = json.optJSONObject("questionGate")?.let(::questionGateFromJson)
        return ChatMessage(
            id = json.optString("id"),
            role = runCatching { MessageRole.valueOf(json.optString("role")) }.getOrDefault(MessageRole.ASSISTANT),
            content = json.optString("content"),
            thinking = json.optString("thinking"),
            thinkingDurationMs = json.optLong("thinkingDurationMs"),
            streaming = false,
            toolCalls = tools,
            safetyGate = gate,
            questionGate = questionGate,
            error = json.optString("error").ifBlank { null },
            modelId = json.optString("modelId"),
            createdAt = json.optLong("createdAt"),
            durationMs = json.optLong("durationMs"),
        )
    }

    private fun toolToJson(tool: ToolCallState) = JSONObject()
        .put("id", tool.id)
        .put("name", tool.name)
        .put("argumentsJson", tool.argumentsJson)
        .put("status", tool.status.name)
        .put("summary", tool.summary)
        .put("result", tool.result)
        .put("targetPath", tool.targetPath)
        .put("durationMs", tool.durationMs)
        .put("diff", tool.diff?.let(::diffToJson) ?: JSONObject.NULL)

    private fun toolFromJson(json: JSONObject) = ToolCallState(
        id = json.optString("id"),
        name = json.optString("name"),
        argumentsJson = json.optString("argumentsJson"),
        status = runCatching { ToolCallStatus.valueOf(json.optString("status")) }.getOrDefault(ToolCallStatus.FAILED),
        summary = json.optString("summary"),
        result = json.optString("result"),
        diff = json.optJSONObject("diff")?.let(::diffFromJson),
        targetPath = json.optString("targetPath").ifBlank { null },
        durationMs = json.optLong("durationMs"),
    )

    private fun gateToJson(gate: SafetyGateState) = JSONObject()
        .put("id", gate.id)
        .put("toolCallId", gate.toolCallId)
        .put("toolName", gate.toolName)
        .put("targetPath", gate.targetPath)
        .put("reason", gate.reason)
        .put("status", gate.status.name)
        .put("diff", gate.diff?.let(::diffToJson) ?: JSONObject.NULL)

    private fun questionGateToJson(gate: QuestionGateState) = JSONObject()
        .put("eventId", gate.eventId)
        .put("sessionId", gate.sessionId)
        .put("question", gate.question)
        .put("detail", gate.detail)
        .put("options", JSONArray().apply { gate.options.forEach { put(JSONObject().put("label", it.label).put("description", it.description)) } })
        .put("status", gate.status.name)
        .put("selected", JSONArray(gate.selected))

    private fun questionGateFromJson(json: JSONObject): QuestionGateState {
        val options = json.optJSONArray("options")?.let { array ->
            List(array.length()) { index ->
                val item = array.optJSONObject(index) ?: JSONObject()
                QuestionOptionState(item.optString("label"), item.optString("description").ifBlank { null })
            }
        }.orEmpty()
        val selected = json.optJSONArray("selected")?.let { array ->
            List(array.length()) { array.optString(it) }.filter { it.isNotEmpty() }
        }.orEmpty()
        return QuestionGateState(
            eventId = json.optString("eventId"),
            sessionId = json.optString("sessionId"),
            question = json.optString("question"),
            detail = json.optString("detail").ifBlank { null },
            options = options,
            status = runCatching { GateStatus.valueOf(json.optString("status")) }.getOrDefault(GateStatus.PENDING),
            selected = selected,
        )
    }

    private fun gateFromJson(json: JSONObject) = SafetyGateState(
        id = json.optString("id"),
        toolCallId = json.optString("toolCallId"),
        toolName = json.optString("toolName"),
        targetPath = json.optString("targetPath"),
        reason = json.optString("reason"),
        diff = json.optJSONObject("diff")?.let(::diffFromJson),
        status = runCatching { GateStatus.valueOf(json.optString("status")) }.getOrDefault(GateStatus.DENIED),
    )

    private fun diffToJson(diff: FileDiff) = JSONObject()
        .put("path", diff.path)
        .put("added", diff.added)
        .put("deleted", diff.deleted)
        .put("isBinary", diff.isBinary)
        .put("lines", JSONArray().apply {
            diff.lines.forEach { line ->
                put(JSONObject()
                    .put("type", line.type.name)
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
        return FileDiff(
            path = json.optString("path"),
            lines = lines,
            added = json.optInt("added"),
            deleted = json.optInt("deleted"),
            isBinary = json.optBoolean("isBinary"),
        )
    }
}