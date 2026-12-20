package com.deskone.ui.sidebar

import android.content.Context
import androidx.compose.runtime.mutableStateMapOf
import com.deskone.core.model.ChatThread

internal fun canReorder(source: ChatThread, target: ChatThread, pins: Set<String>): Boolean =
    source.id != target.id && source.projectId == target.projectId && (source.id in pins) == (target.id in pins)

internal class ThreadOrder(context: Context) {
    private val prefs = context.getSharedPreferences("sidebar_thread_order", Context.MODE_PRIVATE)
    private val ranks = mutableStateMapOf<String, Int>().apply {
        prefs.all.forEach { (id, value) -> if (value is Int) put(id, value) }
    }

    fun arrange(items: List<ChatThread>) = items.sortedWith(
        compareBy<ChatThread> { ranks[it.id] ?: -1 }.thenByDescending { it.updatedAt }
    )

    fun move(source: ChatThread, target: ChatThread, live: List<ChatThread>, pins: Set<String>) {
        if (!canReorder(source, target, pins)) return
        val group = arrange(live.filter {
            it.projectId == source.projectId && (it.id in pins) == (source.id in pins)
        }).toMutableList()
        val destination = group.indexOf(target)
        if (destination < 0 || !group.remove(source)) return
        group.add(destination, source)
        val edit = prefs.edit()
        group.forEachIndexed { index, thread ->
            ranks[thread.id] = index
            edit.putInt(thread.id, index)
        }
        edit.apply()
    }
}
