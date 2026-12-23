package com.mio.data.terminal

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.util.Log
import com.mio.core.model.Project
import com.mio.engine.runtime.AgentHostLaunch
import com.mio.engine.runtime.RuntimeManifest
import com.termux.terminal.TerminalEmulator
import com.termux.terminal.TerminalColors
import com.termux.terminal.TerminalIo
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import com.termux.terminal.TextStyle
import java.io.BufferedOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** UI 视图挂到 GuestPty 会话上的最小回调，避免 data 层依赖具体 View 类型。 */
interface TerminalViewBinding {
    /** 模拟器追加终端字节后请求重绘。 */
    fun onScreenUpdated()

    /** 终端程序通过 DECTCEM 开关光标显示。 */
    fun onCursorEnabledChanged(enabled: Boolean)
}

/**
 * Guest 内真实 PTY 终端管理器。
 *
 * - 每个工作区可保留多个独立会话与终端模拟器；切换窗口/隐藏卡片不会结束进程。
 * - PTY 由 PRoot Guest 内的 Python 桥通过 `pty.fork()` 创建并 exec 真实交互式 bash，本类只通过
 *   帧协议向桥的 stdin 写输入/resize，从 stdout 读取原始终端字节送入 Termux [TerminalSession]。
 * - `TerminalSession` 的持久 emulator（transcript 10000 行）保留屏幕与回滚内容，重新打开卡片时直接恢复。
 * - 只有当前选中且代际匹配的会话能接收输入与尺寸变更（[TerminalOwnerGuard]），不会跨工作区串输入。
 *
 * 除 [select]/[start]/[restart]/[terminate]/[setFontSize]/[bind]/[unbind] 等由界面在主线程调用外，
 * 输出读取、输入写入与退出回收都在 IO 协程里完成。
 */
class GuestPty(private val context: Context, private val scope: CoroutineScope) {

    enum class Status { IDLE, STARTING, RUNNING, EXITED, FAILED }

    data class State(
        val workspaceId: String = "",
        val sessionId: String = workspaceId,
        val number: Int = 1,
        val workspaceName: String = "",
        val guestPath: String = "",
        val status: Status = Status.IDLE,
        /** 会话是否处于 STARTING/RUNNING（可接受输入）。 */
        val alive: Boolean = false,
        /** 进程退出码；尚未退出时为 null。 */
        val exitCode: Int? = null,
        /** 启动失败原因（仅 FAILED）。 */
        val error: String? = null,
        /** 最近一次请求的 PTY 行列（真实窗口尺寸在 80ms 防抖后通知 Guest）。 */
        val rows: Int = TerminalConfig.DEFAULT_ROWS,
        val cols: Int = TerminalConfig.DEFAULT_COLS,
        /** 每次启动/重启递增；UI 据此重建视图并绑定到新的 TerminalSession。 */
        val generation: Long = 0L,
        /** 当前工作区的终端字号（sp），默认 13，范围 10..24。 */
        val fontSizeSp: Int = com.mio.state.Preference.TerminalSize.label.toInt(),
    )

    private inner class WorkspaceTerminal(project: Project, val id: String, number: Int) {
        var workspaceName: String = project.name.ifBlank { "工作区" }
        var guestPath: String = guestPathOf(project)
        val state = MutableStateFlow(
            State(workspaceId = project.id, sessionId = id, number = number, workspaceName = workspaceName, guestPath = guestPath),
        )

        @Volatile var run: Run? = null
        @Volatile var generation: Long = 0L
    }

    private val records = LinkedHashMap<String, WorkspaceTerminal>()
    /** 全部尚未回收的进程，含已关闭标签或被重启替换的旧代；退出时以此为准。 */
    private val living = java.util.concurrent.ConcurrentHashMap.newKeySet<Run>()
    @Volatile private var held = false
    private val selectedRecord = MutableStateFlow<WorkspaceTerminal?>(null)

    @Volatile private var selectedId: String? = null

    @OptIn(ExperimentalCoroutinesApi::class)
    val state: StateFlow<State> = selectedRecord
        .flatMapLatest { record -> record?.state ?: flowOf(State()) }
        .stateIn(scope, SharingStarted.Eagerly, State())

