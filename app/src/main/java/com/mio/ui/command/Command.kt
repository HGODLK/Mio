package com.mio.ui.command

import com.mio.state.WorkbenchTab

/** 一条命令的完整登记；点击、面板与快捷键都从这里执行。 */
internal class Command(
    val id: String,
    val title: String,
    val group: String,
    /** 英文别名与常见说法，仅用于检索。 */
    val alias: String = "",
    val key: Int = 0,
    val shift: Boolean = false,
    val shortcut: String = "",
    /** 与之相关的窗口；该窗口在前时优先展示。 */
    val tab: WorkbenchTab? = null,
    /** 当前不可用的原因；为空表示可用。 */
    val blocked: String? = null,
    /** 破坏性操作执行前的说明。 */
    val confirm: String? = null,
    val run: () -> Unit,
)

private fun plain(text: String) = text.lowercase().filterNot { it.isWhitespace() || it == '+' }

/** 每个词都要命中名称、别名、分组或快捷键；名称开头命中的排在前面。 */
internal fun rankCommands(commands: List<Command>, query: String): List<Command> {
    val words = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (words.isEmpty()) return commands
    val whole = plain(query)
    return commands.mapNotNull { command ->
        val title = command.title.lowercase()
        val keys = plain(command.shortcut)
        val haystack = "$title ${command.alias.lowercase()} ${command.group.lowercase()}"
        val score = when {
            keys.isNotEmpty() && keys == whole -> 0
            plain(title).startsWith(whole) -> 1
            plain(title).contains(whole) -> 2
            words.all { it in title } -> 3
            command.alias.lowercase().split(' ').any { it.startsWith(whole) } -> 4
            words.all { it in haystack } -> 5
            keys.isNotEmpty() && whole.startsWith("ctrl") && keys.startsWith(whole) -> 6
            else -> return@mapNotNull null
        }
        command to score
    }.sortedBy { it.second }.map { it.first }
}

/** 空白查询时的顺序：最近使用、当前窗口相关，然后按登记顺序。 */
internal fun suggestCommands(commands: List<Command>, recent: List<String>, tab: WorkbenchTab?): List<Pair<String, Command>> {
    val used = recent.mapNotNull { id -> commands.find { it.id == id } }.take(5)
    val near = commands.filter { it.tab != null && it.tab == tab && it !in used }.take(6)
    return used.map { "最近使用" to it } + near.map { "当前窗口" to it } + commands.filter { it !in used && it !in near }.map { it.group to it }
}
