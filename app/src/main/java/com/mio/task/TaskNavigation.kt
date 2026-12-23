package com.mio.task

import com.mio.AppGraph
import com.mio.state.WorkbenchTab
import com.mio.state.isShown
import com.mio.state.restorePane
import com.mio.ui.sidebar.SidebarNavigation
import kotlinx.coroutines.flow.MutableStateFlow

/** 通知、侧栏和命令共用的定位请求；任务中心消费后清空。 */
internal object TaskNavigation {
    val run = MutableStateFlow<String?>(null)
    /** 请求打开新建计划。 */
    val compose = MutableStateFlow(false)

    /** 独立窗口已打开时聚焦它，否则打开侧栏里的任务中心。 */
    fun open(graph: AppGraph, id: String? = null) {
        if (id != null) run.value = id
        if (WorkbenchTab.TASKS in graph.shell.state.value.panes) graph.shell.restorePane(WorkbenchTab.TASKS)
        else {
            graph.shell.setSidebar(true)
            SidebarNavigation.openTasks()
        }
    }

    /** 点按通知：定位到这次运行；当时因后台限制没能启动的，现在直接继续。 */
    fun fromNotification(graph: AppGraph, id: String) {
        open(graph, id)
        val item = graph.tasks.store.run(id) ?: return
        if (item.state == RunState.BLOCKED && item.reason == BACKGROUND_BLOCKED) graph.tasks.resume(id)
    }
}