    private val tabs = TerminalTabs()
    private var project: Project? = null
    val selectedWorkspaceId: String? get() = project?.id
    private val _sessions = MutableStateFlow<List<StateFlow<State>>>(emptyList())
    val sessions: StateFlow<List<StateFlow<State>>> = _sessions

    fun select(project: Project) {
        this.project = project
        val active = tabs.open(project.id)
        val name = project.name.ifBlank { "工作区" }
        val guest = guestPathOf(project)
        _sessions.value = tabs.entries(project.id).map { tab ->
            val record = records.getOrPut(tab.id) { WorkspaceTerminal(project, tab.id, tab.number) }
            record.workspaceName = name
            record.guestPath = guest
            record.state.update { it.copy(workspaceName = name, guestPath = guest) }
            record.state
        }
        selectedId = active.id
        selectedRecord.value = records.getValue(active.id)
    }

    fun newTerminal() {
        val current = project ?: return
        tabs.create(current.id)
        select(current)
        ensureStarted()
    }

    fun switchTerminal(id: String) {
        val current = project ?: return
        if (tabs.pick(current.id, id)) select(current)
    }

    fun closeTerminal(id: String) {
        val current = project ?: return
        if (!tabs.remove(current.id, id)) return
        records.remove(id)?.run?.requestStop()
        select(current)
    }

    /** 首次打开终端卡片时自动启动；只有从未启动过的会话会自动启动，exit/手动结束/失败后等待用户显式重试。 */
    fun ensureStarted(projectId: String? = selectedId) {
        val record = recordOf(projectId) ?: return
        if (record.state.value.status != Status.IDLE) return
        launchRun(record)
    }

    /** 启动或重建终端（对应标题栏 ＋）；运行中不重复启动，结束时重新创建会话。 */
    fun start(projectId: String? = selectedId) {
        val record = recordOf(projectId) ?: return
        val status = record.state.value.status
        if (status == Status.STARTING || status == Status.RUNNING) return
        launchRun(record)
    }

    /** 重启终端（对应更多菜单“重启终端”）：结束旧进程并换用新一代 TerminalSession，清屏重开 bash。 */
    fun restart(projectId: String? = selectedId) {
        val record = recordOf(projectId) ?: return
        launchRun(record)
    }

    /** 结束会话（对应更多菜单“结束会话”）：关闭 stdin 触发 Guest 侧挂断，超时后强制回收进程。 */
    fun terminate(projectId: String? = selectedId) {
        val record = recordOf(projectId) ?: return
        record.run?.requestStop()
    }

    /** 仍在运行的终端数量，跨全部工作区统计。 */
    val aliveCount: Int get() = records.values.count { it.state.value.alive }

    /** 主动退出：结束全部工作区的全部终端并等待进程回收，返回仍未退出的终端。 */
    suspend fun shutdown(timeoutMs: Long = 6_000): List<String> {
        held = true
        living.forEach { it.requestStop() }
        withTimeoutOrNull(timeoutMs) { living.toList().forEach { it.join() } }
        return living.map { "终端 · ${it.record.workspaceName} ${it.record.state.value.number}" }
    }

    /** 重新打开应用后，已结束的终端恢复为可自动启动。 */
    fun release() {
        held = false
        records.values.forEach { record ->
            record.state.update { if (it.alive) it else it.copy(status = Status.IDLE, exitCode = null, error = null) }
        }
    }

    /** 兼容旧入口：结束当前选中工作区的会话。 */
    fun close() = terminate(selectedId)

    /** 取得某工作区当前代际的 TerminalSession（由 AndroidView 挂载 TerminalView）。 */
    fun terminalSession(owner: String, generation: Long): TerminalSession? {
        val record = records[owner] ?: return null
        val run = record.run ?: return null
        if (run.generation != generation || record.generation != generation) return null
        return run.session
    }

    /** 绑定视图刷新回调；返回是否绑定成功（代际不匹配的旧视图会被拒绝）。 */
    fun bind(owner: String, generation: Long, binding: TerminalViewBinding?): Boolean {
        val record = records[owner] ?: return false
        val run = record.run ?: return false
        if (run.generation != generation || record.generation != generation) return false
        run.binding = binding
        return binding != null
    }

