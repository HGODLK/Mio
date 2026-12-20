package com.deskone.ui.sidebar

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.deskone.AppGraph
import com.deskone.motion.deskTween
import com.deskone.core.model.ChatThread
import com.deskone.core.model.ThreadSearch
import com.deskone.ui.storage.DeviceWorkspaceFlow

/** 搜索内部页：标题/消息全文搜索、返回、独立滚动记忆，不再使用弹窗。 */
@Composable
internal fun SidebarSearchPage(
    graph: AppGraph,
    uiState: SidebarUiState,
    onCollapse: (() -> Unit)?,
    onNavigate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val threads by graph.threads.threads.collectAsState()
    val projects by graph.threads.projects.collectAsState()
    val selectedThreadId by graph.threads.selectedThreadId.collectAsState()
    val pinnedIds by graph.threads.pinnedIds.collectAsState()
    val running by graph.agent.runningThreads.collectAsState()
    val live = remember(threads) { sidebarLiveThreads(threads) }
    val needle = uiState.searchQuery.trim()
    val results = remember(live, needle) { ThreadSearch.search(live, needle) }
    val actions = remember { ThreadMenuState() }
    var renamingThreadId by remember { mutableStateOf<String?>(null) }
    var threadRenameValue by remember { mutableStateOf("") }

    fun openThread(thread: ChatThread) {
        graph.threads.selectThread(thread.id)
        onNavigate()
    }

    Column(modifier.fillMaxSize()) {
        SidebarPageHeader("搜索会话", onBack = { uiState.back() }, onCollapse = onCollapse)
        SidebarSearchField(
            query = uiState.searchQuery,
            onQueryChange = { uiState.searchQuery = it },
            onClose = {
                if (uiState.searchQuery.isNotEmpty()) uiState.searchQuery = ""
                else uiState.back()
            },
        )
        // 搜索结果使用轻量 LazyColumn：新结果一次淡入，查询更新时其余行平滑让位，已有行不重播。
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            state = uiState.scrollMemory.lazyStateFor(uiState.page),
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
        ) {
            when {
                needle.isEmpty() -> item(key = "hint-empty") {
                    SidebarSectionHint("输入标题或消息内容搜索所有工作区会话")
                }
                results.isEmpty() -> item(key = "hint-none") {
                    SidebarSectionHint("没有找到相关会话或消息")
                }
                else -> itemsIndexed(results, key = { _, hit -> "search:${hit.thread.id}" }) { _, hit ->
                    val thread = hit.thread
                    Box(
                        Modifier.fillMaxWidth().animateItem(
                            fadeInSpec = deskTween(220),
                            placementSpec = deskTween(240),
                            fadeOutSpec = null,
                        ),
                    ) {
                        SidebarThreadSlot(
                            graph = graph,
                            thread = thread,
                            selected = thread.id == selectedThreadId,
                            active = thread.id in running,
                            subtitle = hit.snippet?.let { "消息：$it" }
                                ?: projects.firstOrNull { it.id == thread.projectId }?.name,
                            indent = false,
                            pinned = thread.id in pinnedIds,
                            renaming = renamingThreadId == thread.id,
                            renameValue = threadRenameValue,
                            onRenameValue = { threadRenameValue = it.take(120) },
                            onRenameSave = {
                                val name = threadRenameValue.trim()
                                if (name.isNotEmpty()) graph.agent.renameThread(thread.id, name)
                                renamingThreadId = null
                            },
                            onRenameSkip = { renamingThreadId = null },
                            onOpen = {
                                if (hit.messageId != null) graph.shell.locateMessage(thread.id, hit.messageId)
                                openThread(thread)
                            },
                            onMenu = { rect ->
                                actions.open(thread, rect)
                            },
                        )
                    }
                }
            }
        }
        ThreadActionsMenu(graph, actions, pinnedIds,
            rename = { target ->
                renamingThreadId = target.id
                threadRenameValue = target.title
            },
            pinned = { Unit },
        )
    }
}
