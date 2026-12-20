package com.mio.ui.code

import com.mio.core.model.WorkspaceFile
import com.mio.state.WorkspaceController
import java.lang.ref.WeakReference
import java.util.WeakHashMap

// 面板关闭时只保留最近一次目录视图。目录数据或过滤条件变更后放弃旧结果。
internal class ExplorerSnapshot(
    val project: String,
    val root: String,
    var openPaths: Set<String>,
    var selectedPath: String?,
    var firstIndex: Int,
    var firstOffset: Int,
) {
    private var source = WeakReference<Map<String, List<WorkspaceFile>>>(null)
    private var hidden = false
    private var ignoreBuild = false
    private var filtered = emptyMap<String, List<WorkspaceFile>>()

    fun store(dirs: Map<String, List<WorkspaceFile>>, showHidden: Boolean, ignore: Boolean,
              result: Map<String, List<WorkspaceFile>>) {
        source = WeakReference(dirs)
        hidden = showHidden
        ignoreBuild = ignore
        filtered = result
    }

    fun read(dirs: Map<String, List<WorkspaceFile>>, showHidden: Boolean, ignore: Boolean) =
        filtered.takeIf { source.get() === dirs && hidden == showHidden && ignoreBuild == ignore }

    companion object {
        val last = WeakHashMap<WorkspaceController, ExplorerSnapshot>()
    }
}