    /** 解除视图绑定（卡片关闭/视图销毁时调用，不结束进程）。 */
    fun unbind(owner: String, generation: Long, binding: TerminalViewBinding?) {
        val record = records[owner] ?: return
        val run = record.run ?: return
        if (run.generation != generation) return
        if (binding == null || run.binding === binding) run.binding = null
    }

    /** 写入用户输入字节；仅当前选中工作区、当前代际的存活会话可接收。 */
    fun write(owner: String, data: ByteArray, offset: Int, count: Int): Boolean {
        if (count <= 0) return false
        val record = records[owner] ?: return false
        return record.run?.enqueueInput(record, data, offset, count) ?: false
    }

    /** 写入 UTF-8 文本（终端视图一次提交的字符/控制字符）。 */
    fun send(owner: String, text: String): Boolean {
        val bytes = text.toByteArray(Charsets.UTF_8)
        return write(owner, bytes, 0, bytes.size)
    }

    /**
     * 请求调整真实 PTY 的行列（由 TerminalSession.updateSize 驱动）。立即更新模拟器绘制尺寸，
     * 对 Guest 的 TIOCSWINSZ 通知经过 80ms 防抖。
     */
    fun resize(owner: String, rows: Int, cols: Int): Boolean {
        val record = records[owner] ?: return false
        return record.run?.requestResize(record, rows, cols) ?: false
    }

    /** 设置工作区终端字号（sp），自动收敛到 10..24。 */
    fun setFontSize(owner: String, sp: Int) {
        val record = records[owner] ?: return
        val next = TerminalConfig.clampFontSp(sp)
        record.state.update { if (it.fontSizeSp == next) it else it.copy(fontSizeSp = next) }
    }

    /** 纯文本滚动镜像快照（最近 10000 行），用于诊断/导出；屏幕回滚由模拟器 transcript 负责。 */
    fun transcript(owner: String): String = records[owner]?.run?.scrollback?.snapshot().orEmpty()

    /** 全部工作区中存活终端的近期输出与进程编号，用于识别它们启动的本机服务。 */
    internal fun outputs(): List<Output> = records.values.filter { it.state.value.alive }.map { record ->
        val state = record.state.value
        Output(record.id, state.workspaceId, state.number, record.run?.scrollback?.snapshot().orEmpty().takeLast(30_000), record.run?.pid)
    }

    internal class Output(val id: String, val project: String, val number: Int, val text: String, val pid: Int?)

    fun isAlive(owner: String): Boolean = records[owner]?.state?.value?.alive == true

    private fun recordOf(projectId: String?): WorkspaceTerminal? =
        projectId?.let { records[it] }

    private fun guestPathOf(project: Project): String =
        project.guestPath?.takeIf { it.isNotBlank() } ?: TerminalConfig.DEFAULT_GUEST_PATH

    /** 创建新一代 Run：先请求结束旧进程（不阻塞新会话），再同步创建 TerminalSession 并异步启动 Guest 进程。 */
    private fun launchRun(record: WorkspaceTerminal) {
        if (held) return
        val previous = record.run
        if (previous != null) {
            record.run = null
            previous.requestStop()
        }
        val nextGeneration = record.generation + 1
        record.generation = nextGeneration
        val snapshot = record.state.value
        val run = Run(record, nextGeneration, snapshot.rows, snapshot.cols)
        record.run = run
        record.state.update {
            it.copy(
                status = Status.STARTING,
                alive = true,
                exitCode = null,
                error = null,
                generation = nextGeneration,
            )
        }
        run.start()
    }

