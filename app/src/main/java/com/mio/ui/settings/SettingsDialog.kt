package com.mio.ui.settings

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.rounded.Search
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mio.AppGraph
import com.mio.core.model.UiScalePolicy
import com.mio.motion.DeskPageHost
import com.mio.motion.SettingsTransitions
import com.mio.motion.deskTween
import com.mio.state.ProviderDraft
import com.mio.state.SettingsSection
import com.mio.theme.LocalDeskPalette
import com.mio.ui.LocalUiScalePercent
import com.mio.ui.ProvideUiScaleDensity
import com.mio.ui.components.DeskGlassDefaults
import com.mio.ui.components.DeskIconButton
import com.mio.ui.components.WindowGlass
import kotlinx.coroutines.launch

/**
 * 设置主窗口：平板双栏（左侧分类与搜索 + 右侧页面），手机单栏（设置首页分类列表 → 分类页 → 二级页）。
 * 主分类切换与二级页前进返回都经过可打断的页面动画，每个分类和二级页各自保留滚动位置；
 * 服务商编辑作为“模型服务”内的内嵌二级页，不叠加额外弹窗。
 */
@Composable
fun SettingsDialog(graph: AppGraph, fromLaunch: Boolean = false, onDismiss: () -> Unit) {
    val palette = LocalDeskPalette.current
    val shell by graph.shell.state.collectAsState()
    val progress = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    var closing by remember { mutableStateOf(false) }
    // 每个主分类、二级页与手机设置首页各自持有滚动状态，切换页面后回来仍停在原位置。
    val search = remember { SettingsSearchTarget() }
    val scrollMemory = remember { SettingsScrollMemory() }
    val initial = remember { initialSettingsRoute(shell.settingsSection, shell.detailRequest) }
    var route by remember { mutableStateOf(initial.route) }
    var runtimeLogsExpanded by remember { mutableStateOf(initial.expandLogs) }
    var query by remember { mutableStateOf("") }
    // 记录当前窗口是否双栏，供 Dialog 返回键决定“设置内返回”还是整体关闭。
    val wideLayout = remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { progress.animateTo(1f, deskTween(240)) }
    fun requestClose() {
        if (closing) return
        closing = true
        scope.launch {
            progress.animateTo(0f, deskTween(160))
            onDismiss()
        }
    }
    // 跨页深链（运行时失败横幅的“查看日志”、聊天模型选择器的“管理服务商”）。
    LaunchedEffect(shell.detailRequest) {
        when (val request = shell.detailRequest) {
            null -> Unit
            "runtime" -> {
                graph.shell.openSettings(SettingsSection.RUNTIME)
                route = SettingsRoute(SettingsSection.RUNTIME)
                runtimeLogsExpanded = true
                graph.shell.consumeDetailRequest()
            }
            "providers" -> {
                graph.shell.openSettings(SettingsSection.MODELS)
                route = SettingsRoute(SettingsSection.MODELS)
                graph.shell.consumeDetailRequest()
            }
            else -> graph.shell.consumeDetailRequest()
        }
    }

    Dialog(
        onDismissRequest = {
            // 返回键优先在设置内部逐级返回，只有不可再退时才整体关闭。
            val next = route.back(wideLayout.value)
            if (next != null) {
                route = next
                if (next.section == null) graph.shell.openSettings(SettingsSection.GENERAL)
            } else {
                requestClose()
            }
        },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        // Dialog 是独立窗口，自带 AndroidComposeView 会重置 LocalDensity；在内容最外层补回整体界面缩放。
        androidx.compose.runtime.CompositionLocalProvider(LocalSettingsSearchTarget provides search) {
            ProvideUiScaleDensity {
                com.mio.ui.components.FloatingWindowDim()
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    // 设置弹窗自身的宽窄阈值也按真实窗口尺寸判定：界面放大后不能突然从双栏切成单栏。
                    val scalePercent = LocalUiScalePercent.current
                    val realWidth = UiScalePolicy.unscaledDp(maxWidth.value, scalePercent).dp
                    val realHeight = UiScalePolicy.unscaledDp(maxHeight.value, scalePercent).dp
                    val wide = SettingsLayout.isWide(realWidth.value)
                    SideEffect { wideLayout.value = wide }
                    val cardWidth = if (wide) minOf(1040.dp, maxWidth * 0.92f) else maxWidth * 0.96f
                    val cardHeight = if (realHeight < 600.dp) maxHeight * 0.94f else maxHeight * 0.9f
                    val launchOffset = com.mio.ui.startup.setupButtonTop(maxHeight.value,
                        minOf(maxWidth.value / 245, maxHeight.value / 232, 2.12f)) + 23 - maxHeight.value / 2
                    val page = route.effectivePage(wide)
                    val selectedSection = page.section ?: SettingsCatalog.firstVisible()

                    fun onSelectSection(selected: SettingsSection) {
                        route = SettingsRoute(selected)
                        query = ""
                        graph.shell.openSettings(selected)
                    }
                    fun onOpenEntry(entry: SettingsSearchEntry) {
                        search.id = entry.id
                        route = SettingsRoute(entry.section, entry.detail)
                        if (entry.expandsLogs) runtimeLogsExpanded = true
                        query = ""
                        graph.shell.openSettings(entry.section)
                    }
                    fun onDetail(detail: String?) {
                        val section = route.section ?: SettingsCatalog.firstVisible()
                        route = SettingsRoute(section, detail)
                        if (section == SettingsSection.MODELS) graph.shell.openSettings(SettingsSection.MODELS)
                    }
                    fun onBack() {
                        val next = route.back(wide) ?: return
                        route = next
                        if (next.section == null) graph.shell.openSettings(SettingsSection.GENERAL)
                    }
                    fun onOpenRuntime() {
                        route = SettingsRoute(SettingsSection.RUNTIME)
                        graph.shell.openSettings(SettingsSection.RUNTIME)
                    }
                    fun onOpenPhoneSearch() {
                        route = SettingsRoute()
                        query = ""
                        graph.shell.openSettings(SettingsSection.GENERAL)
                    }

                    Box(Modifier.fillMaxSize()) {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .graphicsLayer { alpha = progress.value.coerceIn(0f, 1f) }.background(Color.Black.copy(alpha = 0.06f))
                                .clickable(interactionSource = null, indication = null, onClick = { requestClose() }),
                        )
                        WindowGlass(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .width(cardWidth)
                                .height(cardHeight)
                                .graphicsLayer {
                                    val p = progress.value.coerceIn(0f, 1f)
                                    alpha = p
                                    if (fromLaunch) {
                                        val startX = (228.dp.toPx() / size.width).coerceAtMost(1f)
                                        val startY = (46.dp.toPx() / size.height).coerceAtMost(1f)
                                        scaleX = startX + (1 - startX) * p
                                        scaleY = startY + (1 - startY) * p
                                        translationY = launchOffset.dp.toPx() * (1 - p)
                                    } else if (wide) {
                                        // 平板侧栏底部的“设置”入口在左下角：从入口方向展开，关闭时原路收回去。
                                        transformOrigin = TransformOrigin(0f, 1f)
                                        val s = 0.74f + 0.26f * p
                                        scaleX = s
                                        scaleY = s
                                        translationX = -(1f - p) * size.width * 0.32f
                                        translationY = (1f - p) * size.height * 0.24f
                                    } else {
                                        transformOrigin = TransformOrigin(0.5f, 0.5f)
                                        scaleX = 0.975f + 0.025f * p
                                        scaleY = scaleX
                                    }
                                }
                                .clickable { },
                            shape = RoundedCornerShape(DeskGlassDefaults.SettingsCornerRadius),
                        ) {
                            if (wide) {
                                Row(Modifier.fillMaxSize()) {
                                    SettingsSideNav(
                                        sections = SettingsCatalog.visibleSections,
                                        selected = selectedSection,
                                        query = query,
                                        onQueryChange = { query = it },
                                        onSelectSection = ::onSelectSection,
                                        onOpenEntry = ::onOpenEntry,
                                        modifier = Modifier
                                            .width(236.dp)
                                            .fillMaxHeight()
                                            .background(palette.low.copy(alpha = .20f)),
                                    )
                                    SettingsPageHost(
                                        graph = graph,
                                        page = page,
                                        wide = true,
                                        query = query,
                                        onQueryChange = { query = it },
                                        scrollMemory = scrollMemory,
                                        runtimeLogsExpanded = runtimeLogsExpanded,
                                        onRuntimeLogsExpandedChange = { runtimeLogsExpanded = it },
                                        onSelectSection = ::onSelectSection,
                                        onOpenEntry = ::onOpenEntry,
                                        onDetail = ::onDetail,
                                        onBack = ::onBack,
                                        onDismiss = ::requestClose,
                                        onOpenRuntime = ::onOpenRuntime,
                                        onOpenSearch = null,
                                        modifier = Modifier.weight(1f).fillMaxHeight(),
                                    )
                                }
                            } else {
                                SettingsPageHost(
                                    graph = graph,
                                    page = page,
                                    wide = false,
                                    query = query,
                                    onQueryChange = { query = it },
                                    scrollMemory = scrollMemory,
                                    runtimeLogsExpanded = runtimeLogsExpanded,
                                    onRuntimeLogsExpandedChange = { runtimeLogsExpanded = it },
                                    onSelectSection = ::onSelectSection,
                                    onOpenEntry = ::onOpenEntry,
                                    onDetail = ::onDetail,
                                    onBack = ::onBack,
                                    onDismiss = ::requestClose,
                                    onOpenRuntime = ::onOpenRuntime,
                                    onOpenSearch = ::onOpenPhoneSearch,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                            LoginDialog(graph)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsPageHost(
    graph: AppGraph,
    page: SettingsRoute,
    wide: Boolean,
    query: String,
    onQueryChange: (String) -> Unit,
    scrollMemory: SettingsScrollMemory,
    runtimeLogsExpanded: Boolean,
    onRuntimeLogsExpandedChange: (Boolean) -> Unit,
    onSelectSection: (SettingsSection) -> Unit,
    onOpenEntry: (SettingsSearchEntry) -> Unit,
    onDetail: (String?) -> Unit,
    onBack: () -> Unit,
    onDismiss: () -> Unit,
    onOpenRuntime: () -> Unit,
    onOpenSearch: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    DeskPageHost(
        target = page,
        modifier = modifier,
        plan = { initial, next -> SettingsTransitions.plan(initial.toRef(), next.toRef()) },
    ) { current ->
        SettingsPageFrame(
            graph = graph,
            page = current,
            wide = wide,
            query = query,
            onQueryChange = onQueryChange,
            scrollMemory = scrollMemory,
            runtimeLogsExpanded = runtimeLogsExpanded,
            onRuntimeLogsExpandedChange = onRuntimeLogsExpandedChange,
            onSelectSection = onSelectSection,
            onOpenEntry = onOpenEntry,
            onDetail = onDetail,
            onBack = onBack,
            onDismiss = onDismiss,
            onOpenRuntime = onOpenRuntime,
            onOpenSearch = onOpenSearch,
        )
    }
}

@Composable
private fun SettingsPageFrame(
    graph: AppGraph,
    page: SettingsRoute,
    wide: Boolean,
    query: String,
    onQueryChange: (String) -> Unit,
    scrollMemory: SettingsScrollMemory,
    runtimeLogsExpanded: Boolean,
    onRuntimeLogsExpandedChange: (Boolean) -> Unit,
    onSelectSection: (SettingsSection) -> Unit,
    onOpenEntry: (SettingsSearchEntry) -> Unit,
    onDetail: (String?) -> Unit,
    onBack: () -> Unit,
    onDismiss: () -> Unit,
    onOpenRuntime: () -> Unit,
    onOpenSearch: (() -> Unit)?,
) {
    val section = page.section
    val detail = page.detail
    val canBack = page.canGoBack(wide)
    val title = when {
        section == null -> "设置"
        detail == SubagentDetail -> "子代理"
        detail != null -> detailNames[detail] ?: settingsDetailTitle(detail)
        else -> section.label
    }
    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(68.dp)
                .padding(start = if (canBack) 12.dp else 24.dp, end = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (canBack) {
                DeskIconButton(Icons.Rounded.KeyboardArrowLeft, "返回", onBack)
                Spacer(Modifier.width(4.dp))
            }
            SettingsPageTitle(text = title, modifier = Modifier.weight(1f))
            if (!wide && section != null && onOpenSearch != null) {
                DeskIconButton(Icons.Rounded.Search, "搜索设置", onOpenSearch)
            }
            DeskIconButton(Icons.Rounded.Close, "关闭设置", onDismiss)
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (section) {
                null -> SettingsPhoneRoot(
                    query = query,
                    onQueryChange = onQueryChange,
                    onSelectSection = onSelectSection,
                    onOpenEntry = onOpenEntry,
                    scrollState = scrollMemory.rootState(),
                )
                else -> if (section == SettingsSection.AGENTS && detail == SubagentDetail) {
                    SettingsPage(scrollMemory.stateFor(section, detail)) { SubagentSettings(graph) }
                } else if (detail != null && detail in detailNames) {
                    PreferenceDetail(graph, detail, scrollMemory.stateFor(section, detail), onBack)
                } else if (detail != null) {
                    ProviderDetailPage(
                        graph = graph,
                        detail = detail,
                        scrollState = scrollMemory.stateFor(section, detail),
                        onDetail = onDetail,
                    )
                } else {
                    when (section) {
                        SettingsSection.APPEARANCE -> AppearanceSettingsSection(graph, scrollMemory.stateFor(section, null))
                        SettingsSection.MODELS -> ProviderSettingsPage(
                            graph = graph,
                            scrollState = scrollMemory.stateFor(section, null),
                            onAdd = { onDetail(ProviderDetailNew) },
                            onEdit = { onDetail(providerDetailKeyFor(it.id)) },
                        )
                        SettingsSection.AGENTS -> AgentSettingsSection(graph, scrollMemory.stateFor(section, null)) { onDetail(SubagentDetail) }
                        SettingsSection.PERSONALIZATION -> PersonalizationSettingsSection(graph, scrollMemory.stateFor(section, null), onDetail)
                        SettingsSection.CHAT, SettingsSection.EXTENSIONS, SettingsSection.WORKSPACES, SettingsSection.INTERACTION, SettingsSection.STORAGE -> PreferencePage(graph, section, scrollMemory.stateFor(section, null), onDetail)
                        SettingsSection.FILES -> FileAccessSettingsSection(graph, scrollMemory.stateFor(section, null))
                        SettingsSection.RUNTIME -> RuntimeSettingsSection(
                            graph = graph,
                            scrollState = scrollMemory.stateFor(section, null),
                            logsExpanded = runtimeLogsExpanded,
                            onLogsExpandedChange = onRuntimeLogsExpandedChange,
                        )
                        SettingsSection.ABOUT -> AboutSettingsSection(
                            scrollState = scrollMemory.stateFor(section, null),
                            onOpenRuntime = onOpenRuntime,
                        )
                        SettingsSection.DEVICES -> ExtraSettings(graph, section, scrollMemory.stateFor(section, null))
                        SettingsSection.GENERAL -> Unit
                    }
                }
            }
        }
    }
}

/** 服务商新增/编辑内嵌页：若服务商在编辑期间被删除则退回“模型服务”列表。 */
@Composable
private fun ProviderDetailPage(
    graph: AppGraph,
    detail: String,
    scrollState: ScrollState,
    onDetail: (String?) -> Unit,
) {
    when (val target = providerTargetFromDetail(detail)) {
        null -> LaunchedEffect(detail) { onDetail(null) }
        ProviderEditorTarget.New -> {
            val initial = remember { ProviderDraft() }
            ProviderEditor(graph, initial, scrollState, onBack = { onDetail(null) })
        }
        is ProviderEditorTarget.Edit -> {
            val draft = graph.providers.draftFor(target.id)
            if (draft != null) {
                ProviderEditor(graph, draft, scrollState, onBack = { onDetail(null) })
            } else {
                LaunchedEffect(target.id) { onDetail(null) }
            }
        }
    }
}

private fun settingsDetailTitle(detail: String): String = when (providerTargetFromDetail(detail)) {
    ProviderEditorTarget.New -> "添加服务商"
    is ProviderEditorTarget.Edit -> "编辑服务商"
    null -> "详情"
}
