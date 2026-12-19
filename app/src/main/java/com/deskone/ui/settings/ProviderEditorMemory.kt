package com.deskone.ui.settings

import com.deskone.state.ProviderDraft

/** 服务商管理里的页面目标：null 表示“全部服务商”列表，非空表示新增/编辑二级页。 */
internal sealed interface ProviderEditorTarget {
    data object New : ProviderEditorTarget
    data class Edit(val id: String) : ProviderEditorTarget
}

/** 二级页稳定 key：服务商新增/编辑直接作为设置路由的 detail，页面动画与滚动记忆都按它区分。 */
internal const val ProviderDetailNew: String = "provider:new"
internal const val ProviderDetailPrefix: String = "provider:"

internal fun providerDetailKey(target: ProviderEditorTarget): String = when (target) {
    ProviderEditorTarget.New -> ProviderDetailNew
    is ProviderEditorTarget.Edit -> "$ProviderDetailPrefix${target.id}"
}

internal fun providerDetailKeyFor(id: String?): String = providerDetailKey(
    if (id == null) ProviderEditorTarget.New else ProviderEditorTarget.Edit(id),
)

/** 解析 detail key；不是服务商编辑页时返回 null。 */
internal fun providerTargetFromDetail(detail: String?): ProviderEditorTarget? {
    if (detail == null || !detail.startsWith(ProviderDetailPrefix)) return null
    val id = detail.removePrefix(ProviderDetailPrefix)
    return when {
        id.isEmpty() -> null
        id == "new" -> ProviderEditorTarget.New
        else -> ProviderEditorTarget.Edit(id)
    }
}

/**
 * 仅保存在进程内存里的服务商编辑草稿，不落盘、不进日志。
 *
 * 它只服务于“编辑表单在重组/配置变化后保留输入”，绝不参与页面导航：
 * 每次进入服务商管理都必须先展示全部服务商列表，不能因为残留草稿直接跳进上次的编辑页。
 */
internal object ProviderEditorMemory {
    data class Saved(val draft: ProviderDraft, val expandedModel: Int?)
    private var activeKey: String? = null
    private var saved: Saved? = null

    private fun key(initial: ProviderDraft): String = initial.id ?: "new:${initial.replaceId.orEmpty()}"

    /** 读取当前正在编辑的草稿；仅当传入的初始草稿与草稿所属目标一致时返回。 */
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

    /** 进入/离开服务商管理时调用：清掉草稿与导航痕迹，下次打开从列表开始且不带旧输入。 */
    fun clearNavigation() {
        activeKey = null
        saved = null
    }

    /**
     * 进入服务商管理时的初始目标永远是 null（全部服务商列表）。
     * 导航只由本次进入后的用户点击决定，与 [get] 里的编辑草稿无关。
     */
    fun initialTarget(): ProviderEditorTarget? = null
}
