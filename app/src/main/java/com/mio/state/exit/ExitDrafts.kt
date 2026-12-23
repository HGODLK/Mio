package com.mio.state.exit

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

internal data class EditorDraft(val project: String, val path: String, val text: String, val original: String, val hash: String)

/** 退出时尚未提交的内容。只恢复为草稿，不会自动发送或写回工作区文件。 */
internal data class ExitDrafts(val chats: Map<String, String> = emptyMap(), val editors: List<EditorDraft> = emptyList(),
    /** 聊天草稿里引用的内容快照。 */
    val quotes: List<com.mio.ui.quote.Quote> = emptyList()) {
    fun encode(): String = JSONObject()
        .put("chats", JSONObject(chats))
        .put("editors", JSONArray(editors.map {
            JSONObject().put("project", it.project).put("path", it.path).put("text", it.text)
                .put("original", it.original).put("hash", it.hash)
        })).put("quotes", JSONArray(quotes.map {
            JSONObject().put("id", it.id).put("label", it.label).put("source", it.source).put("text", it.text)
        })).toString()

    /** 先写临时文件再替换，写入中断不会损坏上一份草稿。 */
    fun save(file: File) {
        if (chats.isEmpty() && editors.isEmpty()) { file.delete(); return }
        file.parentFile?.mkdirs()
        val temp = File(file.path + ".tmp")
        temp.outputStream().use { out -> out.write(encode().toByteArray()); out.fd.sync() }
        check(temp.renameTo(file)) { "草稿保存失败" }
    }

    companion object {
        fun decode(value: String): ExitDrafts {
            val root = JSONObject(value)
            val chats = root.getJSONObject("chats")
            val editors = root.getJSONArray("editors")
            return ExitDrafts(chats.keys().asSequence().associateWith { chats.getString(it) },
                List(editors.length()) { editors.getJSONObject(it) }.map {
                    EditorDraft(it.getString("project"), it.getString("path"), it.getString("text"),
                        it.getString("original"), it.getString("hash"))
                }, root.optJSONArray("quotes")?.let { items ->
                    List(items.length()) { items.getJSONObject(it) }.map {
                        com.mio.ui.quote.Quote(it.getString("id"), it.getString("label"), it.getString("source"), it.getString("text"))
                    }
                }.orEmpty())
        }

        fun load(file: File): ExitDrafts =
            if (file.isFile) runCatching { decode(file.readText()) }.getOrDefault(ExitDrafts()) else ExitDrafts()

        /** 排队消息接在已有草稿后面，保持原来的先后顺序。 */
        fun merge(draft: String, queued: List<String>): String =
            (listOf(draft) + queued).filter { it.isNotBlank() }.joinToString("\n\n")
    }
}
