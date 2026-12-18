package com.deskone.state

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

    fun discard(path: String) { drafts.remove(path) }
}
