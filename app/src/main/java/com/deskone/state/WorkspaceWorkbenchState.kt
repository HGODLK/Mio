package com.deskone.state

import com.deskone.core.model.DeskRatio
import com.deskone.core.storage.AppPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** 编辑器的打开页签与当前文件；只记路径，未保存草稿仍按工作区保留在进程内。 */
data class WorkspaceEditorMemory(
    val openPaths: List<String> = emptyList(),
    val selectedPath: String? = null,
)

/** 单个工作区的分屏布局记忆，字段与 ShellUiState 的布局部分一一对应。 */
data class WorkspaceLayoutMemory(
    val panes: List<WorkbenchTab> = listOf(WorkbenchTab.CHAT),
    val activeTab: WorkbenchTab = WorkbenchTab.CODE,
    val stacked: Boolean = false,
    val splitLeft: Boolean = false,
    val splitRatio: Float = 0.44f,
    val rowRatio: Float = 0.5f,
    val workbenchOpen: Boolean = false,
    val terminalOpen: Boolean = false,
) {
    /** 收敛到可安全恢复的范围：去重、保留会话窗、最多四窗，比例与派生字段保持一致。 */
    internal fun normalized(): WorkspaceLayoutMemory {
        val cleanPanes = sanitizeWorkspacePanes(panes)
        val tools = cleanPanes - WorkbenchTab.CHAT
        val active = activeTab.takeIf { it in tools } ?: tools.lastOrNull() ?: WorkbenchTab.CODE
        return copy(
            panes = cleanPanes,
            activeTab = active,
            stacked = stacked && cleanPanes.size == 2,
            splitRatio = normalizePaneRatio(splitRatio),
            rowRatio = normalizePaneRatio(rowRatio),
            workbenchOpen = tools.isNotEmpty(),
            terminalOpen = WorkbenchTab.TERMINAL in cleanPanes,
        )
    }
}

/** 单个工作区的独立工作台记忆：编辑器页签、文档选中与分屏布局，各工作区互不串用。 */
data class WorkspaceWorkbenchState(
    val editor: WorkspaceEditorMemory = WorkspaceEditorMemory(),
    val officePath: String? = null,
    /** null 表示尚未记录过布局；首次进入该工作区时沿用当前布局，不覆盖已有分屏。 */
    val layout: WorkspaceLayoutMemory? = null,
)

/** 窗口页签列表去重并保证会话窗存在且不超过四窗；顺序尽量保持用户拖放后的排列。 */
internal fun sanitizeWorkspacePanes(raw: List<WorkbenchTab>): List<WorkbenchTab> {
    val result = ArrayList<WorkbenchTab>(4)
    for (tab in raw) {
        if (tab in result) continue
        if (result.size >= 4) break
        result += tab
    }
    if (WorkbenchTab.CHAT !in result) {
        if (result.size >= 4) result.removeAt(result.lastIndex)
        result.add(0, WorkbenchTab.CHAT)
    }
    return result
}

internal fun ShellUiState.toWorkspaceLayoutMemory(): WorkspaceLayoutMemory = WorkspaceLayoutMemory(
    panes = panes,
    activeTab = activeTab,
    stacked = stacked,
    splitLeft = splitLeft,
    splitRatio = splitRatio,
    rowRatio = rowRatio,
    workbenchOpen = workbenchOpen,
    terminalOpen = terminalOpen,
)

/** 把工作区布局套回外壳状态，保留当前设备比例模式与弹窗等非布局字段；手机模式只展示单个工具窗。 */
internal fun ShellUiState.applyWorkspaceLayout(memory: WorkspaceLayoutMemory): ShellUiState {
    val layout = memory.normalized()
    val next = copy(
        panes = layout.panes,
        activeTab = layout.activeTab,
        stacked = layout.stacked,
        splitLeft = layout.splitLeft,
        splitRatio = layout.splitRatio,
        rowRatio = layout.rowRatio,
        workbenchOpen = layout.workbenchOpen,
        terminalOpen = layout.terminalOpen,
    )
    if (layoutRatio != DeskRatio.PHONE) return next
    val tool = layout.activeTab.takeIf { it != WorkbenchTab.CHAT } ?: return next.copy(
        panes = listOf(WorkbenchTab.CHAT),
        workbenchOpen = false,
        terminalOpen = false,
        stacked = false,
        splitLeft = false,
    )
    return if (layout.workbenchOpen) next.copy(
        panes = listOf(WorkbenchTab.CHAT, tool),
        activeTab = tool,
        stacked = false,
        splitLeft = false,
        terminalOpen = tool == WorkbenchTab.TERMINAL,
    ) else next.copy(
        panes = listOf(WorkbenchTab.CHAT),
        activeTab = tool,
        workbenchOpen = false,
        terminalOpen = false,
        stacked = false,
        splitLeft = false,
    )
}

