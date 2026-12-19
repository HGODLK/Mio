package com.deskone.state

import android.content.Context
import com.deskone.core.model.ChatThread
import com.deskone.core.model.ModelSourceRef
import com.deskone.dsh.AgentOption
import com.deskone.dsh.AgentSessionCapabilities
import org.json.JSONArray
import org.json.JSONObject

/**
 * 仅作草稿选项的本地缓存，用于加快空对话框首帧的文字与宽度估算。
 * 初始化完成前不得把这里推测的结果当成会话已就绪的真实能力。
 * 与 SessionChoices 共用 ChoiceStore 抽象，便于在 JVM 单测里用临时目录验证读写。
 */
internal class DraftOptions private constructor(
    private val store: ChoiceStore,
    private val namespace: String,
) {
    /** 生产入口：独立的 composer_capabilities 偏好文件，保持原有键不变。 */
    constructor(context: Context) : this(
        SharedPreferencesChoiceStore(context.getSharedPreferences("composer_capabilities", Context.MODE_PRIVATE)),
        "",
    )

    /** 单测/共享存储入口：加命名空间，避免与 session_choices 的键混淆。 */
    internal constructor(store: ChoiceStore) : this(store, "composer_capabilities/")

    private fun key(thread: ChatThread) =
        namespace + thread.backend.wire + "/" + (ModelSourceRef.fromThread(thread)?.storageKey ?: "legacy")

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
        store.write(key(thread), data.toString())
    }

    fun cachedModels(thread: ChatThread): List<AgentOption> = cachedOptions(thread, "models")

    /** 缓存的平台可选权限模式（只用于草稿首帧，不代表后端已确认）。 */
    fun cachedModes(thread: ChatThread): List<AgentOption> = cachedOptions(thread, "modes")

    private fun cachedOptions(thread: ChatThread, field: String): List<AgentOption> {
        val data = runCatching { JSONObject(store.read(key(thread)) ?: "{}") }.getOrNull() ?: return emptyList()
        val items = data.optJSONArray(field) ?: return emptyList()
        return (0 until items.length()).mapNotNull { index ->
            val item = items.optJSONObject(index) ?: return@mapNotNull null
            runCatching { AgentOption.fromJson(item) }.getOrNull()
        }
    }
}