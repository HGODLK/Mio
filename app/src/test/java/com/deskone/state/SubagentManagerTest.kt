package com.deskone.state

import com.deskone.core.model.GateStatus
import com.deskone.dsh.AgentSubagentHistoryPage
import com.deskone.dsh.AgentSubagentWindow
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 子代理名册、lane 隔离、授权优先、停止与历史分页的状态机测试。 */
class SubagentManagerTest {
    @Test fun agy委派随工具结果结束且不冒充可控制的远端会话() {
        val manager = SubagentManager()
        val call = event("tool.call").put("name", "agy_subagent").put("callId", "c")
            .put("argsJson", JSONObject().put("task", "整理目录").toString())
        manager.reset("t", listOf(call))
        assertEquals("整理目录", manager.states.value.getValue("t").items.single().description)
        assertFalse(manager.beginStop("t", "agy:c"))
        manager.applyEvents("t", listOf(event("tool.result").put("callId", "c").put("text", "完成")))
        val item = manager.states.value.getValue("t").items.single()
        assertEquals(SubagentStatus.COMPLETED, item.status)
        assertEquals("完成", item.summary)
    }

    private fun event(type: String, time: Long = 1000L) = JSONObject().put("type", type).put("time", time)

    @Test fun 名册来自真实subagent事件并保留用量状态与时间() {
        val manager = SubagentManager()
        manager.reset(
            "t1",
            listOf(
                event("turn.start", 1000L).put("turn", 1),
                event("subagent.start", 2000L).put("agentId", "a1").put("parentCallId", "call-1")
                    .put("description", "调研代码").put("kind", "Explore").put("model", "m1")
                    .put("background", false).put("depth", 1),
                event("subagent.progress", 3000L).put("agentId", "a1").put("summary", "正在读文件").put("lastTool", "Read")
                    .put("usage", JSONObject().put("total", 1200).put("toolUses", 3).put("durationMs", 800)),
                event("subagent.end", 4000L).put("agentId", "a1").put("status", "completed").put("summary", "完成")
                    .put("usage", JSONObject().put("total", 2400).put("toolUses", 5).put("durationMs", 2100)),
            ),
        )
        val item = manager.states.value.getValue("t1").items.single()
        assertEquals("a1", item.agentId)
        assertEquals("call-1", item.laneId)
        assertEquals("调研代码", item.description)
        assertEquals("Explore", item.kind)
        assertEquals("m1", item.model)
        assertEquals(SubagentStatus.COMPLETED, item.status)
        assertEquals("完成", item.summary)
        assertEquals(2400L, item.tokens)
        assertEquals(5, item.toolUses)
        assertEquals(2100L, item.durationMs)
        assertEquals(2000L, item.startedAtMs)
        assertEquals(4000L, item.endedAtMs)
        assertFalse(item.running)
        assertFalse(item.hasPendingAuthorization)
    }

    @Test fun 两次start按parentCallId重定位同一lane且空描述不覆盖任务名() {
        val manager = SubagentManager()
        manager.reset(
            "t1",
            listOf(
                event("turn.start", 1000L).put("turn", 1),
                event("subagent.start", 1100L).put("agentId", "call-1").put("parentCallId", "call-1")
                    .put("description", "任务").put("background", true),
                event("subagent.start", 1200L).put("agentId", "task-9").put("parentCallId", "call-1")
                    .put("description", "").put("background", true),
                event("tool.result", 1300L).put("callId", "call-1").put("isError", false).put("text", "Async agent launched"),
                event("subagent.progress", 1400L).put("agentId", "task-9").put("summary", "进行中"),
                event("subagent.end", 1500L).put("agentId", "task-9").put("status", "cancelled").put("summary", "已停止"),
            ),
        )
        val state = manager.states.value.getValue("t1")
        val item = state.items.single()
        assertEquals("task-9", item.agentId)
        assertEquals("任务", item.description)
        assertEquals(SubagentStatus.CANCELLED, item.status)
        assertEquals("已停止", item.summary)
        assertTrue(manager.needsInitialHistory("t1", "task-9"))
    }

