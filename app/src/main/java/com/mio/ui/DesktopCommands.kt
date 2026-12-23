package com.mio.ui

import android.view.KeyEvent
import com.mio.AppGraph
import com.mio.core.model.ChatThread
import com.mio.ui.chat.ChatDraftMemory
import com.mio.state.WorkbenchTab
import com.mio.ui.workbench.toggleDevices

internal enum class DesktopCommand(val title: String, val key: Int, val shortcut: String) {
    PALETTE("命令与会话", KeyEvent.KEYCODE_K, "Ctrl K"),
    QUICK_OPEN("快速打开文件", KeyEvent.KEYCODE_P, "Ctrl P"),
    REVIEW("审查 Git 变更", KeyEvent.KEYCODE_G, "Ctrl G"),
    TASKS("Agent 任务", KeyEvent.KEYCODE_J, "Ctrl J"),
    NEXT("切换对话", KeyEvent.KEYCODE_TAB, "Ctrl Tab"),
    NEW("新建对话", KeyEvent.KEYCODE_N, "Ctrl N"),
    INPUT("聚焦输入框", KeyEvent.KEYCODE_L, "Ctrl L"),
    SIDE("切换侧栏", KeyEvent.KEYCODE_B, "Ctrl B"),
    FILES("文件", KeyEvent.KEYCODE_1, "Ctrl 1"),
    WEB("浏览器", KeyEvent.KEYCODE_2, "Ctrl 2"),
    DOCS("文档", KeyEvent.KEYCODE_3, "Ctrl 3"),
    TERMINAL("终端与设备", KeyEvent.KEYCODE_GRAVE, "Ctrl `"),
    SETTINGS("设置", KeyEvent.KEYCODE_COMMA, "Ctrl ,");

    fun run(graph: AppGraph) {
        val shell = graph.shell
        when (this) {
            PALETTE -> shell.setCommands(true)
            QUICK_OPEN -> shell.setFiles(true)
            REVIEW -> shell.setReview(true)
            TASKS -> if (graph.agent.runningThreads.value.isNotEmpty() || graph.agent.subagents.states.value.values.any { it.runningCount > 0 }) {
                shell.setSidebar(true)
                com.mio.ui.sidebar.SidebarNavigation.openTasks()
            }
            NEXT -> {
                val repo = graph.threads
                val current = repo.selectedThreadId.value
                nextChat(repo.threads.value, repo.selectedProjectId.value, current) {
                    ChatDraftMemory.get(it).isNotBlank()
                }?.let {
                    repo.selectThread(it)
                    shell.revealChat()
                }
            }
            NEW -> {
                graph.threads.newThread()
                shell.revealChat()
                shell.focusComposer()
            }
            INPUT -> {
                shell.revealChat()
                shell.focusComposer()
            }
            SIDE -> shell.toggleSidebar()
            FILES -> shell.togglePanel(WorkbenchTab.CODE)
            WEB -> shell.togglePanel(WorkbenchTab.BROWSER)
            DOCS -> shell.togglePanel(WorkbenchTab.DOCUMENTS)
            TERMINAL -> graph.toggleDevices()
            SETTINGS -> shell.openSettings()
        }
    }
}

// 空白的预备会话不参与轮换，已有输入的草稿必须可以切回。
internal fun nextChat(
    threads: List<ChatThread>,
    project: String,
    selected: String,
    hasDraft: (String) -> Boolean,
): String? {
    val ids = threads.filter {
        it.projectId == project && !it.archived && (!it.isDraft || it.id == selected || hasDraft(it.id))
    }.map { it.id }
    return if (ids.isEmpty()) null else ids[(ids.indexOf(selected) + 1) % ids.size]
}

internal fun AppGraph.handleShortcut(event: KeyEvent): Boolean {
    if (!event.hasModifiers(KeyEvent.META_CTRL_ON) || shell.state.value.settingsOpen || shell.state.value.commandsOpen || shell.state.value.filesOpen || shell.state.value.reviewOpen) return false
    val shellState = shell.state.value
    if (WorkbenchTab.CODE in shellState.panes &&
        event.keyCode in listOf(KeyEvent.KEYCODE_S, KeyEvent.KEYCODE_W, KeyEvent.KEYCODE_PAGE_DOWN)
    ) {
        val workspace = fileBrowser.editor.value
        val editor = workspace.state.value
        val path = editor.selectedPath ?: return false
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_S -> workspace.saveEditor()
                KeyEvent.KEYCODE_W -> workspace.closeFile(path)
                KeyEvent.KEYCODE_PAGE_DOWN -> if (editor.openPaths.size > 1) {
                    workspace.openFile(editor.openPaths[(editor.openPaths.indexOf(path) + 1) % editor.openPaths.size])
                }
            }
        }
        return true
    }
    val command = DesktopCommand.entries.firstOrNull { it.key == event.keyCode } ?: return false
    if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) command.run(this)
    return true
}
