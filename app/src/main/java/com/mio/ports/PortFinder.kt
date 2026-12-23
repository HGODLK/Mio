package com.mio.ports

/** 从输出里看到的本地地址。[scheme] 为空表示没有写明是网页服务。 */
internal data class Endpoint(val host: String, val port: Int, val scheme: String? = null, val path: String = "") {
    val wildcard get() = host == "0.0.0.0" || host == "::" || host == "*"
    /** 通配监听地址换成本机可访问的地址。 */
    val url: String get() = "${scheme ?: "http"}://${if (wildcard || host == "localhost") "127.0.0.1" else if (':' in host) "[$host]" else host}:$port$path"
}

private val ansi = Regex("\u001B(?:\\[[0-?]*[ -/]*[@-~]|\\][^\u0007\u001B]*(?:\u0007|\u001B\\\\))")
private const val LOCAL = """(?:localhost|127(?:\.\d{1,3}){3}|0\.0\.0\.0|\[::1?\]|\*)"""
private val urls = Regex("""\b(https?)://(?:[^\s/@]+@)?($LOCAL)(?::(\d{1,5}))?(/[^\s"'<>)\]}?#]*)?""", RegexOption.IGNORE_CASE)
private val bare = Regex("""(?<![\w./:-])($LOCAL):(\d{2,5})\b""", RegexOption.IGNORE_CASE)
private val phrases = Regex("""\b(?:listening|serving|running|started|bound|ready)\b[^\n]{0,40}?\bport[ :=]+(\d{2,5})\b""", RegexOption.IGNORE_CASE)
private val conflicts = Regex("""(?:EADDRINUSE|address already in use|port is already (?:allocated|in use)|only one usage of each socket)[^\n]{0,80}?(?::|port\s+)(\d{2,5})\b|\bport\s+(\d{2,5})\s+is\s+(?:already\s+)?in\s+use""", RegexOption.IGNORE_CASE)

internal fun plainOutput(text: String) = ansi.replace(text, "")

/** 只识别本机地址；局域网地址不会被收集。查询参数可能带有凭据，不保留。 */
internal fun findEndpoints(output: String): List<Endpoint> {
    val text = plainOutput(output)
    val found = LinkedHashMap<Int, Endpoint>()
    fun add(item: Endpoint) {
        if (item.port !in 1..65535) return
        val old = found[item.port]
        // 同一端口保留信息更完整的一条；通配监听需要保留以便提示。
        found[item.port] = if (old == null) item else Endpoint(if (old.wildcard) old.host else if (item.wildcard) item.host else old.host,
            item.port, item.scheme ?: old.scheme, item.path.ifEmpty { old.path })
    }
    urls.findAll(text).forEach { m ->
        val scheme = m.groupValues[1].lowercase()
        add(Endpoint(host(m.groupValues[2]), m.groupValues[3].toIntOrNull() ?: if (scheme == "https") 443 else 80, scheme, m.groupValues[4].trimEnd('.', ',', ';', '/')))
    }
    bare.findAll(text).forEach { add(Endpoint(host(it.groupValues[1]), it.groupValues[2].toInt())) }
    phrases.findAll(text).forEach { add(Endpoint("127.0.0.1", it.groupValues[1].toInt())) }
    val busy = findConflicts(text)
    return found.values.filter { it.port !in busy }
}

private fun host(value: String) = value.trim('[', ']').lowercase()

/** 启动失败时提示被占用的端口。 */
internal fun findConflicts(output: String): Set<Int> =
    conflicts.findAll(plainOutput(output)).mapNotNull { m -> m.groupValues.drop(1).firstOrNull { it.isNotEmpty() }?.toIntOrNull() }.toSet()

/** 手动添加：端口号、本机地址或本机网址；其他主机一律拒绝。 */
internal fun parseManual(text: String): Endpoint? {
    val value = text.trim()
    value.toIntOrNull()?.let { return if (it in 1..65535) Endpoint("127.0.0.1", it, "http") else null }
    return findEndpoints(value).singleOrNull()?.let { if (it.scheme == null) it.copy(scheme = "http") else it }
}

internal data class Listening(val host: String, val port: Int, val inode: Long)

/** 解析 /proc/net/tcp 与 tcp6 中处于监听状态的条目。 */
internal fun parseListening(table: String): List<Listening> = table.lineSequence().drop(1).mapNotNull { line ->
    val cells = line.trim().split(Regex("\\s+"))
    if (cells.size < 10 || cells[3] != "0A") return@mapNotNull null
    val (address, port) = cells[1].split(':').takeIf { it.size == 2 } ?: return@mapNotNull null
    val host = when {
        address.all { it == '0' } -> if (address.length > 8) "::" else "0.0.0.0"
        address.length == 8 -> address.chunked(2).reversed().joinToString(".") { it.toInt(16).toString() }
        address == "00000000000000000000000001000000" -> "::1"
        address.startsWith("0000000000000000FFFF0000") -> address.takeLast(8).chunked(2).reversed().joinToString(".") { it.toInt(16).toString() }
        else -> "::"
    }
    Listening(host, port.toInt(16), cells[9].toLongOrNull() ?: return@mapNotNull null)
}.toList()
