package com.mio.state

import android.content.ContentResolver
import android.content.Context
import com.mio.data.workspace.WorkspaceMount
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import com.mio.core.model.AgentFileAccessMode
import com.mio.core.model.PromptInjectionSettings
import com.mio.core.model.SelectedFileEntry
import com.mio.core.model.UiScalePolicy
import com.mio.core.storage.AppPreferences
import com.mio.data.storage.DeviceStorageAccess
import com.mio.engine.EngineHost
import com.mio.engine.files.GuestFiles
import com.mio.engine.runtime.PhoneStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/**
 * 设置页新增功能的轻量状态与动作：
 * - Agent 文件读取三档、全局文件白名单（复制到 guest 只读区、原始 URI 持久授权）；
 * - 提示词注入（逐轮前置 + 原生系统提示词）；
 * - 整体界面缩放档位。
 * 纯业务判断放在 [SelectedFilesCodec] / [AgentFileAccessMode] / [UiScalePolicy]，本类只负责 Android 文件、授权与运行时重启协调。
 */
class FeatureSettingsController(
    context: Context,
    private val preferences: AppPreferences,
    private val engineHost: EngineHost,
    private val scope: CoroutineScope,
) {
    private val app = context.applicationContext
    private val resolver: ContentResolver = app.contentResolver
    private val deviceAccess = DeviceStorageAccess(app)

    /** Android 11+ 才提供全盘读取；旧系统只保留工作区与白名单两档，避免 legacy 存储把 Android/data 一并暴露。 */
    val fullAccessSupported: Boolean = PhoneStorage.supportsFullRead(Build.VERSION.SDK_INT)

    // 旧版本/旧系统遗留的 FULL_DEVICE 在本机不支持时回退到仅工作区，避免界面打勾却实际不挂载的假状态。
    private val _fileAccessMode = MutableStateFlow(
        if (preferences.agentFileAccessMode == AgentFileAccessMode.FULL_DEVICE && !fullAccessSupported) {
            preferences.agentFileAccessMode = AgentFileAccessMode.WORKSPACE_ONLY
            AgentFileAccessMode.WORKSPACE_ONLY
        } else preferences.agentFileAccessMode,
    )
    val fileAccessMode: StateFlow<AgentFileAccessMode> = _fileAccessMode.asStateFlow()

    private val _selectedFiles = MutableStateFlow(SelectedFilesCodec.decode(preferences.selectedFilesJson))
    val selectedFiles: StateFlow<List<SelectedFileEntry>> = _selectedFiles.asStateFlow()

    /** 当前确实存在于 guest 白名单目录里的副本路径；引用文件列表只提供这些，避免把导入失败的路径发给 Agent。 */
    private val _materializedSelectedPaths = MutableStateFlow<Set<String>>(emptySet())
    val materializedSelectedPaths: StateFlow<Set<String>> = _materializedSelectedPaths.asStateFlow()

    private val _selectedFilesBusy = MutableStateFlow(false)
    val selectedFilesBusy: StateFlow<Boolean> = _selectedFilesBusy.asStateFlow()

    private val _selectedFilesMessage = MutableStateFlow<String?>(null)
    val selectedFilesMessage: StateFlow<String?> = _selectedFilesMessage.asStateFlow()

    private val _promptInjection = MutableStateFlow(preferences.promptInjection)
    val promptInjection: StateFlow<PromptInjectionSettings> = _promptInjection.asStateFlow()

    private val _uiScalePercent = MutableStateFlow(preferences.uiScalePercent)
    val uiScalePercent: StateFlow<Int> = _uiScalePercent.asStateFlow()

    private val _fullAccessGranted = MutableStateFlow(fullAccessSupported && deviceAccess.refresh().granted)
    val fullAccessGranted: StateFlow<Boolean> = _fullAccessGranted.asStateFlow()

    /** 全盘挂载或原生系统提示词已改，但当前 Agent 主机还是旧配置。 */
    private val _runtimeRestartPending = MutableStateFlow(false)
    val runtimeRestartPending: StateFlow<Boolean> = _runtimeRestartPending.asStateFlow()

    /** 仅当实际挂载目录变化时重启，运行中的任务结束后再切换。 */
    private val _switchingDirectory = MutableStateFlow(false)
    val switchingDirectory = _switchingDirectory.asStateFlow()
    private var mountPending = false

    internal fun observeWorkspaceMount(threads: ThreadRepository) {
        scope.launch {
            kotlinx.coroutines.flow.combine(threads.selectedProjectId, threads.projects, fileAccessMode,
                fullAccessGranted, engineHost.status) { id, projects, mode, granted, status ->
                if (status.phase != "running") return@combine false
                val desired = WorkspaceMount.expected(granted && mode == AgentFileAccessMode.FULL_DEVICE,
                    projects.find { granted && it.id == id })
                val active = WorkspaceMount.active
                desired != active && (active.path != null || desired.path == null ||
                    kotlinx.coroutines.withContext(Dispatchers.IO) { com.mio.data.workspace.readableWorkspace(desired.path) })
            }.distinctUntilChanged().collect { changed ->
                if (changed && !_runtimeRestartPending.value) {
                    requestRuntimeRestart(150L, mount = true)
                } else if (!changed && mountPending) {
                    restartDebounce?.cancel()
                    mountPending = false
                    _runtimeRestartPending.value = false
                }
            }
        }
    }

    var runtimeBusy: () -> Boolean = { false }
    private var restartDebounce: Job? = null
    private val guestCopyMutex = Mutex()

    init {
        scope.launch {
            engineHost.status.map { it.phase }.distinctUntilChanged().collect { phase ->
                if (phase == "running" || phase == "error") _switchingDirectory.value = false
                if (phase == "running") {
                    // 主机刚启动或在等待配置切换后重启完成：重新核对授权并补同步白名单副本。
                    refreshFullAccess()
                    // 若配置是在主机启动过程中改的，启动完成时仍是旧配置：这里补一次应用；有回复在跑则保留 pending。
                    if (_runtimeRestartPending.value && !runtimeBusy()) applyPendingRestart()
                    // 白名单副本只属于“仅读取选择文件”档：进入该档才物化，其它档清理残留，避免工作区档下还能读到白名单副本。
                    if (_fileAccessMode.value == AgentFileAccessMode.SELECTED_FILES) syncSelectedFiles() else clearGuestCopies()
                }
            }
        }
    }

    // ── 文件读取范围 ──────────────────────────────────────────────────────────────

    fun setFileAccessMode(mode: AgentFileAccessMode) {
        if (mode == AgentFileAccessMode.FULL_DEVICE && !fullAccessSupported) return
        val previous = _fileAccessMode.value
        if (previous == mode) {
            refreshFullAccess()
            return
        }
        preferences.agentFileAccessMode = mode
        _fileAccessMode.value = mode
        if (mode == AgentFileAccessMode.SELECTED_FILES) {
            scope.launch { syncSelectedFiles() }
        } else if (previous == AgentFileAccessMode.SELECTED_FILES) {
            scope.launch(Dispatchers.IO) { clearGuestCopies() }
        }
        if (fullAccessSupported && fileModeRequiresRuntimeRestart(previous, mode) && engineHost.status.value.running) {
            requestRuntimeRestart()
        }
    }

    fun refreshFullAccess(): Boolean {
        val was = _fullAccessGranted.value
        val now = fullAccessSupported && deviceAccess.refresh().granted
        _fullAccessGranted.value = now
        if (was != now && fullAccessSupported && _fileAccessMode.value == AgentFileAccessMode.FULL_DEVICE && engineHost.status.value.running) {
            requestRuntimeRestart()
        }
        return now
    }

    fun openFullAccessSettings(): Boolean = deviceAccess.openAllFilesAccessSettings()

    /** 全盘读取只有在用户授权“所有文件访问”后才真正挂载；界面的状态说明与运行时使用同一判断。 */
    fun fullAccessActive(): Boolean = fullAccessSupported && _fileAccessMode.value == AgentFileAccessMode.FULL_DEVICE && _fullAccessGranted.value

    fun addSelectedFiles(uris: List<Uri>) {
        if (uris.isEmpty() || _selectedFilesBusy.value) return
        scope.launch {
            _selectedFilesBusy.value = true
            _selectedFilesMessage.value = null
            val existingUris = _selectedFiles.value.map { it.uri }.toMutableSet()
            val result = runCatching {
                withContext(Dispatchers.IO) { guestCopyMutex.withLock { importSelectedFiles(uris, existingUris) } }
            }
                .getOrElse { error -> ImportResult(emptyList(), uris.size, 0, emptySet(), error.message ?: "导入失败") }
            if (result.entries.isNotEmpty()) {
                val merged = (_selectedFiles.value + result.entries).distinctBy { it.id }
                _selectedFiles.value = merged
                preferences.selectedFilesJson = SelectedFilesCodec.encode(merged)
                if (result.materialized.isNotEmpty()) _materializedSelectedPaths.value += result.materialized
            }
            _selectedFilesBusy.value = false
            val modeHint = if (_fileAccessMode.value == AgentFileAccessMode.SELECTED_FILES) "设备原文件不会被修改" else "切到“仅读取选择文件”时复制进运行环境"
            val duplicateHint = if (result.duplicates > 0) "，${result.duplicates} 个已在白名单中" else ""
            _selectedFilesMessage.value = when {
                result.failed == 0 && result.entries.isNotEmpty() -> "已加入白名单 ${result.entries.size} 个文件$duplicateHint（$modeHint）"
                result.failed == 0 -> "这 ${result.duplicates} 个文件已在白名单中"
                result.entries.isEmpty() -> "添加失败：${result.lastError ?: "无法读取所选文件"}"
                else -> "已添加 ${result.entries.size} 个$duplicateHint，${result.failed} 个失败：${result.lastError ?: "无法读取"}"
            }
        }
    }

    fun removeSelectedFile(id: String) {
        val entry = _selectedFiles.value.firstOrNull { it.id == id } ?: return
        val rest = _selectedFiles.value.filterNot { it.id == id }
        _selectedFiles.value = rest
        _materializedSelectedPaths.value = _materializedSelectedPaths.value - entry.guestPath
        preferences.selectedFilesJson = SelectedFilesCodec.encode(rest)
        scope.launch(Dispatchers.IO) {
            runCatching { guestCopyMutex.withLock { deleteGuestCopy(entry) } }
            // 同一 URI 不允许重复登记；释放前仍再检查一次，避免未来去重规则变化时误撤其它条目的持久授权。
            if (rest.none { it.uri == entry.uri }) {
                runCatching { resolver.releasePersistableUriPermission(Uri.parse(entry.uri), Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            }
        }
        _selectedFilesMessage.value = "已移除白名单文件：${entry.name}"
    }

    fun clearSelectedFilesMessage() {
        _selectedFilesMessage.value = null
    }

    private suspend fun syncSelectedFiles() {
        guestCopyMutex.withLock {
            if (_fileAccessMode.value != AgentFileAccessMode.SELECTED_FILES) return
            val current = _selectedFiles.value
            if (current.isEmpty()) {
                _materializedSelectedPaths.value = emptySet()
                return
            }
            val rootfs = GuestFiles.rootfs(app)
            if (!rootfs.isDirectory) {
                _selectedFilesMessage.value = "运行环境尚未就绪：Agent 主机启动后会自动导入白名单文件"
                return
            }
            val available = LinkedHashSet<String>()
            val failedNames = LinkedHashMap<String, String>()
            val copiedSizes = LinkedHashMap<String, Long>()
            withContext(Dispatchers.IO) {
                current.forEach { entry ->
                    val dest = guestCopy(entry)
                    val sourceSize = querySize(Uri.parse(entry.uri))
                    if (dest.isFile && (sourceSize == null || dest.length() == sourceSize)) {
                        available += entry.guestPath
                        return@forEach
                    }
                    val copied = runCatching { copyUri(entry.uri, dest) }.getOrNull()
                    if (copied == null) {
                        failedNames[entry.guestPath] = entry.name
                        return@forEach
                    }
                    available += entry.guestPath
                    copiedSizes[entry.guestPath] = copied
                }
            }
            // 复制大文件期间用户可能移除了条目或切走了档位：只按最新列表合并，绝不把旧快照写回。
            val latest = _selectedFiles.value
            val latestPaths = latest.map { it.guestPath }.toSet()
            val snapshotPaths = current.map { it.guestPath }.toSet()
            val concurrentlyAdded = _materializedSelectedPaths.value.filter { it in latestPaths && it !in snapshotPaths }
            _materializedSelectedPaths.value = if (_fileAccessMode.value == AgentFileAccessMode.SELECTED_FILES) {
                concurrentlyAdded.toSet() + available.filter { it in latestPaths }
            } else emptySet()
            val failedStill = failedNames.filterKeys { it in latestPaths }
            if (failedStill.isNotEmpty()) {
                val names = failedStill.values.toList()
                val shown = names.take(3).joinToString("、")
                val more = if (names.size > 3) " 等" else ""
                _selectedFilesMessage.value = "有 ${names.size} 个白名单文件无法导入运行环境：$shown$more；请重新添加文件或移除条目"
            }
            val mergedLatest = latest.map { entry ->
                copiedSizes[entry.guestPath]?.let { entry.copy(sizeBytes = it) } ?: entry
            }
            if (mergedLatest != latest) {
                _selectedFiles.value = mergedLatest
                preferences.selectedFilesJson = SelectedFilesCodec.encode(mergedLatest)
            }
        }
    }

    private fun importSelectedFiles(uris: List<Uri>, seenUris: MutableSet<String>): ImportResult {
        // 非“仅读取选择文件”档只登记 URI 元数据，等真正切到该档再复制；避免其它档运行环境里留下可读副本。
        val materialize = _fileAccessMode.value == AgentFileAccessMode.SELECTED_FILES
        val rootfs = GuestFiles.rootfs(app)
        val directory = if (materialize) {
            check(rootfs.isDirectory) { "运行环境尚未安装，暂时无法导入白名单文件" }
            File(rootfs, SelectedFilesGuestDir.removePrefix("/")).also {
                if (!it.isDirectory && !it.mkdirs()) error("无法创建白名单目录")
            }
        } else null
        val entries = ArrayList<SelectedFileEntry>()
        val materialized = LinkedHashSet<String>()
        var failed = 0
        var duplicates = 0
        var lastError: String? = null
        uris.forEach { uri ->
            try {
                val raw = uri.toString()
                if (!seenUris.add(raw)) {
                    duplicates++
                    return@forEach
                }
                try {
                    resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                } catch (error: SecurityException) {
                    throw IllegalStateException("系统未授予持久读取权限，请换一个文件来源重试", error)
                }
                val (name, declaredSize) = queryMeta(uri)
                val id = UUID.randomUUID().toString().replace("-", "").take(12)
                val storedName = selectedFileStoredName(id, name)
                val copied = directory?.let { copyUri(uri.toString(), File(it, storedName)) }
                val guestPath = "$SelectedFilesGuestDir/$storedName"
                if (copied != null && copied >= 0L) materialized += guestPath
                entries += SelectedFileEntry(
                    id = id,
                    uri = raw,
                    name = name,
                    guestPath = guestPath,
                    sizeBytes = if (copied != null && copied > 0L) copied else declaredSize ?: 0L,
                )
            } catch (error: Exception) {
                // 失败的文件从 seenUris 撤销占用，避免同批后面的重复 URI 被误判为“已在白名单”。
                runCatching { seenUris.remove(uri.toString()) }
                failed++
                lastError = error.message ?: error.javaClass.simpleName
            }
        }
        return ImportResult(entries, failed, duplicates, materialized, lastError)
    }

    private fun queryMeta(uri: Uri): Pair<String, Long?> {
        var name: String? = null
        var size: Long? = null
        runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIndex >= 0 && !cursor.isNull(nameIndex)) name = cursor.getString(nameIndex)
                    if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) size = cursor.getLong(sizeIndex)
                }
            }
        }
        return (name?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "file") to size
    }

    private fun querySize(uri: Uri): Long? = runCatching { queryMeta(uri).second }.getOrNull()

    private fun copyUri(uri: String, destination: File): Long {
        destination.parentFile?.mkdirs()
        val input = resolver.openInputStream(Uri.parse(uri)) ?: error("无法打开所选文件")
        input.use { source ->
            destination.outputStream().use { output -> source.copyTo(output) }
        }
        return destination.length()
    }

    private fun guestCopy(entry: SelectedFileEntry): File =
        File(GuestFiles.rootfs(app), entry.guestPath.removePrefix("/"))

    private fun deleteGuestCopy(entry: SelectedFileEntry) {
        val directory = File(GuestFiles.rootfs(app), SelectedFilesGuestDir.removePrefix("/")).canonicalFile
        val target = guestCopy(entry).canonicalFile
        if (target.path == directory.path || target.path.startsWith(directory.path + File.separator)) {
            runCatching { if (target.isFile) target.delete() }
        }
    }

    /** 离开“仅读取选择文件”档或启动在其它档时删除所有白名单副本；原始 URI 与白名单条目保留，切回时再导入。 */
    private suspend fun clearGuestCopies() {
        guestCopyMutex.withLock {
            // 快速切走又切回“仅读取选择文件”时，可能先排队了清理再排队同步；拿到锁时已回到该档就不能清掉刚导入的副本。
            if (_fileAccessMode.value == AgentFileAccessMode.SELECTED_FILES) return
            val rootfs = GuestFiles.rootfs(app)
            if (!rootfs.isDirectory) return
            _materializedSelectedPaths.value = emptySet()
            val directory = File(rootfs, SelectedFilesGuestDir.removePrefix("/"))
            if (!directory.isDirectory) return
            runCatching { directory.listFiles()?.forEach { file -> if (file.isFile) file.delete() } }
        }
    }

    // ── 提示词注入 ────────────────────────────────────────────────────────────────

    fun setPromptInjection(settings: PromptInjectionSettings) {
        val previous = _promptInjection.value
        val next = settings.copy(
            perTurnText = settings.perTurnText.take(MaxPromptChars),
            nativeText = settings.nativeText.take(MaxPromptChars),
        )
        preferences.promptInjection = next
        _promptInjection.value = next
        if (previous.effectiveNative != next.effectiveNative && engineHost.status.value.running) {
            // 原生提示词是逐字编辑的：开关变化立即重启；连续输入时等停顿后再重启，避免每敲一个字就重启主机。
            val toggleChanged = previous.nativeEnabled != next.nativeEnabled
            requestRuntimeRestart(debounceMillis = if (toggleChanged) 0L else NativePromptRestartDebounceMillis)
        }
    }

    // ── 整体界面缩放 ──────────────────────────────────────────────────────────────

    fun setUiScalePercent(percent: Int) {
        val next = UiScalePolicy.clamp(percent)
        preferences.uiScalePercent = next
        _uiScalePercent.value = next
    }

    // ── 运行时重启协调 ────────────────────────────────────────────────────────────

    /**
     * 修改了只在 Agent 主机启动时读取的配置（全盘挂载、原生系统提示词）：
     * 空闲时立即重启一次；有回复在跑时记下来，等回合结束由 [applyPendingRestart] 自动应用。
     */
    private fun requestRuntimeRestart(debounceMillis: Long = 0L, mount: Boolean = false) {
        mountPending = mount
        _runtimeRestartPending.value = true
        restartDebounce?.cancel()
        if (debounceMillis > 0L) {
            restartDebounce = scope.launch {
                delay(debounceMillis)
                applyPendingRestart()
            }
        } else {
            applyPendingRestart()
        }
    }

    /** 空闲且有待应用配置时重启主机；由设置修改、回合结束或主机进入运行态时调用。 */
    fun applyPendingRestart() {
        if (!_runtimeRestartPending.value || runtimeBusy()) return
        if (engineHost.status.value.phase != "running") return
        _runtimeRestartPending.value = false
        _switchingDirectory.value = mountPending
        mountPending = false
        engineHost.restart()
    }

    private data class ImportResult(
        val entries: List<SelectedFileEntry>,
        val failed: Int,
        val duplicates: Int,
        val materialized: Set<String>,
        val lastError: String?,
    )

    private companion object {
        const val SelectedFilesGuestDir = "/root/.deskone/selected-files"
        const val MaxPromptChars = 20_000
        const val NativePromptRestartDebounceMillis = 1_400L
    }
}
