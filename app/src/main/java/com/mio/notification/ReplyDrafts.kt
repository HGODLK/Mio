package com.mio.notification

import com.mio.core.model.ChatThread
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject

/** 通知里写下、尚未确认送达的回复。[delivery] 是对应的发送编号，未受理时为空。 */
internal data class ReplyDraft(val id: String, val thread: String, val text: String, val delivery: String? = null)

/** 收到回复先落盘，确认送达才删除，进程被系统回收也能找回；只供用户手动重发，不会自动发送。 */
internal class ReplyDrafts(private val file: File) {
    private val rows = MutableStateFlow(load())
    private val _visible = MutableStateFlow(rows.value)
    private val tracking = mutableSetOf<String>()
    /** 需要用户处理的草稿，不含正在发送的。 */
    val visible: StateFlow<List<ReplyDraft>> = _visible.asStateFlow()

    @Synchronized fun track(draft: ReplyDraft) {
        tracking += draft.id
        rows.update { list -> list.filterNot { it.id == draft.id } + draft }
        publish()
    }

    /** 发送未完成，交还给用户。 */
    @Synchronized fun release(id: String) {
        tracking -= id
        publish()
    }

    @Synchronized fun remove(id: String) {
        tracking -= id
        rows.update { list -> list.filterNot { it.id == id } }
        publish()
    }

    /** 会话里已有这条消息时以会话为准，不再重复提示。 */
    @Synchronized fun reconcile(threads: List<ChatThread>) {
        val byId = threads.associateBy { it.id }
        rows.update { list -> list.filter { draft ->
            draft.id in tracking || byId[draft.thread]?.let { thread ->
                draft.delivery == null || thread.messages.none { it.clientMessageId == draft.delivery }
            } == true
        } }
        publish()
    }

    private fun publish() {
        _visible.value = rows.value.filter { it.id !in tracking }
        runCatching {
            if (rows.value.isEmpty()) { file.delete(); return@runCatching }
            file.parentFile?.mkdirs()
            val temp = File(file.path + ".tmp")
            temp.outputStream().use { out -> out.write(encode(rows.value).toByteArray()); out.fd.sync() }
            check(temp.renameTo(file))
        }
    }

    private fun load(): List<ReplyDraft> = if (file.isFile) runCatching { decode(file.readText()) }.getOrDefault(emptyList()) else emptyList()

    companion object {
        @Volatile private var shared: ReplyDrafts? = null
        fun of(context: android.content.Context): ReplyDrafts = shared ?: synchronized(this) {
            shared ?: ReplyDrafts(File(context.applicationContext.filesDir, "state/reply-drafts.json")).also { shared = it }
        }

        fun encode(rows: List<ReplyDraft>): String = JSONArray(rows.map {
            JSONObject().put("id", it.id).put("thread", it.thread).put("text", it.text).put("delivery", it.delivery ?: JSONObject.NULL)
        }).toString()

        fun decode(value: String): List<ReplyDraft> = JSONArray(value).let { array ->
            List(array.length()) { array.getJSONObject(it) }.map {
                ReplyDraft(it.getString("id"), it.getString("thread"), it.getString("text"),
                    if (it.isNull("delivery")) null else it.optString("delivery"))
            }
        }
    }
}
