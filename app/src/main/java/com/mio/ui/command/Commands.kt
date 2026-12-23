package com.mio.ui.command

import android.view.KeyEvent
import com.mio.AppGraph
import com.mio.state.*
import com.mio.task.TaskNavigation
import com.mio.ui.chat.ChatDraftMemory
import com.mio.ui.git.GitBoard
import com.mio.ui.git.GitSection
import com.mio.ui.nextChat
import com.mio.ui.workbench.toggleDevices
import com.mio.usb.SerialMode
import kotlinx.coroutines.flow.MutableStateFlow

/** 等待确认的破坏性命令，由界面弹窗处理。 */
internal val pendingCommand = MutableStateFlow<Command?>(null)

/** 统一入口：不可用时说明原因，破坏性操作先确认。 */
internal fun AppGraph.execute(command: Command) {
    when {
        command.blocked != null -> shell.showToast(command.blocked)
        command.confirm != null -> pendingCommand.value = command
        else -> command.run()
    }
}

internal fun AppGraph.commands(): List<Command> = buildList {
    val state = shell.state.value
    val thread = threads.thread(threads.selectedThreadId.value)
    val focused = if (state.isPhone) state.activeTab.takeIf { state.toolVisible } ?: WorkbenchTab.CHAT
        else state.activeTab.takeIf(state::isShown) ?: WorkbenchTab.CHAT

    // 会话
    add(Command("palette", "搜索命令与会话", "会话", "search find palette", KeyEvent.KEYCODE_K, shortcut = "Ctrl K") { shell.setCommands(true) })
    add(Command("commands", "命令面板", "会话", "command palette", KeyEvent.KEYCODE_P, true, "Ctrl Shift P") { shell.setCommands(true, only = true) })
    add(Command("chat.new", "新建对话", "会话", "new chat session", KeyEvent.KEYCODE_N, shortcut = "Ctrl N", tab = WorkbenchTab.CHAT) {
        threads.newThread(); shell.revealChat(); shell.focusComposer()
    })
    add(Command("chat.next", "切换对话", "会话", "next chat switch", KeyEvent.KEYCODE_TAB, shortcut = "Ctrl Tab", tab = WorkbenchTab.CHAT) {
        nextChat(threads.threads.value, threads.selectedProjectId.value, threads.selectedThreadId.value) { ChatDraftMemory.get(it).isNotBlank() }
            ?.let { threads.selectThread(it); shell.revealChat() }
    })
    add(Command("chat.input", "聚焦输入框", "会话", "focus input composer", KeyEvent.KEYCODE_L, shortcut = "Ctrl L") { shell.revealChat(); shell.focusComposer() })
    val remote = if (thread?.remoteSessionId == null) "对话还没有开始" else null
    val running = thread != null && thread.id in agent.runningThreads.value
    add(Command("chat.stop", "停止当前回复", "会话", "stop cancel", tab = WorkbenchTab.CHAT, blocked = if (running) null else "当前没有正在进行的回复") { agent.stop(thread!!.id) })
    add(Command("chat.fork", "分叉当前对话", "会话", "fork branch", tab = WorkbenchTab.CHAT, blocked = remote) { agent.sessionAction(thread!!.id, fork = true, shell::showToast) })
    add(Command("chat.compact", "压缩当前上下文", "会话", "compact context", tab = WorkbenchTab.CHAT, blocked = remote ?: if (running) "请等待当前回合结束" else null) {
        agent.sessionAction(thread!!.id, fork = false, shell::showToast)
    })
    add(Command("chat.archive", "归档当前对话", "会话", "archive", blocked = remote, confirm = "归档“${thread?.title.orEmpty()}”？进行中的回复会停止，对话会从列表中移除。") { agent.archiveThread(thread!!.id) })

    // 窗口
    add(Command("side", "切换侧栏", "窗口", "sidebar", KeyEvent.KEYCODE_B, shortcut = "Ctrl B") { shell.toggleSidebar() })
    fun window(id: String, tab: WorkbenchTab, alias: String, key: Int = 0, shortcut: String = "") =
        add(Command("window.$id", tab.label, "窗口", "open window $alias", key, shortcut = shortcut) { shell.togglePanel(tab) })
    window("files", WorkbenchTab.CODE, "files code editor explorer", KeyEvent.KEYCODE_1, "Ctrl 1")
    window("web", WorkbenchTab.BROWSER, "browser web", KeyEvent.KEYCODE_2, "Ctrl 2")
    window("docs", WorkbenchTab.DOCUMENTS, "documents pdf", KeyEvent.KEYCODE_3, "Ctrl 3")
    window("office", WorkbenchTab.OFFICE, "office word excel")
    add(Command("window.terminal", "终端与设备", "窗口", "open window terminal shell", KeyEvent.KEYCODE_GRAVE, shortcut = "Ctrl `") { toggleDevices() })
    val single = if (state.isPhone) "窄屏一次只显示一个窗口" else if (state.panes.size < 2) "只有一个窗口" else null
    val floating = focused in state.floats
    add(Command("window.max", if (state.maximizedPane == focused) "还原窗口" else "最大化${focused.label}", "窗口", "maximize zoom restore", blocked = single) { shell.toggleMaximized(focused) })
    add(Command("window.float", if (floating) "停靠${focused.label}" else "浮动${focused.label}", "窗口", "float dock", blocked = single) {
        if (floating) shell.dockPane(focused) else shell.floatPane(focused)
    })
    add(Command("window.min", if (focused == WorkbenchTab.CHAT) "收起会话" else "最小化${focused.label}", "窗口", "minimize hide",
        blocked = single ?: if (state.panes.none { it != focused && state.isShown(it) }) "至少保留一个可见窗口" else null) { shell.minimizePane(focused) })
    add(Command("window.close", if (focused == WorkbenchTab.CHAT) "关闭窗口" else "关闭${focused.label}", "窗口", "close window",
        blocked = if (focused == WorkbenchTab.CHAT) "会话窗口不能关闭" else null) { shell.closePane(focused) })
    add(Command("window.chat", "返回会话", "窗口", "show chat") { shell.revealChat() })
    add(Command("window.reset", "重置窗口布局", "窗口", "reset layout", confirm = "关闭当前项目的工具窗口并恢复默认布局？文件编辑和对话不受影响。") { shell.resetLayout() })

    // 项目
    add(Command("project.files", "快速打开文件", "项目", "quick open file", KeyEvent.KEYCODE_P, shortcut = "Ctrl P", tab = WorkbenchTab.CODE) { shell.setFiles(true) })
    val dirty = fileBrowser.editor.value.state.value
    add(Command("project.save", "保存当前文件", "项目", "save file", shortcut = "Ctrl S", tab = WorkbenchTab.CODE, blocked = if (dirty.editorDirty) null else "没有未保存的编辑") { fileBrowser.editor.value.saveEditor() })
    add(Command("project.refresh", "刷新工作区", "项目", "refresh reload workspace", tab = WorkbenchTab.CODE) { workspace.refresh(true) })
    threads.projects.value.filterNot { it.browserOnly }.forEach { project ->
        add(Command("project.open.${project.id}", "切换到项目 ${project.name}", "项目", "project workspace switch ${project.locationLabel}",
            blocked = if (project.id == threads.selectedProjectId.value) "已经是当前项目" else null) { threads.selectProject(project.id) })
    }

    // 任务与计划
    add(Command("task.open", "任务中心", "任务", "tasks background", KeyEvent.KEYCODE_J, shortcut = "Ctrl J") { TaskNavigation.open(this@commands) })
    add(Command("task.window", "任务中心（独立窗口）", "任务", "tasks window") { shell.selectTab(WorkbenchTab.TASKS) })
    add(Command("task.plan", "新建定时计划", "任务", "schedule plan cron", tab = WorkbenchTab.TASKS) { TaskNavigation.compose.value = true; TaskNavigation.open(this@commands) })
    add(Command("task.goal", "设置完成条件", "任务", "goal check verify", tab = WorkbenchTab.CHAT, blocked = if (thread == null) "请先打开对话" else null) {
        shell.revealChat(); com.mio.ui.task.GoalEditing.thread.value = thread!!.id
    })

    // Git
    val noGit = if (workspace.state.value.git.isRepository) null else "当前项目还没有 Git 仓库"
    fun git(section: GitSection) { workspace.currentProject()?.let { GitBoard.of(this@commands, it).section = section }; shell.selectTab(WorkbenchTab.GIT) }
    add(Command("git.review", "审查 Git 变更", "Git", "review diff", KeyEvent.KEYCODE_G, shortcut = "Ctrl G", tab = WorkbenchTab.GIT) { shell.setReview(true) })
    add(Command("git.changes", "Git 变更与提交", "Git", "commit stage status", tab = WorkbenchTab.GIT) { git(GitSection.CHANGES) })
    add(Command("git.history", "Git 历史", "Git", "log history graph", tab = WorkbenchTab.GIT, blocked = noGit) { git(GitSection.HISTORY) })
    add(Command("git.branches", "Git 分支", "Git", "branch checkout switch", tab = WorkbenchTab.GIT, blocked = noGit) { git(GitSection.BRANCHES) })

    // 设备
    add(Command("term.new", "新建终端", "终端与设备", "new terminal shell", tab = WorkbenchTab.TERMINAL) { shell.openDevices(WorkbenchTab.TERMINAL); pty.newTerminal() })
    add(Command("term.restart", "重启当前终端", "终端与设备", "restart terminal", tab = WorkbenchTab.TERMINAL, blocked = if (pty.state.value.alive) null else "当前终端没有运行",
        confirm = "重启会结束这个终端里正在运行的程序。") { pty.restart() })
    listOf(WorkbenchTab.PORTS to "ports localhost server", WorkbenchTab.SERIAL to "serial uart com", WorkbenchTab.USB to "usb",
        WorkbenchTab.BLUETOOTH to "bluetooth ble", WorkbenchTab.NETWORK to "network lan").forEach { (tab, alias) ->
        add(Command("device.${tab.name.lowercase()}", "打开${tab.label}", "终端与设备", alias, tab = WorkbenchTab.TERMINAL) { shell.openDevices(tab) })
    }
    val link = agent.usb.links.value.values.lastOrNull()
    val offline = if (link == null) "没有串口记录，请先连接设备" else null
    SerialMode.entries.forEach { mode ->
        add(Command("serial.${mode.name.lowercase()}", "串口${mode.label}视图", "终端与设备", "serial ${mode.name} plot wave", tab = WorkbenchTab.SERIAL, blocked = offline) {
            link!!.mode = mode; shell.openDevices(WorkbenchTab.SERIAL)
        })
    }
    add(Command("serial.pause", if (link?.paused == true) "继续显示串口数据" else "暂停显示串口数据", "终端与设备", "serial pause resume", tab = WorkbenchTab.SERIAL, blocked = offline) { link!!.paused = !link.paused })
    add(Command("serial.clear", "清空串口记录", "终端与设备", "serial clear", tab = WorkbenchTab.SERIAL, blocked = offline, confirm = "清空已接收的串口数据？未导出的内容无法恢复。") { link!!.buffer.clear() })

    // 设置
    add(Command("settings", "设置", "设置", "settings preferences", KeyEvent.KEYCODE_COMMA, shortcut = "Ctrl ,") { shell.openSettings() })
    // 退出自带确认与草稿保存流程。
    add(Command("exit", "退出 Mio", "设置", "exit quit") { exit.request() })
    SettingsSection.entries.drop(1).forEach { add(Command("settings.${it.name.lowercase()}", "设置 · ${it.label}", "设置", "settings ${it.name}") { shell.openSettings(it) }) }
}

