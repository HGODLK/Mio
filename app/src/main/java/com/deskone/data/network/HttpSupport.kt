package com.deskone.data.network

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.net.Proxy
import java.util.concurrent.TimeUnit

object HttpSupport {
    val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

    fun client(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        // 本地 DSH 与云端渠道均直连；忽略 MuMu/系统残留的无效回环代理。
        .proxy(Proxy.NO_PROXY)
        .build()

    fun errorText(response: Response, secret: String? = null, limit: Int = 16 * 1024): String {
        val body = runCatching { response.body?.source()?.let { source ->
            source.request(limit.toLong())
            source.buffer.clone().readUtf8()
        } }.getOrNull().orEmpty()
        return Redactor.message(body.ifBlank { response.message }, secret)
    }

    fun addCommonHeaders(builder: Request.Builder): Request.Builder = builder
        .header("User-Agent", "DeskOne/0.0.1 Android")
        .header("Accept", "application/json, text/event-stream")
}

internal object Redactor {
    fun message(raw: String, secret: String? = null, limit: Int = 16 * 1024): String {
        var text = raw.take(limit)
        if (!secret.isNullOrBlank()) text = text.replace(secret, "[redacted]")
        return text.replace(Regex("""(?i)(bearer\s+)[A-Za-z0-9._~+/=-]+"""), "$1[redacted]")
            .replace(Regex("""(?i)(api[-_]?key\s*[:=]\s*)[^\s,;"']+"""), "$1[redacted]")
    }
}
