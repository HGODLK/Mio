package com.deskone.core.storage

import android.content.Context
import com.deskone.core.model.ChatThread
import java.io.File

/** 会话持久化：仅保存本地文本历史，不保存 API Key。 */
class ConversationStore(context: Context) {
    private val file = File(context.filesDir, "state/threads.json")

    fun load(): List<ChatThread> {
        if (!file.isFile) return emptyList()
        return runCatching { ConversationCodec.decodeThreads(file.readText()) }.getOrDefault(emptyList())
    }

    fun save(threads: List<ChatThread>) {
        file.parentFile?.mkdirs()
        val json = ConversationCodec.encodeThreads(threads)
        val temp = File(file.parentFile, "${file.name}.tmp")
        temp.writeText(json)
        if (!temp.renameTo(file)) {
            file.writeText(json)
            temp.delete()
        }
    }
}
