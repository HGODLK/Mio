package com.mio.state

/** 仅在进程内保存未落盘的文本，干净页签切回时重新读取磁盘。 */
internal class EditorTabs {
    data class Draft(val text: String, val original: String, val hash: String)
    private val drafts = mutableMapOf<String, Draft>()
    private val paths = mutableListOf<String>()
    val openPaths get() = paths.toList()
    val dirtyPaths get() = drafts.keys.toSet()
    var current: String? = null
        private set

    fun open(path: String) {
        if (path !in paths) paths.add(path)
        current = path
    }

    fun move(path: String, index: Int) {
        if (index !in paths.indices || !paths.remove(path)) return
        paths.add(index, path)
    }

    fun draft(path: String): Draft? = drafts[path]

    fun edit(path: String, text: String, original: String, hash: String) {
        if (text == original) drafts.remove(path)
        else drafts[path] = Draft(text, original, hash)
    }

    fun close(path: String): Boolean {
        if (path in drafts) return false
        val index = paths.indexOf(path)
        if (index < 0) return false
        paths.removeAt(index)
        if (current == path) current = paths.getOrNull(index) ?: paths.lastOrNull()
        return true
    }

    /** 恢复上次退出时保留的草稿，对应页签一并打开。 */
    fun restoreDraft(path: String, draft: Draft) {
        if (path !in paths) paths.add(path)
        drafts[path] = draft
    }

    fun discard(path: String) { drafts.remove(path) }

    /** 用工作区记忆里的打开页签恢复当前工作区的页签列表；只恢复干净页签，路径去重并忽略空白。 */
    fun restore(openPaths: List<String>, selectedPath: String?) {
        paths.clear()
        openPaths.filter { it.isNotBlank() }.distinct().forEach { paths.add(it) }
        current = selectedPath?.takeIf { it in paths } ?: paths.lastOrNull()
    }

    companion object {
        fun restored(openPaths: List<String>, selectedPath: String?): EditorTabs =
            EditorTabs().apply { restore(openPaths, selectedPath) }
    }
}
