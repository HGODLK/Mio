package com.mio.ui.storage

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.animation.animateColorAsState
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SdStorage
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.mio.AppGraph
import com.mio.core.model.Project
import com.mio.data.storage.DeviceCrumb
import com.mio.data.storage.DeviceEntry
import com.mio.data.storage.DeviceGrantRoute
import com.mio.data.storage.DeviceLocation
import com.mio.data.storage.DevicePathPolicy
import com.mio.data.storage.DeviceRootKind
import com.mio.motion.deskTween
import com.mio.motion.retainedSwitch
import com.mio.theme.DeskType
import com.mio.theme.LocalDeskPalette
import com.mio.ui.components.DeskIconButton
import com.mio.ui.components.DeskModalDialog
import com.mio.ui.settings.SettingsChoice
import com.mio.ui.settings.SettingsField
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * 设备文件夹入口的统一流程：未授权先展示权限说明，已授权再进入目录选择器。
 * 监听 ON_RESUME，从系统授权页返回后重新查询权限并在已授权时自动进入选择器；启动时不主动跳转设置。
 */
@Composable
internal fun DeviceWorkspaceFlow(
    graph: AppGraph,
    onClose: () -> Unit,
    onBound: (Project) -> Unit = {},
    onBrowse: ((String) -> Unit)? = null,
    embedded: Boolean = false,
    onSystemPick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val access by graph.workspaceManager.deviceAccessState.collectAsState()
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) graph.workspaceManager.refreshDeviceAccess()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(Unit) { graph.workspaceManager.refreshDeviceAccess() }
    if (access.granted) {
        DeviceFolderPicker(
            graph = graph,
            onDismiss = onClose,
            onBound = onBound,
            onBrowse = onBrowse,
            embedded = embedded,
            onSystemPick = onSystemPick,
            modifier = modifier,
        )
    } else if (embedded) {
        InlineDeviceAccessCard(graph = graph, onClose = onClose, onSystemPick = onSystemPick, modifier = modifier)
    } else {
        StoragePermissionDialog(graph = graph, onDismiss = onClose)
    }
}

/**
 * 侧栏内部页使用的授权说明：不弹窗，保留与系统授权页的返回联动；
 * 未授权时也可直接改用系统选择文件夹并自动取名。
 */
@Composable
private fun InlineDeviceAccessCard(
    graph: AppGraph,
    onClose: () -> Unit,
    onSystemPick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val palette = LocalDeskPalette.current
    val access by graph.workspaceManager.deviceAccessState.collectAsState()
    val lifecycleOwner = LocalLifecycleOwner.current
    var attempted by remember { mutableStateOf(false) }
    var returnedWithoutGrant by remember { mutableStateOf(false) }
    var actionError by remember { mutableStateOf<String?>(null) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                graph.workspaceManager.refreshDeviceAccess()
                if (attempted) returnedWithoutGrant = true
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val runtimeLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        attempted = true
        graph.workspaceManager.refreshDeviceAccess()
        if (result.values.none { it }) returnedWithoutGrant = true
    }

    fun requestAccess() {
        actionError = null
        returnedWithoutGrant = false
        attempted = true
        when (access.route) {
            DeviceGrantRoute.RUNTIME_PERMISSIONS -> {
                if (access.runtimePermissions.isNotEmpty()) {
                    runtimeLauncher.launch(access.runtimePermissions.toTypedArray())
                } else {
                    actionError = "当前系统无法请求存储权限，请改用“通过系统选择文件夹”。"
                }
            }
            DeviceGrantRoute.ALL_FILES_ACCESS_SETTINGS -> {
                if (!graph.workspaceManager.openDeviceAccessSettings()) {
                    actionError = "无法打开系统授权页面，请在系统设置中为 Mio 开启“所有文件访问权限”，或改用“通过系统选择文件夹”。"
                }
            }
            DeviceGrantRoute.NONE -> Unit
        }
    }

    Column(
        modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("访问设备文件", color = palette.textPrimary, fontSize = DeskType.title, fontWeight = FontWeight.SemiBold)
        Text(
            "允许 Mio 浏览设备共享存储中的文件，并将选择的文件夹作为工作区使用。",
            color = palette.textSecondary,
            fontSize = DeskType.caption,
            lineHeight = 18.sp,
        )
        if (access.restrictedByScopedStorage) {
            Text(
                "当前系统未启用旧版存储访问，文件路径方式可能无法浏览设备目录，建议改用系统选择文件夹。",
                color = palette.approval,
                fontSize = DeskType.caption,
                lineHeight = 18.sp,
            )
        }
        actionError?.let { Text(it, color = palette.danger, fontSize = DeskType.caption, lineHeight = 18.sp) }
        if (returnedWithoutGrant && !access.granted) {
            Text("尚未获得授权。可再次前往授权，或先使用系统选择文件夹。", color = palette.approval, fontSize = DeskType.caption, lineHeight = 18.sp)
        }
        if (onSystemPick != null) SettingsChoice("通过系统选择文件夹", false, onSystemPick, Modifier.fillMaxWidth())
        SettingsChoice("前往授权", true, ::requestAccess, Modifier.fillMaxWidth())
        SettingsChoice("返回", false, onClose, Modifier.fillMaxWidth())
    }
}