    /**
     * 一代终端进程 + 对应模拟器会话。generation 防止旧进程/旧视图的迟到事件污染新会话。
     */
    private inner class Run(
        val record: WorkspaceTerminal,
        val generation: Long,
        initialRows: Int,
        initialCols: Int,
    ) {
        private val lock = Any()
        private val outgoing = Channel<ByteArray>(Channel.UNLIMITED)
        private val historyLines = com.mio.state.Preference.Scrollback.label.toInt()
        val scrollback = TerminalScrollback(historyLines)
        private val startRows = TerminalConfig.clampRows(initialRows)
        private val startCols = TerminalConfig.clampCols(initialCols)
        private val resizeDebouncer = TerminalSizeDebouncer(
            scope = scope,
            delayMs = TerminalConfig.SIZE_DEBOUNCE_MS,
            initial = startRows to startCols,
        ) { rows, cols -> enqueueResize(rows, cols) }

        @Volatile var binding: TerminalViewBinding? = null
        @Volatile private var closed = false
        @Volatile private var finished = false
        @Volatile private var process: Process? = null
        private var job: Job? = null

        val session: TerminalSession

        init {
            applyTerminalColors()
            val io = object : TerminalIo {
                override fun write(data: ByteArray, offset: Int, count: Int) {
                    enqueueInput(record, data, offset, count)
                }

                override fun resize(columns: Int, rows: Int, cellWidthPixels: Int, cellHeightPixels: Int) {
                    requestResize(record, rows, columns)
                }

                override fun finish() {
                    requestStop()
                }
            }
            val client = object : TerminalSessionClient {
                override fun onTextChanged(changedSession: TerminalSession) {
                    binding?.onScreenUpdated()
                }

                override fun onTitleChanged(changedSession: TerminalSession) = Unit

                override fun onSessionFinished(finishedSession: TerminalSession) = Unit

                override fun onCopyTextToClipboard(session: TerminalSession, text: String) {
                    copyToClipboard(text)
                }

                override fun onPasteTextFromClipboard(session: TerminalSession?) {
                    if (session != null) pasteFromClipboard(session)
                }

                override fun onBell(session: TerminalSession) = Unit

                override fun onColorsChanged(session: TerminalSession) = Unit

                override fun onTerminalCursorStateChange(state: Boolean) {
                    binding?.onCursorEnabledChanged(state)
                }

                override fun setTerminalShellPid(session: TerminalSession, pid: Int) = Unit

                override fun getTerminalCursorStyle(): Int = TerminalEmulator.TERMINAL_CURSOR_STYLE_BLOCK

                override fun logError(tag: String, message: String) {
                    Log.w(TAG, "$tag: $message")
                }

                override fun logWarn(tag: String, message: String) {
                    Log.w(TAG, "$tag: $message")
                }

                override fun logInfo(tag: String, message: String) = Unit
                override fun logDebug(tag: String, message: String) = Unit
                override fun logVerbose(tag: String, message: String) = Unit

                override fun logStackTraceWithMessage(tag: String, message: String, e: Exception) {
                    Log.w(TAG, "$tag: $message", e)
                }

                override fun logStackTrace(tag: String, e: Exception) {
                    Log.w(TAG, tag, e)
                }
            }
            session = TerminalSession(
                "DeskOne-${record.id}-$generation",
                io,
                historyLines,
                client,
            )
            // 视图挂载前先建立模拟器，保证最早输出（含启动错误）不会丢失；TerminalView 挂载后会 resize 到实际尺寸。
            session.initializeExternalEmulator(startCols, startRows)
        }

        suspend fun join() { job?.join() }

        /** Android 未公开进程编号接口，从描述文字读取；读不到时视为无法确认。 */
        val pid: Int? get() = process?.takeIf { it.isAlive }?.let { Regex("pid=(\\d+)").find(it.toString())?.groupValues?.get(1)?.toIntOrNull() }

        fun start() {
            living += this
            job = scope.launch(Dispatchers.IO) {
                var exitCode = -1
                try {
                    val launched = launchShell(record.guestPath, startRows, startCols)
                    var stopImmediately = false
                    synchronized(lock) {
                        if (closed) stopImmediately = true else process = launched
                    }
                    if (stopImmediately) {
                        launched.destroyForcibly()
                        runCatching { launched.waitFor() }
                        finishRun(-1)
                        return@launch
                    }
                    updateRunState { it.copy(status = Status.RUNNING, alive = true) }
                    coroutineScope {
                        val reader = launch(Dispatchers.IO) { pumpOutput(launched) }
                        val writer = launch(Dispatchers.IO) { pumpInput(launched) }
                        exitCode = launched.waitFor()
                        // 进程已退出：关闭控制通道让 writer 收尾，并等待输出读取排空（最多 2 秒）。
                        outgoing.close()
                        withTimeoutOrNull(OUTPUT_DRAIN_MS) { reader.join() }
                        reader.cancel()
                        writer.cancel()
                    }
                    finishRun(exitCode)
                } catch (e: CancellationException) {
                    process?.let { if (it.isAlive) it.destroyForcibly() }
                    throw e
                } catch (t: Throwable) {
                    handleLaunchFailure(t)
                } finally {
                    outgoing.close()
                    resizeDebouncer.cancel()
                    living -= this@Run
                }
            }
        }

        private suspend fun pumpOutput(proc: Process) {
            val buffer = ByteArray(16 * 1024)
            try {
                proc.inputStream.use { input ->
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        if (count == 0) continue
                        val chunk = buffer.copyOf(count)
                        scrollback.append(chunk, 0, count)
                        if (!finished) session.appendOutput(chunk, 0, count)
                    }
                }
            } catch (_: IOException) {
                // 进程结束或通道关闭，由 waitFor 统一收尾。
            }
        }

