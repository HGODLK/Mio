package com.deskone.core.storage

import android.content.Context
import com.deskone.core.model.SubagentRuntimeConfig
import com.deskone.core.model.SubagentRuntimeConfigCodec

/**
 * 子代理设置的本地持久化。使用独立偏好文件，避免和既有设置键混在一起；
 * 保存的是非敏感 JSON，主机重启后还会从自己的 subagent-settings.json 读取同一份配置。
 */
class SubagentPreferences(context: Context) {
    private val prefs = context.getSharedPreferences("deskone_subagent_settings", Context.MODE_PRIVATE)

    var config: SubagentRuntimeConfig
        get() = SubagentRuntimeConfigCodec.decode(prefs.getString(KEY_CONFIG, null))
        set(value) {
            prefs.edit().putString(KEY_CONFIG, SubagentRuntimeConfigCodec.encode(value)).apply()
        }

    private companion object {
        const val KEY_CONFIG = "subagent_config_v1"
    }
}