/** 每工作区工作台记忆的 JSON 编解码；坏记录按没有记忆处理，不拖垮其它工作区。 */
private object WorkspaceWorkbenchCodec {
    fun encode(state: WorkspaceWorkbenchState): String {
        val editor = JSONObject().apply {
            put("openPaths", JSONArray().apply { state.editor.openPaths.forEach { put(it) } })
            put("selectedPath", state.editor.selectedPath ?: JSONObject.NULL)
        }
        val root = JSONObject()
            .put("version", 1)
            .put("editor", editor)
            .put("officePath", state.officePath ?: JSONObject.NULL)
        state.layout?.let { layout ->
            root.put("layout", JSONObject().apply {
                put("panes", JSONArray().apply { layout.panes.forEach { put(it.name) } })
                put("activeTab", layout.activeTab.name)
                put("stacked", layout.stacked)
                put("splitLeft", layout.splitLeft)
                put("splitRatio", layout.splitRatio.toDouble())
                put("rowRatio", layout.rowRatio.toDouble())
                put("workbenchOpen", layout.workbenchOpen)
                put("terminalOpen", layout.terminalOpen)
            })
        }
        return root.toString()
    }

    fun decode(raw: String?): WorkspaceWorkbenchState? {
        if (raw.isNullOrBlank()) return null
        return runCatching {
            val root = JSONObject(raw)
            val editor = root.optJSONObject("editor")
            val openPaths = editor?.optJSONArray("openPaths")?.let { array ->
                buildList {
                    for (index in 0 until array.length()) {
                        val path = array.opt(index) as? String ?: continue
                        if (path.isNotBlank() && path !in this) add(path)
                    }
                }
            }.orEmpty()
            val selected = editor?.stringOrNull("selectedPath")?.takeIf { it in openPaths } ?: openPaths.lastOrNull()
            WorkspaceWorkbenchState(
                editor = WorkspaceEditorMemory(openPaths, selected),
                officePath = root.stringOrNull("officePath"),
                layout = root.optJSONObject("layout")?.let(::decodeLayout),
            )
        }.getOrNull()
    }

    private fun decodeLayout(obj: JSONObject): WorkspaceLayoutMemory {
        val panes = obj.optJSONArray("panes")?.let { array ->
            buildList {
                for (index in 0 until array.length()) {
                    val name = array.opt(index) as? String ?: continue
                    WorkbenchTab.entries.firstOrNull { it.name == name }?.let { add(it) }
                }
            }
        }.orEmpty()
        val activeName = obj.opt("activeTab") as? String
        val active = WorkbenchTab.entries.firstOrNull { it.name == activeName } ?: WorkbenchTab.CODE
        return WorkspaceLayoutMemory(
            panes = panes,
            activeTab = active,
            stacked = obj.optBoolean("stacked", false),
            splitLeft = obj.optBoolean("splitLeft", false),
            splitRatio = obj.optDouble("splitRatio", 0.44).finiteFloat(0.44f),
            rowRatio = obj.optDouble("rowRatio", 0.5).finiteFloat(0.5f),
            workbenchOpen = obj.optBoolean("workbenchOpen", false),
            terminalOpen = obj.optBoolean("terminalOpen", false),
        ).normalized()
    }

    private fun JSONObject.stringOrNull(key: String): String? =
        (if (!has(key) || isNull(key)) null else opt(key) as? String)?.takeIf { it.isNotBlank() }

    private fun Double.finiteFloat(fallback: Float): Float = if (isFinite()) toFloat() else fallback
}