/** 终端里有自己含义的组合键一律留给终端。 */
private val terminalSafe = setOf(KeyEvent.KEYCODE_TAB, KeyEvent.KEYCODE_GRAVE, KeyEvent.KEYCODE_COMMA, KeyEvent.KEYCODE_1, KeyEvent.KEYCODE_2, KeyEvent.KEYCODE_3)

internal fun shortcutFor(commands: List<Command>, key: Int, shift: Boolean, terminal: Boolean): Command? =
    if (terminal && !shift && key !in terminalSafe) null else commands.find { it.key != 0 && it.key == key && it.shift == shift }

internal fun AppGraph.handleShortcut(event: KeyEvent, terminal: Boolean): Boolean {
    val shift = event.hasModifiers(KeyEvent.META_CTRL_ON or KeyEvent.META_SHIFT_ON)
    if (!shift && !event.hasModifiers(KeyEvent.META_CTRL_ON)) return false
    val state = shell.state.value
    if (state.settingsOpen || state.commandsOpen || state.filesOpen || state.reviewOpen) return false
    val first = event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0
    if (!terminal && !shift && WorkbenchTab.CODE in state.panes && event.keyCode in listOf(KeyEvent.KEYCODE_S, KeyEvent.KEYCODE_W, KeyEvent.KEYCODE_PAGE_DOWN)) {
        val workspace = fileBrowser.editor.value
        val editor = workspace.state.value
        val path = editor.selectedPath ?: return false
        if (first) when (event.keyCode) {
            KeyEvent.KEYCODE_S -> workspace.saveEditor()
            KeyEvent.KEYCODE_W -> workspace.closeFile(path)
            KeyEvent.KEYCODE_PAGE_DOWN -> if (editor.openPaths.size > 1)
                workspace.openFile(editor.openPaths[(editor.openPaths.indexOf(path) + 1) % editor.openPaths.size])
        }
        return true
    }
    val command = shortcutFor(commands(), event.keyCode, shift, terminal) ?: return false
    if (first) execute(command)
    return true
}