        private suspend fun pumpInput(proc: Process) {
            try {
                BufferedOutputStream(proc.outputStream, 16 * 1024).use { out ->
                    while (true) {
                        val first = outgoing.receiveCatching().getOrNull() ?: break
                        out.write(first)
                        // 把队列里已有的帧一起写出后 flush，避免逐键 flush 带来的延迟。
                        while (true) {
                            val next = outgoing.tryReceive().getOrNull() ?: break
                            out.write(next)
                        }
                        out.flush()
                    }
                }
            } catch (_: IOException) {
                // 进程已退出，控制通道随即关闭。
            }
        }

        fun enqueueInput(record: WorkspaceTerminal, data: ByteArray, offset: Int, count: Int): Boolean {
            if (count <= 0) return false
            val accepts = TerminalOwnerGuard.accepts(
                selectedOwner = selectedId,
                sessionOwner = record.id,
                currentGeneration = record.generation,
                eventGeneration = generation,
                running = !closed && !finished && record.run === this,
            )
            if (!accepts) return false
            // 输入前先发送待定的窗口尺寸，保证随后键入的 `stty size` 等命令看到最终尺寸。
            resizeDebouncer.flush()
            return outgoing.trySend(TerminalProtocol.encodeInput(data, offset, count)).isSuccess
        }

        fun requestResize(record: WorkspaceTerminal, rows: Int, cols: Int): Boolean {
            val accepts = TerminalOwnerGuard.accepts(
                selectedOwner = selectedId,
                sessionOwner = record.id,
                currentGeneration = record.generation,
                eventGeneration = generation,
                running = !closed && !finished && record.run === this,
            )
            if (!accepts) return false
            val safeRows = TerminalConfig.clampRows(rows)
            val safeCols = TerminalConfig.clampCols(cols)
            updateRunState { it.copy(rows = safeRows, cols = safeCols) }
            resizeDebouncer.request(safeRows, safeCols)
            return true
        }

        private fun enqueueResize(rows: Int, cols: Int) {
            if (closed || finished) return
            outgoing.trySend(TerminalProtocol.encodeResize(rows, cols))
        }

        /** 请求结束本代进程：先关 stdin 让 Guest 收到挂断，宽限后依次 destroy/destroyForcibly。 */
        fun requestStop() {
            synchronized(lock) {
                if (closed) return
                closed = true
            }
            resizeDebouncer.cancel()
            outgoing.close()
            val proc = process
            scope.launch(Dispatchers.IO) {
                if (proc == null) return@launch
                try {
                    if (!proc.waitFor(STOP_GRACE_MS, TimeUnit.MILLISECONDS)) {
                        proc.destroy()
                        if (!proc.waitFor(STOP_KILL_MS, TimeUnit.MILLISECONDS)) proc.destroyForcibly()
                    }
                } catch (_: InterruptedException) {
                    proc.destroyForcibly()
                    Thread.currentThread().interrupt()
                }
            }
        }

        private fun finishRun(exitCode: Int) {
            synchronized(lock) {
                if (finished) return
                finished = true
            }
            resizeDebouncer.cancel()
            outgoing.close()
            updateRunState {
                it.copy(status = Status.EXITED, alive = false, exitCode = exitCode, error = null)
            }
            // 旧代际也要通知它自己的模拟器收尾，释放队列并显示结束提示。
            session.notifyProcessExited(exitCode)
        }