/**
 * 设备文件夹选择器：入口列表、层级浏览、面包屑、返回上一级、新建文件夹、隐藏文件开关与“当前目录作为工作区”。
 * 所有目录 IO 通过 WorkspaceManagerController 在 IO 调度器执行，LaunchedEffect 切换目录时自动取消旧请求；
 * 组合期不访问文件系统。选定目录后由控制器按访问权限选择直连或工作副本。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun DeviceFolderPicker(
    graph: AppGraph,
    onDismiss: () -> Unit,
    onBound: (Project) -> Unit = {},
    onBrowse: ((String) -> Unit)? = null,
    embedded: Boolean = false,
    onSystemPick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val palette = LocalDeskPalette.current
    val scope = rememberCoroutineScope()
    val listFocus = remember { FocusRequester() }

    var locations by remember { mutableStateOf<List<DeviceLocation>>(emptyList()) }
    var selectedLocation by remember { mutableStateOf<String?>(null) }
    var locating by remember { mutableStateOf(true) }
    var locationsError by remember { mutableStateOf<String?>(null) }
    var currentPath by remember {
        val initial = graph.workspace.currentProject()?.guestPath
        mutableStateOf(initial?.takeIf { onBrowse != null && DevicePathPolicy.isDirectPath(it) })
    }
    var volumeRoot by remember { mutableStateOf("") }
    var rootLabel by remember { mutableStateOf("内部存储") }
    var crumbs by remember { mutableStateOf<List<DeviceCrumb>>(emptyList()) }
    var parentPath by remember { mutableStateOf<String?>(null) }
    var entries by remember { mutableStateOf<List<DeviceEntry>>(emptyList()) }
    var canWrite by remember { mutableStateOf(true) }
    var selectedPath by remember { mutableStateOf<String?>(null) }
    var showHidden by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var reloadToken by remember { mutableStateOf(0) }
    var creatingFolder by remember { mutableStateOf(false) }
    var newFolderName by remember { mutableStateOf("") }
    var folderError by remember { mutableStateOf<String?>(null) }
    var creating by remember { mutableStateOf(false) }
    var binding by remember { mutableStateOf(false) }
    var bindError by remember { mutableStateOf<String?>(null) }
    // 进入子目录记 1、返回上级记 -1，仅用于目录切换时交叉淡化的方向，不参与业务状态。
    var navDirection by remember { mutableStateOf(0) }

    // 入口探测：内部存储、下载、文档、图片、视频以及存在时的 SD 卡。
    LaunchedEffect(reloadToken) {
        locating = true
        locationsError = null
        val list = try {
            graph.workspaceManager.deviceEntries()
        } catch (error: CancellationException) {
            // 取消不能当作读取失败提示。
            throw error
        } catch (error: Exception) {
            locations = emptyList()
            locationsError = error.message ?: "读取设备存储入口失败"
            locating = false
            return@LaunchedEffect
        }
        locations = list
        if (list.none { it.path == selectedLocation }) selectedLocation = list.firstOrNull()?.path
        if (list.isEmpty()) {
            locationsError = "没有可访问的存储位置，请检查设备存储权限，或改用“通过系统选择文件夹”。"
        }
        locating = false
    }

    // 单层目录读取：键变化时 LaunchedEffect 取消旧协程，仓库在 IO 枚举循环中检查取消。
    LaunchedEffect(currentPath, showHidden, reloadToken) {
        val path = currentPath ?: return@LaunchedEffect
        loading = true
        loadError = null
        val result = graph.workspaceManager.listDeviceDirectory(path, showHidden)
        result.onSuccess { listing ->
            currentPath = listing.path
            volumeRoot = listing.volumeRoot
            rootLabel = listing.rootLabel
            crumbs = listing.breadcrumbs
            parentPath = listing.parent
            canWrite = listing.canWrite
            entries = listing.entries
            selectedPath = selectedPath?.takeIf { selected -> listing.entries.any { it.path == selected } }

        }.onFailure { error ->
            entries = emptyList()
            selectedPath = null
            loadError = error.message ?: "读取目录失败"
        }
        loading = false
    }

    LaunchedEffect(currentPath) {
        if (currentPath != null) runCatching { listFocus.requestFocus() }
    }
    LaunchedEffect(Unit) {
        runCatching { listFocus.requestFocus() }
    }
    LaunchedEffect(locating) {
        if (!locating && currentPath == null) runCatching { listFocus.requestFocus() }
    }

    fun enter(path: String, root: String, label: String) {
        val normalizedPath = DevicePathPolicy.normalize(path)
        val normalizedRoot = DevicePathPolicy.normalize(root)
        val from = currentPath
        navDirection = when {
            from == null -> 1
            else -> if (normalizedPath.count { it == '/' } >= from.count { it == '/' }) 1 else -1
        }
        currentPath = normalizedPath
        volumeRoot = normalizedRoot
        rootLabel = label
        crumbs = DevicePathPolicy.breadcrumbs(label, normalizedRoot, normalizedPath)
        parentPath = DevicePathPolicy.parentOf(normalizedPath, normalizedRoot)
        // 先进入读取态，切换过渡期间保留旧目录画面，读完再交叉淡化到新目录。
        loading = true
        entries = emptyList()
        selectedPath = null
        loadError = null
        bindError = null
        creatingFolder = false
        newFolderName = ""
        folderError = null
    }

    fun openLocation(location: DeviceLocation) = enter(location.path, location.volumeRoot, location.rootLabel)

    fun goUp() {
        val parent = parentPath ?: return
        navDirection = -1
        enter(parent, volumeRoot, rootLabel)
    }

    fun backToLocations() {
        navDirection = -1
        currentPath = null
        loading = false
        entries = emptyList()
        selectedPath = null
        loadError = null
        bindError = null
        creatingFolder = false
        newFolderName = ""
        folderError = null
    }

    fun createFolder() {
        val parent = currentPath ?: return
        if (creating) return
        val name = newFolderName.trim()
        if (name.isEmpty()) {
            folderError = "请输入文件夹名称"
            return
        }
        creating = true
        folderError = null
        scope.launch {
            graph.workspaceManager.createDeviceFolder(parent, name)
                .onSuccess { created ->
                    creatingFolder = false
                    newFolderName = ""
                    selectedPath = created
                    reloadToken++
                    graph.shell.showToast("已新建文件夹 ${created.substringAfterLast('/')}")
                }
                .onFailure { error -> folderError = error.message ?: "新建文件夹失败" }
            creating = false
        }
    }

    val selectedEntry = entries.firstOrNull { it.path == selectedPath && it.isDirectory }
    val target = folderTarget(currentPath, selectedEntry?.path)

    fun bindCurrent() {
        val path = target ?: return
        if (binding || loading || loadError != null) return
        if (onBrowse != null) {
            runCatching { onBrowse(path) }.onFailure { bindError = it.message ?: "无法打开目录" }
            return
        }
        binding = true
        bindError = null
        runCatching { graph.workspaceManager.setDeviceWorkspace(path) }
            .onSuccess { project ->
                binding = false
                onBound(project)
            }
            .onFailure { error ->
                binding = false
                bindError = error.message ?: "无法将当前目录设为工作区"
            }
    }

    fun moveSelection(delta: Int) {
        val directories = entries.filter { it.isDirectory }
        if (directories.isEmpty()) return
        val index = directories.indexOfFirst { it.path == selectedPath }
        val next = if (index < 0) 0 else (index + delta).coerceIn(0, directories.lastIndex)
        selectedPath = directories[next].path
    }

    fun moveLocationSelection(delta: Int) {
        if (locations.isEmpty()) return
        val index = locations.indexOfFirst { it.path == selectedLocation }
        val next = if (index < 0) 0 else (index + delta).coerceIn(0, locations.lastIndex)
        selectedLocation = locations[next].path
    }

    val autoName = target?.takeIf { onBrowse == null }?.let { DevicePathPolicy.displayName(it) }
    val confirmLabel = when {
        binding -> "正在创建工作区…"
        onBrowse != null -> if (selectedEntry != null) "打开选中文件夹" else "打开当前目录"
        selectedEntry != null -> "选中文件夹作为工作区"
        else -> "当前目录作为工作区"
    }

    val content: @Composable (onCancel: () -> Unit) -> Unit = { onCancel ->
        Column(
            Modifier.fillMaxWidth().then(if (embedded) Modifier.fillMaxSize() else Modifier),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (!embedded) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        if (onBrowse != null) "切换浏览目录" else "打开设备文件夹",
                        color = palette.textPrimary, fontSize = DeskType.title, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                    )
                    if (currentPath != null) {
                        DeskIconButton(Icons.Rounded.ArrowBack, "返回存储入口", { backToLocations() }, size = 28.dp, iconSize = 16.dp)
                        DeskIconButton(Icons.Rounded.ArrowUpward, "返回上一级", { goUp() }, enabled = parentPath != null, size = 28.dp, iconSize = 16.dp)
                    }
                    DeskIconButton(Icons.Rounded.Refresh, "重新读取", { reloadToken++ }, size = 28.dp, iconSize = 16.dp)
                }
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.End) {
                    if (currentPath != null) {
                        DeskIconButton(Icons.Rounded.ArrowBack, "返回存储入口", { backToLocations() }, size = 28.dp, iconSize = 16.dp)
                        DeskIconButton(Icons.Rounded.ArrowUpward, "返回上一级", { goUp() }, enabled = parentPath != null, size = 28.dp, iconSize = 16.dp)
                    }
                    DeskIconButton(Icons.Rounded.Refresh, "重新读取", { reloadToken++ }, size = 28.dp, iconSize = 16.dp)
                }
            }
            Text(
                if (onBrowse != null) "仅切换文件树目录，编辑将直接写入原文件。"
                else "开启全盘访问后，可直连的目录会直接修改原文件。其他目录使用同步副本。",
                color = palette.textSecondary, fontSize = DeskType.detail, lineHeight = 20.sp,
            )

            if (currentPath != null) {
                // 面包屑：点击任意上级返回对应目录；当前目录高亮不可点。
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    crumbs.forEachIndexed { index, crumb ->
                        if (index > 0) Text("›", color = palette.textMuted, fontSize = DeskType.caption)
                        val last = index == crumbs.lastIndex
                        Text(
                            crumb.label,
                            color = if (last) palette.textPrimary else palette.accent,
                            fontSize = DeskType.caption,
                            fontWeight = if (last) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable(enabled = !last) { enter(crumb.path, volumeRoot, rootLabel) }
                                .padding(horizontal = 5.dp, vertical = 3.dp),
                        )
                    }
                }
                if (embedded) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            SettingsChoice("显示隐藏文件", showHidden, { showHidden = !showHidden }, Modifier.weight(1f))
                            SettingsChoice("新建文件夹", false, { creatingFolder = !creatingFolder; newFolderName = ""; folderError = null }, Modifier.weight(1f))
                        }
                        if (!canWrite && !loading && loadError == null) {
                            Text(
                                "只读：无法在此新建文件夹或写回改动",
                                color = palette.approval, fontSize = DeskType.caption,
                                maxLines = 2, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                } else {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SettingsChoice("显示隐藏文件", showHidden, { showHidden = !showHidden })
                        SettingsChoice("新建文件夹", false, { creatingFolder = !creatingFolder; newFolderName = ""; folderError = null })
                        if (!canWrite && !loading && loadError == null) {
                            Text(
                                "只读：无法在此新建文件夹或写回改动",
                                color = palette.approval, fontSize = DeskType.caption,
                                maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
                if (creatingFolder) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SettingsField(
                                label = "文件夹名称",
                                value = newFolderName,
                                onValueChange = { newFolderName = it.take(80); folderError = null },
                                modifier = Modifier.weight(1f).onPreviewKeyEvent { event ->
                                    if (event.type == KeyEventType.KeyDown && event.key == Key.Enter) {
                                        createFolder()
                                        true
                                    } else {
                                        false
                                    }
                                },
                            )
                            SettingsChoice("创建", true, ::createFolder, enabled = !creating && newFolderName.isNotBlank())
                            SettingsChoice("取消", false, { creatingFolder = false; folderError = null })
                        }
                        folderError?.let { Text(it, color = palette.danger, fontSize = DeskType.caption, lineHeight = 18.sp) }
                    }
                }
            }

            Box(
                Modifier.fillMaxWidth().weight(1f, fill = false)
                    // 目录切换用旧画面交叉淡化，方向跟随进入/返回；同一目录内的加载与刷新不重播。
                    .retainedSwitch(
                        target = currentPath ?: "",
                        ready = if (currentPath == null) !locating else !loading,
                        direction = navDirection,
                    )
                    .focusRequester(listFocus)
                    .onPreviewKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        if (currentPath == null) {
                            if (locating || locations.isEmpty()) return@onPreviewKeyEvent false
                            when (event.key) {
                                Key.DirectionDown -> { moveLocationSelection(1); true }
                                Key.DirectionUp -> { moveLocationSelection(-1); true }
                                Key.Enter -> {
                                    locations.firstOrNull { it.path == selectedLocation }?.let(::openLocation)
                                    true
                                }
                                else -> false
                            }
                        } else {
                            when {
                                // Alt+← 返回上一级（到卷根后不再向上）。
                                event.isAltPressed && event.key == Key.DirectionLeft -> {
                                    goUp()
                                    true
                                }
                                event.isCtrlPressed || event.isShiftPressed -> false
                                // Enter 进入当前选中的文件夹。
                                event.key == Key.Enter -> {
                                    entries.firstOrNull { it.path == selectedPath && it.isDirectory }
                                        ?.let { enter(it.path, volumeRoot, rootLabel) }
                                    true
                                }
                                event.key == Key.DirectionDown -> {
                                    moveSelection(1)
                                    true
                                }
                                event.key == Key.DirectionUp -> {
                                    moveSelection(-1)
                                    true
                                }
                                else -> false
                            }
                        }
                    }
                    .focusable(),
            ) {
                when {
                    currentPath == null -> when {
                        locating -> Box(Modifier.fillMaxWidth().heightIn(min = 140.dp), contentAlignment = Alignment.Center) {
                            Text("正在查找存储位置…", color = palette.textMuted, fontSize = DeskType.caption)
                        }
                        locationsError != null -> Column(
                            Modifier.fillMaxWidth().padding(vertical = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(locationsError.orEmpty(), color = palette.danger, fontSize = DeskType.caption, lineHeight = 18.sp)
                            SettingsChoice("重试", false, { reloadToken++ })
                        }
                        else -> LazyColumn(Modifier.fillMaxWidth()) {
                            items(locations, key = { it.kind.name + ":" + it.path }) { location ->
                                DeviceLocationRow(location, selected = location.path == selectedLocation) {
                                    selectedLocation = location.path
                                    runCatching { listFocus.requestFocus() }
                                    openLocation(location)
                                }
                            }
                        }
                    }
                    loading -> Box(Modifier.fillMaxWidth().heightIn(min = 140.dp), contentAlignment = Alignment.Center) {
                        Text("正在读取目录…", color = palette.textMuted, fontSize = DeskType.caption)
                    }
                    loadError != null -> Column(
                        Modifier.fillMaxWidth().padding(vertical = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(loadError.orEmpty(), color = palette.danger, fontSize = DeskType.caption, lineHeight = 18.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SettingsChoice("返回存储入口", false, { backToLocations() })
                            SettingsChoice("重试", false, { reloadToken++ })
                        }
                    }
                    entries.isEmpty() -> Box(Modifier.fillMaxWidth().heightIn(min = 120.dp), contentAlignment = Alignment.Center) {
                        Text("此文件夹为空", color = palette.textMuted, fontSize = DeskType.caption)
                    }
                    else -> LazyColumn(Modifier.fillMaxWidth()) {
                        items(entries, key = { it.path }) { entry ->
                            DeviceEntryRow(
                                entry = entry,
                                selected = entry.path == selectedPath,
                                onClick = {
                                    selectedPath = entry.path.takeUnless { it == selectedPath }
                                    runCatching { listFocus.requestFocus() }
                                },
                                onDoubleClick = { if (entry.isDirectory) enter(entry.path, volumeRoot, rootLabel) },
                                onEnter = { if (entry.isDirectory) enter(entry.path, volumeRoot, rootLabel) },
                            )
                        }
                    }
                }
            }

            bindError?.let { Text(it, color = palette.danger, fontSize = DeskType.caption, lineHeight = 18.sp) }
            Text(
                when {
                    currentPath == null -> "请选择存储位置"
                    selectedEntry != null -> "已选文件夹：${selectedEntry.name}（双击或 Enter 进入）"
                    else -> "当前目录：${DevicePathPolicy.displayName(currentPath.orEmpty())}"
                },
                color = palette.textMuted, fontSize = DeskType.caption, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            if (autoName != null) {
                Text(
                    "将自动命名为「$autoName」，创建后可在工作区管理中改名；已有同目录工作区会直接复用。",
                    color = palette.textMuted, fontSize = DeskType.caption, lineHeight = 18.sp,
                )
            }
            if (embedded) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (currentPath != null) {
                        SettingsChoice(
                            confirmLabel,
                            true,
                            ::bindCurrent,
                            enabled = !loading && !binding && loadError == null,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    if (onSystemPick != null) {
                        SettingsChoice("通过系统选择文件夹", false, onSystemPick, modifier = Modifier.fillMaxWidth())
                    }
                    SettingsChoice("取消", false, onCancel, modifier = Modifier.fillMaxWidth())
                }
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    if (currentPath != null) {
                        SettingsChoice(
                            confirmLabel,
                            true,
                            ::bindCurrent,
                            enabled = !loading && !binding && loadError == null,
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    if (onSystemPick != null) {
                        SettingsChoice("系统选择", false, onSystemPick)
                        Spacer(Modifier.width(8.dp))
                    }
                    SettingsChoice("取消", false, onCancel)
                }
            }
        }
    }

    if (embedded) {
        Box(modifier.fillMaxSize()) { content(onDismiss) }
    } else {
        DeskModalDialog(
            onDismissRequest = onDismiss,
            modifier = Modifier.widthIn(max = 760.dp).fillMaxWidth(0.9f).heightIn(max = 720.dp),
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) { close ->
            content(close)
        }
    }
}

@Composable
private fun DeviceLocationRow(location: DeviceLocation, selected: Boolean, onClick: () -> Unit) {
    val palette = LocalDeskPalette.current
    val background by animateColorAsState(if (selected) palette.accentSoft else Color.Transparent, deskTween(140), label = "设备位置选中")
    val icon = when (location.kind) {
        DeviceRootKind.INTERNAL -> Icons.Rounded.Smartphone
        DeviceRootKind.DOWNLOADS -> Icons.Rounded.Download
        DeviceRootKind.DOCUMENTS -> Icons.Rounded.Description
        DeviceRootKind.PICTURES -> Icons.Rounded.Image
        DeviceRootKind.MOVIES -> Icons.Rounded.Movie
        DeviceRootKind.MUMU, DeviceRootKind.SD_CARD -> Icons.Rounded.SdStorage
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
            .background(background)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = palette.accent)
        Column(Modifier.weight(1f)) {
            Text(location.label, color = palette.textPrimary, fontSize = DeskType.body, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(location.path, color = palette.textMuted, fontSize = DeskType.micro, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(Icons.Rounded.KeyboardArrowRight, null, Modifier.size(18.dp), tint = palette.textSecondary)
    }
}

/** 目录行：单击选中，双击进入；右侧箭头按钮方便触控进入，键盘 Enter 也可进入。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DeviceEntryRow(
    entry: DeviceEntry,
    selected: Boolean,
    onClick: () -> Unit,
    onDoubleClick: () -> Unit,
    onEnter: () -> Unit,
) {
    val palette = LocalDeskPalette.current
    val background by animateColorAsState(if (selected) palette.accentSoft else Color.Transparent, deskTween(140), label = "设备目录选中")
    Row(
        Modifier.fillMaxWidth().heightIn(min = 36.dp).clip(RoundedCornerShape(10.dp))
            .background(background)
            .combinedClickable(onClick = onClick, onDoubleClick = onDoubleClick)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        com.mio.ui.components.FileSymbol(entry.name, 18.dp, entry.isDirectory)
        Column(Modifier.weight(1f)) {
            Text(
                entry.name,
                color = if (entry.isDirectory) palette.textPrimary else palette.textSecondary,
                fontSize = DeskType.body, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (!entry.isDirectory) {
                Text(formatDeviceSize(entry.sizeBytes), color = palette.textMuted, fontSize = DeskType.micro, maxLines = 1)
            }
        }
        if (entry.isDirectory) {
            DeskIconButton(Icons.Rounded.KeyboardArrowRight, "进入 ${entry.name}", onEnter, size = 26.dp, iconSize = 16.dp)
        }
    }
}

private fun formatDeviceSize(bytes: Long): String = when {
    bytes < 0L -> ""
    bytes < 1024L -> "$bytes B"
    bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
    bytes < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    else -> String.format(Locale.US, "%.1f GB", bytes / (1024.0 * 1024.0 * 1024.0))
}

internal fun folderTarget(current: String?, selectedDirectory: String?): String? =
    current?.let { selectedDirectory ?: it }
