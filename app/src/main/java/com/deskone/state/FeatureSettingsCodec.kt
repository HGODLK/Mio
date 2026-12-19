package com.deskone.state

import com.deskone.core.model.SelectedFileEntry
import com.deskone.core.model.AgentFileAccessMode
import org.json.JSONArray
import org.json.JSONObject

/** 全局文件白名单的 JSON 编解码；坏条目跳过，不让一条脏记录拖垮整份设置。 */
internal object SelectedFilesCodec {
    fun encode(entries: List<SelectedFileEntry>): String {
        val array = JSONArray()
        entries.forEach { entry ->
            array.put(
                JSONObject()
                    .put("id", entry.id)
                    .put("uri", entry.uri)
                    .put("name", entry.name)
                    .put("guestPath", entry.guestPath)
                    .put("sizeBytes", entry.sizeBytes),
            )
        }
        return array.toString()
    }

    fun decode(raw: String): List<SelectedFileEntry> = runCatching {
        val array = JSONArray(raw)
        buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val id = item.optString("id").trim()
                val uri = item.optString("uri").trim()
                val name = item.optString("name").trim()
                val guestPath = item.optString("guestPath").trim()
                if (id.isEmpty() || uri.isEmpty() || name.isEmpty() || !guestPath.startsWith("/")) continue
                add(
                    SelectedFileEntry(
                        id = id,
                        uri = uri,
                        name = name,
                        guestPath = guestPath,
                        sizeBytes = item.optLong("sizeBytes", 0L).coerceAtLeast(0L),
                    ),
                )
            }
        }.distinctBy { it.id }
    }.getOrDefault(emptyList())
}

/** 白名单文件写入运行环境时的安全文件名：保留可读原名，替换路径分隔符与控制字符。 */
internal fun selectedFileStoredName(id: String, originalName: String): String {
    val safe = originalName.trim()
        .replace(Regex("""[\u0000-\u001f/\\:*?"<>|]"""), "_")
        .replace(Regex("""\s+"""), " ")
        .trim('.', ' ')
        .take(80)
        .ifBlank { "file" }
    return "$id-$safe"
}

/** 三个读取档位里，只有进入或离开全盘读取才需要重启主机重挂载；其它切换无需重启。 */
internal fun fileModeRequiresRuntimeRestart(from: AgentFileAccessMode, to: AgentFileAccessMode): Boolean =
    from != to && (from == AgentFileAccessMode.FULL_DEVICE || to == AgentFileAccessMode.FULL_DEVICE)
