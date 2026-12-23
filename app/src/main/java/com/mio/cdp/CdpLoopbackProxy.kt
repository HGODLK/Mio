package com.mio.cdp

import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.Process
import com.mio.core.model.CdpProxyState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * 把 System WebView 自身的 abstract LocalSocket 原样转发到设备回环 127.0.0.1:9222。
 * HTTP /json/list 与 WebSocket CDP 均由同一字节管道承载，不做协议改写。
 */
class CdpLoopbackProxy(private val port: Int = 9222) {
    private val started = AtomicBoolean(false)
    private val clients = AtomicInteger(0)
    private val executor: ExecutorService = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "deskone-cdp").apply { isDaemon = true }
    }
    private val socketName = "webview_devtools_remote_${Process.myPid()}"
    private val _state = MutableStateFlow(CdpProxyState(socketName = socketName))
    val state: StateFlow<CdpProxyState> = _state.asStateFlow()

    fun start() {
        if (!started.compareAndSet(false, true)) return
        executor.execute { runServer() }
    }

    /** 主动退出时释放监听端口；重新打开后可再次 [start]。 */
    fun stop() {
        runCatching { listening?.close() }
        listening = null
        started.set(false)
        _state.update { it.copy(running = false) }
    }

    @Volatile private var listening: ServerSocket? = null

    private fun runServer() {
        var server: ServerSocket? = null
        try {
            server = ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)), port), 32)
            }
            listening = server
            _state.update { it.copy(running = true, error = null) }
            while (!server.isClosed) {
                val client = try { server.accept() } catch (error: Exception) {
                    _state.update { it.copy(running = false, error = "监听已停止：${error.message}") }
                    break
                }
                executor.execute { handleClient(client) }
            }
        } catch (error: Exception) {
            _state.update { it.copy(running = false, error = "无法监听 127.0.0.1:$port：${error.message}") }
        } finally {
            runCatching { server?.close() }
        }
    }

    private fun handleClient(client: Socket) {
        val count = clients.incrementAndGet()
        _state.update { it.copy(connectedClients = count) }
        val local = LocalSocket()
        try {
            local.connect(LocalSocketAddress(socketName, LocalSocketAddress.Namespace.ABSTRACT))
            val upstream = local
            val done = java.util.concurrent.CompletableFuture<Unit>()
            val first = executor.submit { try { pump(client.getInputStream(), upstream.outputStream) } finally { done.complete(Unit) } }
            val second = executor.submit { try { pump(upstream.inputStream, client.getOutputStream()) } finally { done.complete(Unit) } }
            // 任意一个方向结束即关闭两端，避免 HTTP keep-alive 或 WebSocket 关闭后另一端悬挂。
            runCatching { done.get() }
            runCatching { client.close(); upstream.close() }
            runCatching { first.get(2, java.util.concurrent.TimeUnit.SECONDS) }
            runCatching { second.get(2, java.util.concurrent.TimeUnit.SECONDS) }
        } catch (error: Exception) {
            runCatching { writeServiceUnavailable(client, "WebView 调试 socket 尚未就绪（$socketName）：${error.message}") }
            _state.update { it.copy(error = "上游连接失败：${error.message}") }
        } finally {
            runCatching { local.close() }
            runCatching { client.close() }
            _state.update { it.copy(connectedClients = clients.decrementAndGet().coerceAtLeast(0)) }
        }
    }

    private fun pump(input: InputStream, output: OutputStream) {
        try {
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                if (count == 0) continue
                output.write(buffer, 0, count)
                output.flush()
            }
        } catch (_: Exception) {
            // 任意一端关闭都会结束双向转发。
        }
    }

    private fun writeServiceUnavailable(client: Socket, message: String) {
        val body = "{\"error\":\"${message.replace("\\", "\\\\").replace("\"", "\\\"")}\"}"
        val response = "HTTP/1.1 503 Service Unavailable\r\nContent-Type: application/json; charset=utf-8\r\n" +
            "Content-Length: ${body.toByteArray().size}\r\nConnection: close\r\n\r\n$body"
        client.getOutputStream().apply {
            write(response.toByteArray(Charsets.UTF_8))
            flush()
        }
    }
}