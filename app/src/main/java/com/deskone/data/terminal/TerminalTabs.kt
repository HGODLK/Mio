package com.deskone.data.terminal

/** 每个工作区保留自己的活动标签。关闭后不复用标识，避免旧视图将输入送到新进程。 */
internal class TerminalTabs {
    data class Tab(val id: String, val number: Int)
    private class Group {
        val tabs = mutableListOf<Tab>()
        var sequence = 0
        var active: Tab? = null
    }
    private val groups = mutableMapOf<String, Group>()

    fun entries(project: String) = groups[project]?.tabs.orEmpty().toList()

    fun open(project: String): Tab = groups[project]?.active ?: create(project)

    fun create(project: String): Tab {
        val group = groups.getOrPut(project) { Group() }
        val tab = Tab(java.util.UUID.randomUUID().toString(), ++group.sequence)
        group.tabs.add(tab)
        group.active = tab
        return tab
    }

    fun pick(project: String, id: String): Boolean {
        val group = groups[project] ?: return false
        group.active = group.tabs.find { it.id == id } ?: return false
        return true
    }

    fun remove(project: String, id: String): Boolean {
        val group = groups[project] ?: return false
        val index = group.tabs.indexOfFirst { it.id == id }
        if (index < 0 || group.tabs.size == 1) return false
        if (group.tabs.removeAt(index) == group.active) {
            group.active = group.tabs[minOf(index, group.tabs.lastIndex)]
        }
        return true
    }
}
