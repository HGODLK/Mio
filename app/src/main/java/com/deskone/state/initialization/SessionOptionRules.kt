package com.deskone.state.initialization

import com.deskone.state.ApprovalPreference
import com.deskone.dsh.AgentOption

/** 初始化与模型切换共用的纯校验规则：模型确定后再校验权限与推理，避免把不支持的档位发往后端。 */
object SessionOptionRules {
    fun runtimeTimeout(firstRun: Boolean): Long =
        if (firstRun) InitializationTimeouts.RUNTIME_FIRST_UNPACK_MS else InitializationTimeouts.RUNTIME_START_MS

    fun permissionSupported(mode: String?, modes: List<AgentOption>): Boolean {
        if (mode.isNullOrBlank()) return false
        return modes.isEmpty() || modes.any { it.id == mode }
    }

    fun reasoningSupported(effort: String?, levels: List<AgentOption>): Boolean {
        if (effort.isNullOrBlank()) return false
        return levels.any { it.id == effort }
    }

    /**
     * 某模型下可恢复的推理等级：保存值必须真实出现在当前模型能力里；
     * 否则返回 null，由平台当前档位兜底，绝不发送 xhigh 之类不受支持的参数。
     */
    fun restorableEffort(saved: String?, levels: List<AgentOption>): String? =
        saved?.takeIf { reasoningSupported(it, levels) }

    /** 只统计真实能力里存在的模型；用于判断保存的模型是否还能恢复。 */
    fun restorableModel(saved: String?, options: List<AgentOption>): String? =
        saved?.takeIf { id -> id.isNotBlank() && options.any { it.id == id } }

    /**
     * 某后端当前能力下可恢复的权限模式：保存值必须真实出现在平台可选列表里；
     * 否则返回 null，由平台当前默认模式兜底，绝不把不支持的旧模式下发。
     */
    fun restorableMode(saved: String?, modes: List<AgentOption>): String? =
        ApprovalPreference.restorable(saved, modes)
}