    @Test fun 前台子代理由父工具结果兜底结束且之后进度可恢复运行态() {
        val manager = SubagentManager()
        manager.reset(
            "t1",
            listOf(
                event("subagent.start", 1000L).put("agentId", "a1").put("parentCallId", "c1").put("background", false),
                event("tool.result", 2000L).put("callId", "c1").put("isError", true).put("text", "boom"),
            ),
        )
        assertEquals(SubagentStatus.FAILED, manager.states.value.getValue("t1").items.single().status)
        manager.applyEvents("t1", listOf(event("subagent.progress", 3000L).put("agentId", "a1").put("summary", "仍在运行")))
        val item = manager.states.value.getValue("t1").items.single()
        assertEquals(SubagentStatus.RUNNING, item.status)
        assertEquals("仍在运行", item.summary)
    }

    @Test fun 子代理审批与提问按requestAgentId归到对应子代理并优先排序() {
        val manager = SubagentManager()
        manager.reset(
            "t1",
            listOf(
                event("subagent.start", 1000L).put("agentId", "a1").put("parentCallId", "c1").put("description", "子任务一"),
                event("subagent.start", 1100L).put("agentId", "a2").put("parentCallId", "c2").put("description", "子任务二"),
                event("permission.request", 1200L).put(
                    "request",
                    JSONObject().put("requestId", "p1").put("agentId", "a2").put("callId", "t9")
                        .put("toolName", "Bash").put("input", JSONObject().put("command", "rm -rf build"))
                        .put("description", "要执行命令"),
                ),
                event("question.request", 1300L).put(
                    "request",
                    JSONObject().put("requestId", "q1").put("agentId", "a1").put(
                        "questions",
                        JSONArray().put(
                            JSONObject().put("question", "继续吗？")
                                .put("options", JSONArray().put(JSONObject().put("label", "继续"))),
                        ),
                    ),
                ),
                event("permission.request", 1350L).put(
                    "request",
                    JSONObject().put("requestId", "p-main").put("callId", "c-main").put("toolName", "Bash"),
                ),
            ),
        )
        val state = manager.states.value.getValue("t1")
        val a1 = state.items.first { it.agentId == "a1" }
        val a2 = state.items.first { it.agentId == "a2" }
        assertEquals("q1", a1.pendingQuestions.single().eventId)
        assertEquals("p1", a2.pendingApprovals.single().id)
        assertEquals(GateStatus.PENDING, a2.pendingApprovals.single().status)
        assertTrue(a1.hasPendingAuthorization && a2.hasPendingAuthorization)
        assertEquals("待审批", subagentStatusLabel(a2))
        assertEquals("待回答", subagentStatusLabel(a1))
        // 主代理自己的审批不进入子代理名册。
        assertTrue(state.items.none { item -> item.pendingApprovals.any { it.id == "p-main" } })
        // 授权优先：待授权子代理排在运行中之前（这里两者都待授权，按开始时间排）。
        assertEquals(listOf("a1", "a2"), orderSubagentsForTasks(state.items).map { it.agentId })

        manager.applyEvents("t1", listOf(event("permission.settled", 1400L).put("requestId", "p1").put("outcome", "rejected")))
        assertTrue(manager.states.value.getValue("t1").items.first { it.agentId == "a2" }.pendingApprovals.isEmpty())
    }

