package com.deskone.data.workspace

enum class SafSyncAction { NONE, PULL, PUSH, PUSH_BLOCKED_READ_ONLY, DELETE_WORK, UPDATE_BASE, CONFLICT }

/**
 * SAF 双向同步的纯决策表。只描述单个文件下一步动作，不执行任何 IO：
 * 基线未知且两边不同必须冲突；源目录删除只允许删除未改动的工作副本；只读源目录绝不写回。
 */
object SafSyncDecision {
    fun decide(
        sourceExists: Boolean,
        workExists: Boolean,
        sourceHash: String?,
        workHash: String?,
        baseHash: String?,
        readOnly: Boolean = false,
    ): SafSyncAction = when {
        !sourceExists && !workExists -> SafSyncAction.NONE
        !sourceExists && workExists -> when {
            baseHash == null -> if (readOnly) SafSyncAction.PUSH_BLOCKED_READ_ONLY else SafSyncAction.PUSH
            workHash == baseHash -> SafSyncAction.DELETE_WORK
            else -> SafSyncAction.CONFLICT
        }
        sourceExists && !workExists -> if (baseHash == null) SafSyncAction.PULL else SafSyncAction.CONFLICT
        sourceHash == workHash -> SafSyncAction.UPDATE_BASE
        baseHash == null -> SafSyncAction.CONFLICT
        workHash == baseHash -> SafSyncAction.PULL
        sourceHash == baseHash -> if (readOnly) SafSyncAction.PUSH_BLOCKED_READ_ONLY else SafSyncAction.PUSH
        else -> SafSyncAction.CONFLICT
    }
}
