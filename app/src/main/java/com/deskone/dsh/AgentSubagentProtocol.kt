package com.deskone.dsh

import org.json.JSONArray
import org.json.JSONObject

/*
 * 子代理协议模型：只对应 agent-host 既有通道操作，不改协议。
 * - subagent-stop：停止一个子代理，能力标志 subagents。
 * - subagent-history：按页读取子代理自己的对话记录，能力标志 subagentHistory。
 */

/** subagent-history 的分页窗口；向前翻页时把上一页的 skippedFromStart / sourceCursor 原样带回。 */
data class AgentSubagentWindow(
    /** 想要的条数（正整数）。 */
    val count: Int,
    /** 上一页返回的 skippedFromStart。 */
    val skipFromStart: Int,
    /** Codex 的上一页 sourceCursor；没有时不发送。 */
    val sourceCursor: String? = null,
) {
    fun toJson(): JSONObject = JSONObject().put("count", count).put("skipFromStart", skipFromStart).apply {
        if (!sourceCursor.isNullOrBlank()) put("sourceCursor", sourceCursor)
    }
}

/** subagent-history 的一页结果；events 与实时子代理事件同一口径（带 parentCallId）。 */
data class AgentSubagentHistoryPage(
    val events: List<JSONObject>,
    val parentAgentId: String?,
    val uuids: List<String>,
    val hasOlder: Boolean,
    val skippedFromStart: Int,
    val sourceCursor: String?,
) {
    companion object {
        fun fromJson(json: JSONObject): AgentSubagentHistoryPage = AgentSubagentHistoryPage(
            events = (json.optJSONArray("events") ?: JSONArray()).objects(),
            parentAgentId = json.str("parentAgentId"),
            uuids = json.strList("uuids"),
            hasOlder = json.optBoolean("hasOlder", false),
            skippedFromStart = if (json.has("skippedFromStart") && !json.isNull("skippedFromStart")) {
                json.optInt("skippedFromStart", 0).coerceAtLeast(0)
            } else {
                0
            },
            sourceCursor = json.str("sourceCursor"),
        )
    }
}