    @Test fun 缺失requestAgentId时可按lane内工具callId反查子代理审批() {
        val manager = SubagentManager()
        manager.reset(
            "t1",
            listOf(
                event("subagent.start", 1000L).put("agentId", "a1").put("parentCallId", "c1"),
                event("tool.call", 1100L).put("parentCallId", "c1").put("callId", "lane-tool-1").put("name", "Bash")
                    .put("argsJson", JSONObject().put("command", "ls").toString()),
                event("permission.request", 1200L).put(
                    "request",
                    JSONObject().put("requestId", "p1").put("callId", "lane-tool-1").put("toolName", "Bash"),
                ),
            ),
        )
        val item = manager.states.value.getValue("t1").items.single()
        assertEquals("p1", item.pendingApprovals.single().id)
        assertEquals("a1", item.agentId)
    }

    @Test fun 停止与历史分页的纯状态推进符合协议字段() {
        val manager = SubagentManager()
        manager.reset(
            "t1",
            listOf(
                event("subagent.start", 1000L).put("agentId", "a1").put("parentCallId", "c1").put("description", "子任务"),
            ),
        )
        manager.select("t1", "a1")
        assertTrue(manager.beginStop("t1", "a1"))
        assertFalse(manager.beginStop("t1", "a1"))
        assertTrue("a1" in manager.states.value.getValue("t1").stopping)
        manager.finishStop("t1", "a1", true)
        assertTrue(manager.states.value.getValue("t1").stopping.isEmpty())

        val request = manager.beginHistory("t1", "a1", older = false)!!
        assertNull(request.window)
        assertTrue(manager.states.value.getValue("t1").detail!!.historyLoading)
        manager.applyHistory(
            "t1", "a1", request,
            AgentSubagentHistoryPage(
                events = listOf(
                    event("assistant.message", 2000L).put("parentCallId", "a1").put("attemptId", "sub-1")
                        .put("blocks", JSONArray().put(JSONObject().put("type", "text").put("text", "历史回答"))),
                ),
                parentAgentId = null,
                uuids = listOf("u1"),
                hasOlder = true,
                skippedFromStart = 40,
                sourceCursor = null,
            ),
        )
        val detail = manager.states.value.getValue("t1").detail!!
        assertTrue(detail.historyLoaded)
        assertTrue(detail.historyHasOlder)
        assertTrue(detail.savedMessages.any { it.content.contains("历史回答") })
        val older = manager.beginHistory("t1", "a1", older = true)!!
        assertEquals(AgentSubagentWindow(SUBAGENT_HISTORY_PAGE, 40, null), older.window)
        manager.applyHistory(
            "t1", "a1", older,
            AgentSubagentHistoryPage(
                events = listOf(
                    event("assistant.message", 1500L).put("parentCallId", "a1").put("attemptId", "sub-0")
                        .put("blocks", JSONArray().put(JSONObject().put("type", "text").put("text", "更早回答"))),
                ),
                parentAgentId = null,
                uuids = listOf("u0"),
                hasOlder = false,
                skippedFromStart = 0,
                sourceCursor = null,
            ),
        )
        val merged = manager.states.value.getValue("t1").detail!!
        assertFalse(merged.historyHasOlder)
        assertTrue(merged.savedMessages.any { it.content.contains("更早回答") })
        assertTrue(merged.savedMessages.any { it.content.contains("历史回答") })
    }

    @Test fun agy刷新尾页保留之前加载的历史并替换重叠部分() {
        val manager = SubagentManager()
        val id = "agy:c1"
        manager.reset("t1", listOf(event("subagent.start", 1000L).put("agentId", id).put("parentCallId", "c1")))
        manager.select("t1", id)
        fun page(start: Int) {
            val request = manager.beginHistory("t1", id, false)!!
            val events = (start..start+1).map { i ->
                event("user.message", 2000L + i).put("seq", i * 2 + 1).put("id", "u$i")
                    .put("parentCallId", "c1").put("text", "任务$i")
            }
            manager.applyHistory("t1", id, request, AgentSubagentHistoryPage(events, null, emptyList(), start > 0, start, null))
        }
        page(0)
        page(1)
        val detail = manager.states.value.getValue("t1").detail!!
        assertEquals(3, detail.savedMessages.size)
        assertFalse(detail.historyHasOlder)
    }

