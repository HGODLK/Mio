package com.deskone.state

import com.deskone.core.model.ChatMessage
import com.deskone.core.model.MessageRole
import com.deskone.core.model.TextBlock
import com.deskone.dsh.AgentOption
import org.json.JSONObject

/** 旧版 Claude Code 后端在新建会话时写入聊天的过时提示原文（中/英）。 */
private val LEGACY_BYPASS_NOTICES = listOf(
    "上次的「跳过权限」不会带到新会话，本会话照常审批；可用 /permission 重新开启",
    "Bypass permissions from the last session is not carried into a new one; approvals are on. Turn it back on with /permission",
)

/** 新草稿恢复权限模式的计划；保存值仍被当前后端支持才下发。 */
internal data class ModeRestorePlan(
    /** 上次确认并保存的原始值（已规范化），没有则为 null。 */
    val saved: String?,
    /** 需要下发给后端的模式；null 表示无需调用 setMode（没有保存值、已生效或不再支持）。 */
    val target: String?,
    /** 保存过但当前后端不再提供该模式：本次回退平台默认，且不把默认值写成新的偏好。 */
    val unsupported: Boolean,
)

/**
 * 审批/权限偏好纯逻辑：校验、恢复计划、确认规则，不依赖 Android。
 *
 * 语义约定：
 * - 偏好只记录“用户最后确认的实际模式”：界面选择经后端确认，或后端原生切换（如 /permission）。
 * - 主机代确认（synthetic bypass）不是平台模式，不进入偏好。
 * - 新会话只恢复当前后端仍支持的值；不支持时回退平台默认，但不覆盖用户上次的选择。
 * - 旧会话自己的模式不变：恢复只发生在草稿/新会话准备阶段。
 */
internal object ApprovalPreference {
    /** 去掉空白；空串视为未设置。 */
    fun normalize(mode: String?): String? = mode?.trim()?.takeIf { it.isNotEmpty() }

    /** 该模式是否出现在后端当前真实报告的可选列表里。空列表代表后端不支持模式切换。 */
    fun supported(mode: String?, modes: List<AgentOption>): Boolean {
        val value = normalize(mode) ?: return false
        return modes.any { it.id == value }
    }

    /** 仅当后端仍提供该模式时才可恢复；否则返回 null，由平台当前默认兜底。 */
    fun restorable(saved: String?, modes: List<AgentOption>): String? =
        normalize(saved)?.takeIf { id -> modes.any { it.id == id } }

    /** 依据保存值、后端当前模式和真实可选列表生成恢复计划。 */
    fun plan(saved: String?, current: String?, modes: List<AgentOption>): ModeRestorePlan {
        val wanted = normalize(saved)
        val usable = restorable(wanted, modes)
        return when {
            wanted == null -> ModeRestorePlan(saved = null, target = null, unsupported = false)
            usable == null -> ModeRestorePlan(saved = wanted, target = null, unsupported = true)
            usable == normalize(current) -> ModeRestorePlan(saved = wanted, target = null, unsupported = false)
            else -> ModeRestorePlan(saved = wanted, target = usable, unsupported = false)
        }
    }

    /**
     * 界面选择（setMode）得到后端确认后应记录的模式。
     * 主机代确认（synthetic）、后端未确认生效、或不属于平台可选列表时返回 null，不写偏好。
     */
    fun confirmedSelection(
        requested: String?,
        actual: String?,
        modes: List<AgentOption>,
        synthetic: Boolean = false,
    ): String? {
        if (synthetic) return null
        val wanted = normalize(requested) ?: return null
        if (normalize(actual) != wanted) return null
        return wanted.takeIf { supported(it, modes) }
    }

    /**
     * 后端原生切换（如 /permission、CLI 自身设置变化）回报的 mode.changed 是否应记入偏好。
     * 忽略主机合成的 mode.changed；只接受当前平台真实提供的模式。
     */
    fun confirmedNativeChange(
        modeId: String?,
        modes: List<AgentOption>,
        synthetic: Boolean = false,
    ): String? {
        if (synthetic) return null
        return restorable(modeId, modes)
    }

    /**
     * 从一批主机事件中取出最后一条非合成的原生权限模式变化（mode.changed）。
     * 只用于实时推送；历史回放里的开场 mode.changed 不代表用户刚做的选择，不在这里记录。
     */
    fun nativeModeChange(events: List<JSONObject>): String? {
        var mode: String? = null
        for (event in events) {
            if (event.optString("type") != "mode.changed") continue
            if (event.optBoolean("synthetic", false)) continue
            val raw = when {
                event.has("modeId") && !event.isNull("modeId") -> event.optString("modeId")
                event.has("mode") && !event.isNull("mode") -> event.optString("mode")
                else -> null
            }
            normalize(raw)?.let { mode = it }
        }
        return mode
    }

    /**
     * 是否是旧版 Claude 后端那条“跳过权限不会带到新会话”的过时 warning 事件。
     * 只精确匹配 notice 的完整原文，不匹配其它 notice、错误或普通助手正文。
     */
    fun isLegacyBypassNoticeEvent(event: JSONObject): Boolean =
        event.optString("type") == "notice" && event.optString("text").trim() in LEGACY_BYPASS_NOTICES

    /**
     * 是否是旧记录里已经落盘的过时提示消息（升级前写入 threads 的本地历史）。
     * 仅匹配纯提示：助手消息、无错误/思考/工具/图片，正文与过时提示原文完全一致；
     * 兼容旧记录按“思考→工具→正文”迁移出的单个同一文本块。
     */
    fun isLegacyBypassNoticeMessage(message: ChatMessage): Boolean {
        if (message.role != MessageRole.ASSISTANT || message.error != null) return false
        if (message.thinking.isNotEmpty() || message.toolCalls.isNotEmpty() || message.imageIds.isNotEmpty()) return false
        val text = message.content.trim()
        if (text !in LEGACY_BYPASS_NOTICES) return false
        if (message.blocks.isEmpty()) return true
        return message.blocks.size == 1 && (message.blocks[0] as? TextBlock)?.text?.trim() == text
    }
}
