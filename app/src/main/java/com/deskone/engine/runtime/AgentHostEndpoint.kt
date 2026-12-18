// Modified for DeskOne: 从 dsh-go 5f65097 的启动日志约定改写为独立 agent-host。
package com.deskone.engine.runtime

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject

/** agent-host 的启动入口：host.json 优先，stdout 的 token URL 作为回落。 */
data class AgentHostEndpoint(
    val baseUrl: String,
    val token: String,
    val pid: Long? = null,
    val version: String? = null,
) {
    val bearer: String get() = "Bearer $token"
}

object AgentHostEndpointParser {
    private val URL = Regex("""https?://(?:127\.0\.0\.1|localhost|\[::1\]):\d+/?\?token=[A-Za-z0-9._~%-]+""")
    private val PARAM = Regex("""[?&#]token=([A-Za-z0-9._~%-]+)""")

    /** host.json（0600）由主机原子写入；字段不全或不是回环地址时视为尚未就绪。 */
    fun fromHostJson(text: String): AgentHostEndpoint? {
        val json = runCatching { JSONObject(text) }.getOrNull() ?: return null
        val rawUrl = json.optString("url").trim().trimEnd('/')
        val token = json.optString("token").trim()
        if (rawUrl.isEmpty() || token.isEmpty()) return null
        val http = runCatching { rawUrl.toHttpUrlOrNull() }.getOrNull() ?: return null
        if ((http.scheme != "http" && http.scheme != "https") || !(http.host == "127.0.0.1" || http.host == "localhost" || http.host == "::1")) return null
        if (http.username.isNotEmpty() || http.password.isNotEmpty() || http.query != null || http.fragment != null) return null
        val base = rawUrl.substringBefore('?').trimEnd('/')
        val pid = json.optLong("pid", 0L).takeIf { it > 0 }
        val version = json.optString("version").takeIf { it.isNotBlank() }
        return AgentHostEndpoint(base, token, pid, version)
    }

    fun fromLaunchLine(line: String): AgentHostEndpoint? {
        val url = URL.find(line)?.value ?: return null
        val token = PARAM.find(url)?.groupValues?.get(1)?.takeIf { it.isNotEmpty() } ?: return null
        return AgentHostEndpoint(url.substringBefore('?').trimEnd('/'), token)
    }

    /** 兼容旧测试名：仅取启动行里的一次性 token，不保留 URL。 */
    internal fun startupToken(line: String): String? = fromLaunchLine(line)?.token
}
