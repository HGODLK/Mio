package com.deskone.ui.office

import android.webkit.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import java.io.ByteArrayInputStream
import java.io.File

private const val Origin = "https://deskone-office.invalid"

@Suppress("SetJavaScriptEnabled")
@Composable
internal fun LocalOfficeView(file: File, modifier: Modifier) {
    key(file.path, file.lastModified(), file.length()) {
        AndroidView(modifier = modifier, factory = { context ->
            WebView(context).apply {
                settings.apply {
                    javaScriptEnabled = true
                    allowFileAccess = false
                    allowContentAccess = false
                    blockNetworkLoads = true
                    builtInZoomControls = true
                    displayZoomControls = false
                }
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                        val url = request.url
                        val path = url.path.orEmpty()
                        fun deny() = WebResourceResponse("text/plain", "UTF-8", 403, "Denied", emptyMap(), ByteArrayInputStream(byteArrayOf()))
                        if (url.scheme != "https" || url.authority != "deskone-office.invalid" || request.method != "GET") return deny()
                        return runCatching {
                            val type = when (path.substringAfterLast('.')) {
                                "html" -> "text/html"
                                "js", "mjs" -> "text/javascript"
                                "wasm" -> "application/wasm"
                                else -> "application/octet-stream"
                            }
                            val stream = when {
                                path == "/source" && file.length() in 1..100_000_000 -> file.inputStream()
                                path.matches(Regex("/[a-zA-Z0-9_./-]+")) && ".." !in path -> context.assets.open("office$path")
                                else -> return deny()
                            }
                            WebResourceResponse(type, null, 200, "OK", mapOf("Cache-Control" to "no-store"), stream)
                        }.getOrElse { deny() }
                    }
                }
                loadUrl("$Origin/index.html#${file.extension.lowercase()}")
            }
        }, onRelease = { it.stopLoading(); it.destroy() })
    }
}
