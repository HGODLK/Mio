package com.deskone.ui.settings

import androidx.compose.foundation.ScrollState

/**
 * 设置主分类的滚动位置记忆：按主分类下标各自持有一个 [ScrollState]。
 * 切换主分类、进出二级页以及页面切换动画被快速打断时都复用同一实例，
 * 不随页面离开组合而重置。
 */
internal class SettingsScrollMemory {
    private val states = mutableMapOf<Int, ScrollState>()

    fun stateFor(sectionIndex: Int): ScrollState =
        states.getOrPut(sectionIndex) { ScrollState(0) }

    /** 当前各主分类保存的滚动位置快照（像素）。 */
    fun snapshot(): Map<Int, Int> = states.mapValues { it.value.value }
}