package com.deskone.usb

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import com.deskone.engine.runtime.*
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class LanService(val title: String, val endpoint: String, val kind: String)

internal fun validEndpoint(value: String): Boolean {
    val host = value.substringBeforeLast(':',"")
    val port = value.substringAfterLast(':').toIntOrNull() ?: return false
    return port in 1..65535 && (host.matches(Regex("[a-zA-Z0-9][a-zA-Z0-9.-]{0,252}")) ||
        host.matches(Regex("""\[[0-9a-fA-F:]+\]""")))
}

@Suppress("DEPRECATION")
internal class LocalDevices(private val app: Context, private val scope: CoroutineScope) {
    val services = MutableStateFlow<List<LanService>>(emptyList())
    val status = MutableStateFlow("")
    val busy = MutableStateFlow(false)
    private val nsd = app.getSystemService(NsdManager::class.java)
    private val listeners = mutableListOf<NsdManager.DiscoveryListener>()
    private val resolving = Mutex()
    private var server: Process? = null

    fun stop() {
        listeners.forEach { runCatching { nsd?.stopServiceDiscovery(it) } }
        listeners.clear()
    }

    fun discover() {
        stop()
        services.value = emptyList()
        for (kind in listOf("adb-tls-pairing","adb-tls-connect","ssh","http","mqtt")) {
            val listener = object: NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(t: String) {}
                override fun onDiscoveryStopped(t: String) {}
                override fun onStartDiscoveryFailed(t: String,e: Int) { status.value = "部分服务发现失败，可手动输入地址" }
                override fun onStopDiscoveryFailed(t: String,e: Int) {}
                override fun onServiceLost(info: NsdServiceInfo) {
                    services.update { list -> list.filterNot { it.title == info.serviceName && it.kind == kind } }
                }
                override fun onServiceFound(info: NsdServiceInfo) {
                    val owner = this
                    scope.launch {
                        resolving.withLock {
                            if (owner !in listeners) return@withLock
                            val result = CompletableDeferred<NsdServiceInfo?>()
                            runCatching {
                                nsd?.resolveService(info,object: NsdManager.ResolveListener {
                                    override fun onResolveFailed(s: NsdServiceInfo,e: Int) { result.complete(null) }
                                    override fun onServiceResolved(s: NsdServiceInfo) { result.complete(s) }
                                })
                            }.onFailure { result.complete(null) }
                            val resolved = withTimeoutOrNull(4000) { result.await() } ?: return@withLock
                            val ip = resolved.host?.hostAddress ?: return@withLock
                            val endpoint = (if (':' in ip) "[$ip]" else ip)+":"+resolved.port
                            if (owner in listeners) services.update {
                                (it+LanService(info.serviceName,endpoint,kind)).distinct().takeLast(60)
                            }
                        }
                    }
                }
            }
            listeners.add(listener)
            runCatching { nsd?.discoverServices("_"+kind+"._tcp.",NsdManager.PROTOCOL_DNS_SD,listener) }
                .onFailure { status.value = "请检查局域网访问权限" }
        }
    }

    private fun process(args: List<String>): Process {
        val root = File(app.filesDir,"runtime/rootfs")
        val tmp = File(app.cacheDir,"proot-tmp").apply { mkdirs() }
        val native = app.applicationInfo.nativeLibraryDir
        val manifest = RuntimeManifest.load(app)
        val tools = deviceTools(app)
        val argv = AgentHostLaunch.prootArgv(native,root,tmp.path,manifest,
            guestArgv = listOf(DEVICE_TOOLS+"/bin/adb")+args,
            hostModules = listOf(tools), overlayTargets = mapOf(tools.name to DEVICE_TOOLS))
        val builder = ProcessBuilder(argv).directory(app.filesDir).redirectErrorStream(true)
        builder.environment().apply {
            clear()
            putAll(AgentHostLaunch.hostEnv(manifest,root,tmp.path,native))
        }
        return builder.start()
    }

    fun adb(action: String, address: String, pin: String = "") {
        if (busy.value || action !in setOf("devices","pair","connect","disconnect")) return
        if (action != "devices" && !validEndpoint(address)) { status.value = "请填写主机地址和端口"; return }
        if (action=="pair" && !pin.matches(Regex("[0-9]{6}"))) { status.value = "请输入六位配对码"; return }
        busy.value = true
        status.value = "正在连接…"
        scope.launch(Dispatchers.IO) {
            try {
                if (server?.isAlive != true) {
                    val daemon = process(listOf("nodaemon","server"))
                    server = daemon
                    scope.launch(Dispatchers.IO) { runCatching { daemon.inputStream.use { it.copyTo(Discard) } } }
                    repeat(40) {
                        if (daemon.isAlive && !File(app.filesDir,"runtime/rootfs/tmp/deskone-adb").exists()) delay(50)
                    }
                }
                val client = process(if (action=="devices") listOf("devices","-l") else listOf(action,address))
                try {
                    client.outputStream.bufferedWriter().use { if (action=="pair") it.write(pin+"\n") }
                    val output = async { client.inputStream.bufferedReader().use { it.readText().take(3000) } }
                    if (!client.waitFor(30,TimeUnit.SECONDS)) error("timeout")
                    val text = output.await().trim()
                    status.value = if (action=="pair") {
                        if (text.contains("Successfully paired",true)) "已配对，请使用无线调试页的连接端口" else "配对失败，请检查配对端口和配对码"
                    } else text.ifBlank { "未收到 ADB 响应" }
                } finally { client.destroy() }
            } catch (_: Exception) { status.value = "ADB 未能完成操作，请检查运行环境和目标设备" }
            finally { busy.value = false }
        }
    }

    private object Discard: java.io.OutputStream() {
        override fun write(b: Int) {}
        override fun write(b: ByteArray, off: Int, len: Int) {}
    }
}
