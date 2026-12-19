package com.deskone.ui.settings

import android.content.Context
import org.json.JSONArray

/** 服务商列表在本机的展示顺序偏好；只保存非敏感的服务商 ID，不改主机渠道与绑定。 */
internal class ProviderOrderStore(context: Context) {
    private val prefs = (context.applicationContext ?: context).getSharedPreferences("deskone_settings_ui", Context.MODE_PRIVATE)

    fun load(): List<String> {
        val raw = prefs.getString(KEY_ORDER, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index -> array.optString(index).takeIf { it.isNotBlank() } }
        }.getOrDefault(emptyList())
    }

    fun save(ids: List<String>) {
        prefs.edit().putString(KEY_ORDER, JSONArray(ids).toString()).apply()
    }

    private companion object {
        const val KEY_ORDER = "provider_order"
    }
}