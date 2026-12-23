package com.mio.state.permission

import com.mio.dsh.ApprovalRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/** 计划确认、提问等需要用户作出选择的请求，任何策略下都不代答。 */
private val userDecisions = setOf("exitplanmode", "exit_plan_mode", "askuserquestion", "ask_user_question", "request_user_input")

internal fun needsUserDecision(request: ApprovalRequest): Boolean =
    listOf(request.toolName, request.raw.optString("toolName")).any { it.lowercase() in userDecisions }

/** 命中“从不询问”或本会话授权时自动应答工具审批。每个请求最多自动应答一次，失败后留给用户处理。 */
class AutoApproval internal constructor(
    private val permissions: PermissionCenter,
    scope: CoroutineScope,
    private val pending: () -> Map<String, List<ApprovalRequest>>,
    private val workspace: (String) -> String?,
    private val approve: (thread: String, gate: String) -> Unit,
) {
    private val answered = HashMap<String, MutableSet<String>>()

    init {
        // 用户中途改为允许时，已经在等待的请求也立即放行。
        scope.launch { permissions.state.drop(1).collect { pending().keys.forEach(::check) } }
    }

    internal fun check(thread: String) {
        val waiting = pending()[thread].orEmpty()
        val done = answered.getOrPut(thread) { mutableSetOf() }
        done.retainAll(waiting.mapTo(HashSet()) { it.eventId })
        if (waiting.isEmpty()) return
        val subject = PermissionSubject(workspace(thread) ?: return, thread, PermissionKind.AGENT)
        if (!permissions.allows(subject)) return
        for (request in waiting) if (!needsUserDecision(request) && done.add(request.eventId)) approve(thread, request.eventId)
    }

    /** 授权本会话；等待中的请求由策略变化触发放行。 */
    internal fun allowSession(gate: String) {
        val thread = pending().entries.firstOrNull { (_, list) -> list.any { it.eventId == gate } }?.key ?: return
        permissions.grant(PermissionSubject(workspace(thread) ?: return, thread, PermissionKind.AGENT))
        check(thread)
    }

    internal fun offersSession(gate: String): Boolean =
        pending().values.any { list -> list.any { it.eventId == gate && !needsUserDecision(it) } }

    internal fun forget(thread: String) { answered.remove(thread) }
}
