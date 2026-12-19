package com.deskone.state

import android.content.Context
import androidx.core.content.edit
import com.deskone.core.model.ChatThread
import com.deskone.core.model.ModelSourceRef
import com.deskone.dsh.AgentOption
import com.deskone.dsh.AgentSessionCapabilities
import org.json.JSONArray
import org.json.JSONObject

/**
 * 仅作草稿选项的本地缓存，用于加快空对话框首帧的文字与宽度估算。
 * 初始化完成前不得把这里推测的结果当成会话已就绪的真实能力。
 */
internal class DraftOptions(context: Context) {
    private val cache = context.getSharedPreferences("composer_capabilities", Context.MODE_PRIVATE)

    private fun key(thread: ChatThread) =
        thread.backend.wire + "/" + (ModelSourceRef.fromThread(thread)?.storageKey ?: "legacy")

    fun store(thread: ChatThread, caps: AgentSessionCapabilities) {
        fun options(items: List<AgentOption>) = JSONArray().apply {
            items.forEach { put(JSONObject().put("id", it.id).put("label", it.label).put("description", it.description ?: JSONObject.NULL)) }
        }
        val data = JSONObject().put("model", caps.model).put("mode", caps.mode).put("effort", caps.effort)
            .put("models", options(caps.models)).put("modes", options(caps.platformModes())).put("efforts", options(caps.efforts))
            .put("images", caps.images?.let { images ->
                JSONObject().put("maxImagesPerMessage", images.maxImagesPerMessage)
                    .put("maxImageBytes", images.maxImageBytes)
                    .put("maxMessageImageBytes", images.maxMessageImageBytes)
                    .put("maxImageDimension", images.maxImageDimension)
            } ?: JSONObject.NULL)
        cache.edit { putString(key(thread), data.toString()) }
    }

    fun cachedModels(thread: ChatThread): List<AgentOption> {
        val data = runCatching { JSONObject(cache.getString(key(thread), "{}") ?: "{}") }.getOrNull() ?: return emptyList()
        val items = data.optJSONArray("models") ?: return emptyList()
        return List(items.length()) { AgentOption.fromJson(items.getJSONObject(it)) }
    }
}