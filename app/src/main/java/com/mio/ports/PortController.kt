package com.mio.ports

import com.mio.core.model.ChatThread
import com.mio.data.terminal.GuestPty
import java.net.InetSocketAddress
import java.net.Socket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal enum class PortState(val label: String) { LISTENING("已监听"), UNVERIFIED("待验证"), STOPPED("已停止") }

internal data class PortItem(
    val endpoint: Endpoint,
    val state: PortState,
    val project: String? = null,
    val source: String = "",
    /** 来源终端，用于定位；为空表示来自会话或手动添加。 */
    val terminal: String? = null,
    val thread: String? = null,
    val manual: Boolean = false,
    /** 系统允许读取监听表时才有值。 */
    val owner: PortOwner? = null,
    /** 进程确实由某个受管终端启动，可以安全停止。 */
    val managed: Boolean = false,
    /** 其他终端尝试占用此端口失败。 */
    val conflict: String? = null,
)

/** 汇总受管终端与会话里启动的本机服务。只在端口页可见时扫描，不访问局域网。 */
class PortController internal constructor(
    private val pty: GuestPty,
    private val threads: () -> List<ChatThread>,
    /** Agent 主机、浏览器调试等内部端口，始终隐藏。 */
    private val reserved: () -> Set<Int>,
) {
    private val _items = MutableStateFlow<List<PortItem>>(emptyList())
    internal val items: StateFlow<List<PortItem>> = _items.asStateFlow()
    private val manual = LinkedHashMap<Int, Endpoint>()
    private val hidden = HashSet<Int>()
    private val mutex = Mutex()

    internal fun add(endpoint: Endpoint): Boolean {
        if (endpoint.port in reserved()) return false
        manual[endpoint.port] = endpoint; hidden -= endpoint.port
        return true
    }

    internal fun remove(port: Int) {
        manual -= port; hidden += port
        _items.value = _items.value.filterNot { it.endpoint.port == port }
    }

    suspend fun scan() = mutex.withLock {
        val sessions = pty.outputs()
        val chats = threads()
        _items.value = withContext(Dispatchers.IO) {
            val blocked = reserved()
            val rows = LinkedHashMap<Int, PortItem>()
            val conflicts = HashMap<Int, String>()
            for (session in sessions) {
                val name = "终端 ${session.number}"
                findConflicts(session.text).forEach { conflicts[it] = name }
                for (item in findEndpoints(session.text)) rows[item.port] = PortItem(item, PortState.UNVERIFIED, session.project, name, session.id)
            }
            for (thread in chats) for (call in thread.messages.takeLast(30).flatMap { it.toolCalls }) for (item in findEndpoints(call.result.takeLast(8000)))
                if (item.port !in rows) rows[item.port] = PortItem(item, PortState.UNVERIFIED, thread.projectId, thread.title, thread = thread.id)
            for (item in manual.values) rows[item.port] = rows[item.port]?.copy(manual = true) ?: PortItem(item, PortState.UNVERIFIED, source = "手动添加", manual = true)

            val table = ProcessTree.listening()
            val owners = table?.let { list -> ProcessTree.owners(list.map { it.inode }.toSet()) }.orEmpty()
            table?.forEach { entry ->
                val owner = owners[entry.inode] ?: return@forEach
                val session = sessions.find { it.pid != null && ProcessTree.descends(owner.id.pid, it.pid) }
                val old = rows[entry.port]
                // 监听表里能确认归属的服务，即使没有打印地址也列出来。
                if (old == null && session == null) return@forEach
                rows[entry.port] = (old ?: PortItem(Endpoint(entry.host, entry.port), PortState.LISTENING, session?.project, "终端 ${session?.number}", session?.id))
                    .let { it.copy(endpoint = it.endpoint.copy(host = entry.host), owner = owner, managed = session != null, terminal = session?.id ?: it.terminal) }
            }
            val before = _items.value.associateBy { it.endpoint.port }
            coroutineScope {
                rows.values.filter { it.endpoint.port !in blocked && it.endpoint.port !in hidden }.map { item ->
                    async {
                        val open = item.owner != null || reachable(item.endpoint)
                        val seen = before[item.endpoint.port]?.state
                        item.copy(conflict = conflicts[item.endpoint.port]?.takeIf { open }, state = when {
                            open -> PortState.LISTENING
                            seen == PortState.LISTENING || seen == PortState.STOPPED -> PortState.STOPPED
                            else -> PortState.UNVERIFIED
                        })
                    }
                }.awaitAll()
            }.sortedWith(compareBy({ it.state }, { it.endpoint.port }))
        }
    }

    private fun reachable(item: Endpoint): Boolean = (if (':' in item.host && !item.wildcard) listOf("::1") else listOf("127.0.0.1", "::1")).any { host ->
        runCatching { Socket().use { it.connect(InetSocketAddress(host, item.port), 250) } }.isSuccess
    }

    /** 停止前重新核对端口、进程身份与归属，任一不符就不操作。 */
    internal suspend fun stop(item: PortItem): String? = withContext(Dispatchers.IO) {
        val owner = item.owner ?: return@withContext "无法确认进程，请在终端中停止"
        val entry = ProcessTree.listening()?.filter { it.port == item.endpoint.port }.orEmpty()
        val now = ProcessTree.owners(entry.map { it.inode }.toSet()).values.firstOrNull()
        val root = pty.outputs().find { it.id == item.terminal }?.pid
        if (now?.id != owner.id || root == null || !ProcessTree.descends(owner.id.pid, root)) return@withContext "服务已变化，请刷新后重试"
        if (ProcessTree.terminate(owner.id)) null else "服务已变化，请刷新后重试"
    }

    fun clear() { _items.value = emptyList() }
}
