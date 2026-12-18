package com.deskone.state

import android.os.SystemClock
import com.deskone.core.model.ChatMessage
import com.deskone.core.model.GateStatus
import com.deskone.core.model.MessageRole
import com.deskone.core.model.SafetyGateState
import com.deskone.core.model.ToolCallState
import com.deskone.core.model.ToolCallStatus
import com.deskone.data.channel.ChannelRepository
import com.deskone.data.network.ConversationItem
import com.deskone.data.network.LlmStreamResult
import com.deskone.data.network.ModelGateway
import com.deskone.data.network.Redactor
import com.deskone.data.network.StreamSink
import com.deskone.data.tools.LocalToolExecutor
import com.deskone.core.storage.AppPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.UUID

/** 流式对话主流程：思考链、正文、真实工具调用、SafetyGate 审批与工作区刷新。 */
class ChatCoordinator(
    private val scope: CoroutineScope,
    private val threads: ThreadRepository,
    private val channels: ChannelRepository,
    private val preferences: AppPreferences,
    private val gateway: ModelGateway,
    private val toolExecutor: LocalToolExecutor,
    private val workspaceController: WorkspaceController,
) {
    private val _activeThreadId = MutableStateFlow<String?>(null)
    val activeThreadId: StateFlow<String?> = _activeThreadId.asStateFlow()
    private var activeJob: Job? = null
    private val pendingGates = mutableMapOf<String, CompletableDeferred<Boolean>>()

    fun send(threadId: String, rawText: String) {
        val text = rawText.trim()
        if (text.isEmpty() || _activeThreadId.value != null) return
        val thread = threads.thread(threadId) ?: return
        val project = threads.project(thread.projectId) ?: return
        val profile = channels.selectedProfile()
        val apiKey = channels.apiKey(profile.id)
        val effort = channels.effortFor(profile.id)
        val history = buildHistory(thread.messages, text)

        val userMessage = ChatMessage(
            id = UUID.randomUUID().toString(),
            role = MessageRole.USER,
            content = text,
        )
        val assistantId = UUID.randomUUID().toString()
        val assistant = ChatMessage(
            id = assistantId,
            role = MessageRole.ASSISTANT,
            streaming = true,
            modelId = profile.modelId,
        )
        threads.updateThread(threadId) {
            it.copy(
                title = if (it.title == "新对话" || it.title.isBlank()) deriveTitle(text) else it.title,
                contextTrayVisible = false,
                messages = it.messages + userMessage + assistant,
                updatedAt = System.currentTimeMillis(),
            )
        }
        _activeThreadId.value = threadId

        activeJob = scope.launch {
            try {
                val items = history.toMutableList()
                var completed = false
                for (round in 0 until MAX_TOOL_ROUNDS) {
                    var iterationTextStarted = false
                    var thinkingStarted = 0L
                    val sink = StreamSink(
                        onThinking = { delta ->
                            val now = SystemClock.elapsedRealtime()
                            if (thinkingStarted == 0L) thinkingStarted = now
                            updateAssistant(threadId, assistantId) { message ->
                                val prefix = if (message.thinking.isNotEmpty() && !message.thinking.endsWith("\n") && message.thinkingRunning.not()) "\n" else ""
                                message.copy(
                                    thinking = message.thinking + prefix + delta,
                                    thinkingRunning = true,
                                    thinkingDurationMs = now - thinkingStarted,
                                    streaming = true,
                                )
                            }
                        },
                        onText = { delta ->
                            updateAssistant(threadId, assistantId) { message ->
                                val separator = if (!iterationTextStarted && message.content.isNotBlank()) "\n\n" else ""
                                iterationTextStarted = true
                                message.copy(
                                    content = message.content + separator + delta,
                                    thinkingRunning = false,
                                    streaming = true,
                                )
                            }
                        },
                    )
                    val result = gateway.stream(
                        profile = profile,
                        apiKey = apiKey,
                        systemPrompt = systemPrompt(project.id, project.name),
                        items = items.toList(),
                        effort = effort,
                        tools = toolExecutor.definitions(),
                        sink = sink,
                    )
                    val finishedAt = SystemClock.elapsedRealtime()
                    updateAssistant(threadId, assistantId) { message ->
                        message.copy(
                            thinkingRunning = false,
                            thinkingDurationMs = if (thinkingStarted > 0L) finishedAt - thinkingStarted else message.thinkingDurationMs,
                        )
                    }
                    if (result.toolCalls.isEmpty()) {
                        completed = true
                        break
                    }
                    items += ConversationItem.Assistant(result.text, result.toolCalls)
                    val executedAll = handleToolCalls(threadId, assistantId, project.id, result, items)
                    if (!executedAll && round == MAX_TOOL_ROUNDS - 1) break
                }
                updateAssistant(threadId, assistantId, persistNow = true) { message ->
                    message.copy(streaming = false, thinkingRunning = false, durationMs = elapsedSince(message.createdAt))
                }
                if (!completed && _activeThreadId.value == threadId) {
                    // 正常工具循环最多 5 轮，未拿到最终正文时保留已渲染内容，不伪造回复。
                }
                threads.flushPersist()
            } catch (cancelled: CancellationException) {
                markStopped(threadId, assistantId)
                throw cancelled
            } catch (error: Throwable) {
                updateAssistant(threadId, assistantId, persistNow = true) { message ->
                    message.copy(
                        streaming = false,
                        thinkingRunning = false,
                        durationMs = elapsedSince(message.createdAt),
                        safetyGate = message.safetyGate?.let { gate ->
                            if (gate.status == GateStatus.PENDING) gate.copy(status = GateStatus.DENIED) else gate
                        },
                        toolCalls = message.toolCalls.map { tool ->
                            if (tool.status == ToolCallStatus.WAITING_APPROVAL || tool.status == ToolCallStatus.RUNNING) {
                                tool.copy(status = ToolCallStatus.FAILED, summary = "请求中断")
                            } else tool
                        },
                        error = Redactor.message(error.message).ifBlank { "请求失败" },
                    )
                }
                threads.flushPersist()
            } finally {
                if (_activeThreadId.value == threadId) _activeThreadId.value = null
                activeJob = null
            }
        }
    }

    fun stop() {
        val job = activeJob
        activeJob = null
        job?.cancel()
        pendingGates.values.forEach { it.complete(false) }
        pendingGates.clear()
    }

    fun approveGate(gateId: String) {
        pendingGates.remove(gateId)?.complete(true)
    }

    fun denyGate(gateId: String) {
        pendingGates.remove(gateId)?.complete(false)
    }

    private suspend fun handleToolCalls(
        threadId: String,
        assistantId: String,
        projectId: String,
        result: LlmStreamResult,
        items: MutableList<ConversationItem>,
    ): Boolean {
        val project = threads.project(projectId) ?: return false
        for (call in result.toolCalls) {
            val prepared = toolExecutor.prepare(call, project)
            val initial = ToolCallState(
                id = call.id,
                name = call.name,
                argumentsJson = call.argumentsJson,
                status = ToolCallStatus.RUNNING,
                summary = prepared.reason,
                targetPath = prepared.targetPath,
            )
            updateAssistant(threadId, assistantId) { message ->
                message.copy(toolCalls = message.toolCalls + initial)
            }

            var approved = true
            if (prepared.requiresApproval && preferences.safetyGateEnabled) {
                val gateId = UUID.randomUUID().toString()
                val gate = SafetyGateState(
                    id = gateId,
                    toolCallId = call.id,
                    toolName = call.name,
                    targetPath = prepared.targetPath.orEmpty(),
                    reason = prepared.reason,
                    diff = prepared.diff,
                    status = GateStatus.PENDING,
                )
                val waiter = CompletableDeferred<Boolean>()
                pendingGates[gateId] = waiter
                updateAssistant(threadId, assistantId) { message ->
                    message.copy(
                        safetyGate = gate,
                        toolCalls = message.toolCalls.map { if (it.id == call.id) it.copy(status = ToolCallStatus.WAITING_APPROVAL) else it },
                    )
                }
                approved = waiter.await()
                pendingGates.remove(gateId)
                updateAssistant(threadId, assistantId) { message ->
                    message.copy(
                        safetyGate = gate.copy(status = if (approved) GateStatus.APPROVED else GateStatus.DENIED),
                        toolCalls = message.toolCalls.map {
                            if (it.id == call.id) it.copy(status = if (approved) ToolCallStatus.RUNNING else ToolCallStatus.DENIED, summary = if (approved) "已批准，正在执行" else "用户拒绝执行") else it
                        },
                    )
                }
            }

            if (!approved) {
                items += ConversationItem.ToolResult(call.id, call.name, "用户拒绝执行该工具调用，请尊重决定并说明未写入。", isError = true)
                continue
            }

            val executeStarted = SystemClock.elapsedRealtime()
            val executed = toolExecutor.execute(prepared, project)
            val executeMs = SystemClock.elapsedRealtime() - executeStarted
            updateAssistant(threadId, assistantId) { message ->
                message.copy(toolCalls = message.toolCalls.map { tool ->
                    if (tool.id == call.id) tool.copy(
                        status = if (executed.isError) ToolCallStatus.FAILED else ToolCallStatus.SUCCESS,
                        summary = executed.content.lineSequence().firstOrNull()?.take(120).orEmpty(),
                        result = executed.content,
                        diff = prepared.diff,
                        targetPath = prepared.targetPath,
                        durationMs = executeMs,
                    ) else tool
                })
            }
            if (executed.wrotePath != null) {
                workspaceController.refreshAfterExternalChange(project.id, executed.wrotePath)
            }
            items += ConversationItem.ToolResult(call.id, call.name, executed.content, executed.isError)
        }
        return true
    }

    private fun buildHistory(messages: List<ChatMessage>, newText: String): List<ConversationItem> {
        val result = mutableListOf<ConversationItem>()
        messages.takeLast(20).forEach { message ->
            when (message.role) {
                MessageRole.USER -> if (message.content.isNotBlank()) result += ConversationItem.User(message.content)
                MessageRole.ASSISTANT -> if (message.content.isNotBlank() && message.error == null) result += ConversationItem.Assistant(message.content)
            }
        }
        result += ConversationItem.User(newText)
        return result
    }

    private fun updateAssistant(
        threadId: String,
        messageId: String,
        persistNow: Boolean = false,
        transform: (ChatMessage) -> ChatMessage,
    ) = threads.updateMessage(threadId, messageId, persistNow, transform)

    private fun markStopped(threadId: String, assistantId: String) {
        updateAssistant(threadId, assistantId, persistNow = true) { message ->
            message.copy(
                streaming = false,
                thinkingRunning = false,
                durationMs = elapsedSince(message.createdAt),
                safetyGate = message.safetyGate?.let { if (it.status == GateStatus.PENDING) it.copy(status = GateStatus.DENIED) else it },
                toolCalls = message.toolCalls.map { tool ->
                    if (tool.status == ToolCallStatus.WAITING_APPROVAL || tool.status == ToolCallStatus.RUNNING) {
                        tool.copy(status = ToolCallStatus.DENIED, summary = "已停止")
                    } else tool
                },
            )
        }
    }

    private fun elapsedSince(createdAt: Long): Long =
        if (createdAt > 0L) (System.currentTimeMillis() - createdAt).coerceAtLeast(0L) else 0L

    private fun deriveTitle(text: String): String = text.replace(Regex("\\s+"), " ").trim().take(24).ifBlank { "新对话" }

    private fun systemPrompt(projectId: String, projectName: String): String = """
        你是 DeskOne 原生 Android 平板工作台中的编程助手，请使用简体中文回答。
        当前工作区项目：$projectName（$projectId）。你可以调用 list_files、read_file、write_file 操作工作区。
        写入文件前，宿主会弹出 SafetyGate 供用户确认；被拒绝时不要重复写入，须说明操作未执行。
        回答应简洁、准确、可执行，不要虚构工具结果。
    """.trimIndent()

    private companion object {
        const val MAX_TOOL_ROUNDS = 5
    }
}