        private fun handleLaunchFailure(error: Throwable) {
            synchronized(lock) {
                if (finished) return
                finished = true
                closed = true
            }
            resizeDebouncer.cancel()
            outgoing.close()
            val message = error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName
            val text = "\r\n终端启动失败：$message\r\n".toByteArray(Charsets.UTF_8)
            scrollback.append(text, 0, text.size)
            session.appendOutput(text, 0, text.size)
            session.notifyProcessExited(-1)
            updateRunState {
                it.copy(status = Status.FAILED, alive = false, exitCode = -1, error = message)
            }
        }

        private fun updateRunState(transform: (State) -> State) {
            if (record.run !== this || record.generation != generation) return
            record.state.update { if (it.generation == generation) transform(it) else it }
        }

        private fun launchShell(directory: String, rows: Int, cols: Int): Process {
            val root = File(context.filesDir, "runtime/rootfs")
            require(root.isDirectory) { "请等待运行时就绪" }
            val tmp = File(context.cacheDir, "proot-tmp").apply { mkdirs() }
            val native = context.applicationInfo.nativeLibraryDir
            val manifest = RuntimeManifest.load(context)
            val argv = AgentHostLaunch.prootArgv(
                nativeLibDir = native,
                rootfs = root,
                tmpDir = tmp.path,
                manifest = manifest,
                phoneStorageBinds = if (com.mio.data.workspace.directAllowed(context))
                    com.mio.engine.runtime.PhoneStorage.binds()
                else if (com.mio.data.workspace.workspaceGranted(context) &&
                    com.mio.data.workspace.readableWorkspace(directory)) listOf(directory) else emptyList(),
                hostModules = listOf(com.mio.engine.runtime.serialTool(context), com.mio.engine.runtime.deviceTools(context)),
                overlayTargets = mapOf("desk-usb.py" to com.mio.engine.runtime.SERIAL_TOOL, "device-tools" to com.mio.engine.runtime.DEVICE_TOOLS),
                extraEnv = mapOf(
                    "TERM" to "xterm-256color",
                    "COLORTERM" to "truecolor",
                    "LANG" to "C.UTF-8",
                ),
                guestArgv = listOf(
                    "/usr/bin/python3", "-I", "-u", "-c", GuestPtyBridge.SCRIPT,
                    directory, rows.toString(), cols.toString(),
                ),
            )
            val builder = ProcessBuilder(argv).directory(context.filesDir).redirectErrorStream(true)
            builder.environment().apply {
                clear()
                putAll(AgentHostLaunch.hostEnv(manifest, root, tmp.path, native))
            }
            return builder.start()
        }
    }

    private fun copyToClipboard(text: String) {
        if (text.isEmpty()) return
        runCatching {
            val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return@runCatching
            clipboard.setPrimaryClip(ClipData.newPlainText("Mio 终端", text))
        }
    }

    /** 终端正文固定深色主题：背景 #0E1014、前景 #DDE3EB、方块光标同前景色（不随全局明暗主题变化）。 */
    private fun applyTerminalColors() {
        synchronized(GuestPty::class.java) {
            val colors = TerminalColors.COLOR_SCHEME.mDefaultColors
            colors[TextStyle.COLOR_INDEX_FOREGROUND] = TerminalConfig.TERMINAL_FOREGROUND
            colors[TextStyle.COLOR_INDEX_BACKGROUND] = TerminalConfig.TERMINAL_BACKGROUND
            colors[TextStyle.COLOR_INDEX_CURSOR] = TerminalConfig.TERMINAL_CURSOR
        }
    }

    private fun pasteFromClipboard(session: TerminalSession) {
        val text = runCatching {
            val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return@runCatching null
            val clip = clipboard.primaryClip ?: return@runCatching null
            if (clip.itemCount <= 0) return@runCatching null
            clip.getItemAt(0).coerceToText(context)?.toString()
        }.getOrNull()
        if (text.isNullOrEmpty()) return
        val emulator = session.emulator
        if (emulator != null) emulator.paste(text) else session.write(text)
    }

    private companion object {
        const val TAG = "DeskTerminal"
        const val OUTPUT_DRAIN_MS = 2_000L
        const val STOP_GRACE_MS = 1_200L
        const val STOP_KILL_MS = 800L
    }
}