/**
 * 每工作区独立工作台记忆控制器：把编辑器页签、文档选中和分屏布局写成 `workspace.<id>.workbench`。
 *
 * 存储通过 lambda 注入便于单测；同一进程的 Shell / Workspace / Office 控制器由 AppContainer 注入同一实例，
 * 切工作区时由 [selectWorkspace] 驱动 ShellController 还原对应分屏布局。
 */
class WorkspaceWorkbenchController internal constructor(
    private val readAll: () -> Map<String, Any?>,
    private val writeString: (String, String) -> Unit,
    private val removeKeys: (Collection<String>) -> Unit,
) {
    constructor(prefs: AppPreferences) : this(
        readAll = { prefs.workspacePresentationEntries() },
        writeString = { key, value -> prefs.putWorkspaceString(key, value) },
        removeKeys = { keys -> prefs.removeWorkspaceKeys(keys) },
    )

    private val _selectedWorkspace = MutableStateFlow<String?>(null)
    /** 当前选中的工作区 ID，驱动 ShellController 保存/恢复各自布局。 */
    val selectedWorkspace: StateFlow<String?> = _selectedWorkspace.asStateFlow()

    fun selectWorkspace(workspaceId: String?) {
        if (workspaceId.isNullOrBlank()) return
        if (_selectedWorkspace.value != workspaceId) _selectedWorkspace.value = workspaceId
    }

    fun stateOf(workspaceId: String): WorkspaceWorkbenchState = stateOrNull(workspaceId) ?: WorkspaceWorkbenchState()

    fun stateOrNull(workspaceId: String): WorkspaceWorkbenchState? {
        if (workspaceId.isBlank()) return null
        val raw = readAll()[workspaceWorkbenchKey(workspaceId)] as? String
        return WorkspaceWorkbenchCodec.decode(raw)
    }

    /** 记录编辑器打开页签与当前文件；selectedPath 不在页签列表里时回退到最后一个页签。 */
    fun rememberEditor(workspaceId: String, openPaths: List<String>, selectedPath: String?) {
        val cleanPaths = openPaths.filter { it.isNotBlank() }.distinct()
        val cleanSelected = selectedPath?.takeIf { it in cleanPaths } ?: cleanPaths.lastOrNull()
        update(workspaceId) { current ->
            current.copy(editor = WorkspaceEditorMemory(cleanPaths, cleanSelected))
        }
    }

    /** 记录当前工作区文档工作台选中的文件；null 或空白表示清空。 */
    fun rememberOffice(workspaceId: String, path: String?) {
        val clean = path?.takeIf { it.isNotBlank() }
        update(workspaceId) { it.copy(officePath = clean) }
    }

    /** 记录当前工作区的分屏布局；写入前统一收敛非法页签与比例。 */
    fun rememberLayout(workspaceId: String, layout: WorkspaceLayoutMemory) {
        val clean = layout.normalized()
        update(workspaceId) { it.copy(layout = clean) }
    }

    private fun update(workspaceId: String, transform: (WorkspaceWorkbenchState) -> WorkspaceWorkbenchState) {
        if (workspaceId.isBlank()) return
        val current = stateOf(workspaceId)
        val next = transform(current)
        if (next == current) return
        writeString(workspaceWorkbenchKey(workspaceId), WorkspaceWorkbenchCodec.encode(next))
    }

    /** 工作区正式删除后清理其工作台记忆。 */
    fun forget(workspaceId: String) {
        if (workspaceId.isBlank()) return
        removeKeys(listOf(workspaceWorkbenchKey(workspaceId)))
        if (_selectedWorkspace.value == workspaceId) _selectedWorkspace.value = null
    }

    /** 清理已不存在工作区遗留的工作台记忆键。 */
    fun pruneMissing(workspaceIds: Collection<String>) {
        val alive = workspaceIds.toSet()
        val stale = readAll().keys.mapNotNull { key ->
            if (!key.endsWith(WORKSPACE_WORKBENCH_SUFFIX)) return@mapNotNull null
            val id = key.removePrefix(WORKSPACE_PRESENTATION_PREFIX).removeSuffix(WORKSPACE_WORKBENCH_SUFFIX)
            id.takeIf { it.isNotEmpty() && key == workspaceWorkbenchKey(it) && it !in alive }
        }
        if (stale.isNotEmpty()) removeKeys(stale.map(::workspaceWorkbenchKey))
    }
}