    @Test fun 重置窗口不清空已加载的子代理历史且保留选中() {
        val manager = SubagentManager()
        manager.reset("t1", listOf(event("subagent.start", 1000L).put("agentId", "a1").put("parentCallId", "c1").put("description", "子任务")))
        manager.select("t1", "a1")
        val request = manager.beginHistory("t1", "a1", false)!!
        manager.applyHistory(
            "t1", "a1", request,
            AgentSubagentHistoryPage(
                events = listOf(
                    event("assistant.message", 2000L).put("parentCallId", "a1").put("attemptId", "s1")
                        .put("blocks", JSONArray().put(JSONObject().put("type", "text").put("text", "已加载历史"))),
                ),
                parentAgentId = null,
                uuids = emptyList(),
                hasOlder = false,
                skippedFromStart = 0,
                sourceCursor = null,
            ),
        )
        manager.reset("t1", listOf(event("subagent.start", 1000L).put("agentId", "a1").put("parentCallId", "c1").put("description", "子任务")))
        val state = manager.states.value.getValue("t1")
        assertEquals("a1", state.selectedAgentId)
        assertTrue(state.detail!!.historyLoaded)
        assertTrue(state.detail!!.savedMessages.any { it.content.contains("已加载历史") })
    }

    @Test fun 树形顺序与状态标签和格式化() {
        val root = SubagentItem(agentId = "a1", laneId = "c1", description = "子任务一", startedAtMs = 1000L)
        val running = SubagentItem(agentId = "a2", laneId = "c2", description = "子任务二", startedAtMs = 2000L)
        val child = SubagentItem(agentId = "a3", laneId = "c3", parentAgentId = "a2", description = "嵌套任务", startedAtMs = 2500L)
        val tree = orderSubagentsAsTree(listOf(root, running, child))
        assertEquals(listOf("a1", "a2", "a3"), tree.map { it.item.agentId })
        assertEquals(listOf(0, 0, 1), tree.map { it.indent })
        assertEquals("20 秒", formatSubagentDuration(20_400L))
        assertEquals("1 分 5 秒", formatSubagentDuration(65_000L))
        assertEquals("1.2k", formatSubagentTokens(1200L))
        assertNull(formatSubagentTokens(null))
        val finished = SubagentItem(agentId = "a9", laneId = "c9", status = SubagentStatus.COMPLETED, startedAtMs = 1000L, endedAtMs = 3500L)
        assertEquals(2500L, subagentDurationMs(finished, 99_000L))
        assertEquals(4000L, subagentDurationMs(running, 6000L))
    }

    @Test fun 继续派发给已完成子代理时按实际执行信号恢复状态() {
        val manager = SubagentManager()
        fun send(e: JSONObject) = manager.applyEvents("t", listOf(e))
        fun item() = manager.states.value.getValue("t").items.single()
        send(event("subagent.start").put("agentId", "a").put("parentCallId", "c").put("parentAgentId", "main"))
        send(event("tool.result", 1100).put("callId", "c"))
        assertTrue(item().running)
        send(event("subagent.end", 2000).put("agentId", "a").put("status", "completed"))
        send(event("subagent.progress", 2100).put("agentId", "a").put("usage", JSONObject().put("total", 21)))
        send(event("assistant.delta", 1600).put("parentCallId", "c"))
        assertEquals(SubagentStatus.COMPLETED, item().status)
        send(event("subagent.progress", 3000).put("agentId", "a"))
        assertTrue(item().running)
        assertEquals(0L, item().endedAtMs)
        send(event("subagent.end", 4000).put("agentId", "a").put("status", "completed"))
        send(event("tool.call", 5000).put("parentCallId", "c").put("callId", "read").put("name", "read"))
        send(event("subagent.end", 4000).put("agentId", "a").put("status", "completed"))
        assertTrue(item().running)
        assertEquals(1, manager.states.value.getValue("t").runningCount)
    }
}
