package com.deskone.ui.settings

import com.deskone.state.ProviderDraft

/** 仅保存在进程内存里的服务商编辑草稿，切换设置分区后回来仍可继续；不落盘、不进日志。 */
internal object ProviderEditorMemory {
    data class Saved(val draft: ProviderDraft, val expandedModel: Int?)
    private var activeKey: String? = null
    private var saved: Saved? = null

    private fun key(initial: ProviderDraft): String = initial.id ?: "new:${initial.replaceId.orEmpty()}"

    fun get(initial: ProviderDraft): Saved? = if (activeKey == key(initial)) saved else null
    fun put(initial: ProviderDraft, draft: ProviderDraft, expanded: Int?) {
        activeKey = key(initial)
        saved = Saved(draft, expanded)
    }

    fun clear(initial: ProviderDraft) {
        if (activeKey == key(initial)) {
            activeKey = null
            saved = null
        }
    }

    /** 返回需要恢复的编辑目标：空字符串代表新建服务商，其余为服务商 ID。 */
    fun restoreTarget(): String? = activeKey
}
