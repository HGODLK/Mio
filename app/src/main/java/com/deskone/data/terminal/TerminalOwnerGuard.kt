package com.deskone.data.terminal

/**
 * 工作区输入隔离规则（纯函数）：只有当前选中的工作区、当前代际的存活会话能接收输入/尺寸变更。
 * 旧视图、旧代际会话或后台工作区的残留事件一律丢弃，避免键盘输入串到别的工作区。
 */
object TerminalOwnerGuard {
    fun accepts(
        selectedOwner: String?,
        sessionOwner: String?,
        currentGeneration: Long,
        eventGeneration: Long,
        running: Boolean,
    ): Boolean {
        if (selectedOwner.isNullOrEmpty() || sessionOwner.isNullOrEmpty()) return false
        if (selectedOwner != sessionOwner) return false
        if (eventGeneration <= 0L || eventGeneration != currentGeneration) return false
        return running
    }
}
