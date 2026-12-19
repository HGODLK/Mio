package com.deskone.ui.settings

import androidx.compose.foundation.ScrollState
import com.deskone.state.SettingsSection

/**
 * 设置页滚动位置记忆：
 * - 每个主分类主页各持有一个 [ScrollState]（按分类下标）；
 * - 每个二级页按“分类 + detail key”各自持有一个 [ScrollState]；
 * - 手机单栏的“设置首页”分类列表单独持有。
 * 切换分类、进出二级页以及页面切换动画被快速打断时都复用同一实例，
 * 不随页面离开组合而重置。
 */
internal class SettingsScrollMemory {
    private val sectionStates = mutableMapOf<Int, ScrollState>()
    private val detailStates = mutableMapOf<String, ScrollState>()
    private var root: ScrollState? = null

    fun stateFor(sectionIndex: Int): ScrollState =
        sectionStates.getOrPut(sectionIndex) { ScrollState(0) }

    fun stateFor(section: SettingsSection, detail: String?): ScrollState =
        if (detail == null) stateFor(section.ordinal)
        else detailStates.getOrPut("${section.name}:$detail") { ScrollState(0) }

    fun rootState(): ScrollState = root ?: ScrollState(0).also { root = it }

    /** 当前各主分类保存的滚动位置快照（像素）。 */
    fun snapshot(): Map<Int, Int> = sectionStates.mapValues { it.value.value }

    /** 当前各二级页保存的滚动位置快照（像素），key 为“分类:detail”。 */
    fun detailSnapshot(): Map<String, Int> = detailStates.mapValues { it.value.value }
}