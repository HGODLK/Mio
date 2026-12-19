package com.deskone.state.initialization

import android.content.Context
import com.deskone.core.model.AgentBackend
import com.deskone.core.model.ModelSourceRef
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 预备会话的持久标记接口；只记录本客户端创建、尚未发送输入的远端会话 key。 */
interface PreparedKeyStore {
    fun load(): Set<String>
    fun save(keys: Set<String>)
}

class SharedPreferencesPreparedKeyStore(context: Context) : PreparedKeyStore {
    private val prefs = context.getSharedPreferences("deskone_prepared_sessions", Context.MODE_PRIVATE)
    override fun load(): Set<String> = prefs.getStringSet(KEY, emptySet())?.toSet().orEmpty()
    override fun save(keys: Set<String>) {
        prefs.edit().putStringSet(KEY, keys.toSet()).apply()
    }

    private companion object { const val KEY = "prepared_session_keys" }
}

data class PreparedSession(
    val threadId: String,
    val projectId: String,
    val backend: AgentBackend,
    val source: ModelSourceRef?,
    val remoteKey: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
)

/**
 * 管理"新建对话但尚未发送"的预备会话：同时最多一个，不进正式历史，也不在侧栏出现。
 * 主机侧同样记录 prepared 标记；回收只针对本管理器持久下来的 key，双保险避免误关正式会话。
 */
class PreparedSessionManager(private val store: PreparedKeyStore) {
    private val _current = MutableStateFlow<PreparedSession?>(null)
    val current: StateFlow<PreparedSession?> = _current.asStateFlow()

    private val pendingKeys = LinkedHashSet<String>().apply { addAll(store.load()) }

    fun currentFor(threadId: String): PreparedSession? = _current.value?.takeIf { it.threadId == threadId }
    fun snapshot(): PreparedSession? = _current.value
    fun hasRemote(threadId: String): Boolean = currentFor(threadId)?.remoteKey != null
    /** 主机连接重建时清掉内存中的当前预备会话；持久 key 留待与主机核对后清理。 */
    fun clearActive() { _current.value = null }

    /** 登记（或替换）当前预备会话；返回被替换掉的旧会话，由调用方负责回收远端资源。 */
    fun put(session: PreparedSession): PreparedSession? {
        val previous = _current.value
        _current.value = session
        session.remoteKey?.let { rememberKey(it) }
        return previous?.takeIf { it.threadId != session.threadId || it.remoteKey != session.remoteKey }
    }

    fun attachRemote(threadId: String, key: String): Boolean {
        val current = _current.value ?: return false
        if (current.threadId != threadId) return false
        _current.value = current.copy(remoteKey = key)
        rememberKey(key)
        return true
    }

    /** 释放登记；不清除持久 key，需在主机确认回收后调用 forgetKey。 */
    fun remove(threadId: String): PreparedSession? {
        val current = _current.value ?: return null
        if (current.threadId != threadId) return null
        _current.value = null
        return current
    }

    /** 首条消息开始发送即提升为正式会话：移除预备标记，避免后续被当作临时会话回收。 */
    fun promote(threadId: String): PreparedSession? {
        val current = remove(threadId) ?: return null
        current.remoteKey?.let { forgetKey(it) }
        return current
    }

    fun forgetKey(key: String) {
        if (pendingKeys.remove(key)) store.save(pendingKeys)
    }

    /** 仍待主机确认回收/已登记的全部预备 key；mergeAgentSessions 必须排除它们。 */
    fun excludedKeys(): Set<String> = pendingKeys.toSet()

    /** 冷启动时遗留的预备标记，连接到主机后逐一尝试安全回收。 */
    fun staleKeys(): List<String> = pendingKeys.toList()

    private fun rememberKey(key: String) {
        if (key.isNotBlank() && pendingKeys.add(key)) store.save(pendingKeys)
    }
}
