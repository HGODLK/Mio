package com.deskone.state

import com.deskone.core.model.AgentBackend
import com.deskone.core.model.ChatThread

/**
 * 切换对话 / 主机重连后是否应自动 attach 正式会话并取回真实 capability。
 * 纯规则便于单测：只有初始化完成、主机已连接、选中的是非草稿正式会话，且本进程尚未同时持有
 * runtime 与 capabilities 时才触发；正在准备或模型切换中的线程不重复触发。
 */
internal object ThreadOpenRules {
    fun shouldAutoLoad(
        thread: ChatThread?,
        ready: Boolean,
        hostConnected: Boolean,
        hasRuntime: Boolean,
        hasCapabilities: Boolean,
        preparing: Boolean,
        switching: Boolean,
    ): Boolean {
        if (!ready || !hostConnected || thread == null) return false
        if (thread.isDraft || thread.backend == AgentBackend.NONE) return false
        if (hasRuntime && hasCapabilities) return false
        return !preparing && !switching
    }
}
