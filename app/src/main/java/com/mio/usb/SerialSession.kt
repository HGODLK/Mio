package com.mio.usb

import android.net.LocalServerSocket
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.Process
import com.hoho.android.usbserial.driver.UsbSerialPort
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

internal class SerialSession(
    val label: String,
    private val port: UsbSerialPort,
    baud: Int,
    private val link: SerialLink,
    private val approval: suspend (SerialSession) -> Boolean,
    private val failed: (SerialSession) -> Unit,
) {
    val id = UUID.randomUUID().toString().replace("-", "")
    val command = "desk-device serial $id"
    val speed = MutableStateFlow(baud)
    val active = MutableStateFlow(false)
    val status = MutableStateFlow("")
    private val server = LocalServerSocket("deskone-usb-$id")
    private val closed = AtomicBoolean()
    @Volatile private var client: LocalSocket? = null
    @Volatile private var protocol: SerialProtocol? = null

    fun start(scope: CoroutineScope) {
        scope.launch(Dispatchers.IO) {
            try {
                while (isActive && !closed.get()) server.accept().use { socket ->
                    client = socket
                    try {
                        if (closed.get() || socket.peerCredentials.uid != Process.myUid()) return@use
                        if (!approval(this@SerialSession) || closed.get()) return@use
                        active.value = true
                        link.buffer.event("容器开始读写，监视暂停")
                        socket.soTimeout = 120000
                        val output = socket.outputStream
                        val bridge = SerialProtocol(output, { port.write(it, 5000) }, ::configure, ::control) {
                            runCatching { port.purgeHwBuffers(it and 2 != 0, it and 1 != 0) }
                        }
                        output.write(1)
                        status.value = ""
                        protocol = bridge
                        bridge.serve(socket.inputStream)
                    } catch (_: Exception) {
                        if (!closed.get()) status.value = "串口通信中断，请检查连接和波特率"
                    } finally {
                        protocol = null
                        client = null
                        if (active.value && !closed.get()) link.buffer.event("容器已交还串口")
                        active.value = false
                    }
                }
            } catch (_: Exception) {
                if (!closed.get()) failed(this@SerialSession)
            }
        }
        scope.launch(Dispatchers.IO) {
            try {
                val data = ByteArray(16384)
                while (isActive && !closed.get()) {
                    val n = port.read(data, 120)
                    val bridge = protocol
                    if (bridge != null) {
                        if (n > 0) runCatching { bridge.receive(data, n) }.onFailure {
                            if (bridge === protocol) runCatching { client?.close() }
                        }
                        continue
                    }
                    // 只在这一处读取并保存原始字节，文本、HEX 和波形都从缓冲解码。
                    if (n > 0) link.buffer.append(SerialFlow.IN, data.copyOf(n))
                }
            } catch (_: Exception) {
                if (!closed.get()) failed(this@SerialSession)
            }
        }
    }

    fun changeSpeed(scope: CoroutineScope, value: Int) {
        scope.launch(Dispatchers.IO) {
            if (!active.value) runCatching { configure(value) }.onFailure { status.value = "设备不支持此波特率" }
        }
    }

    private val writing = kotlinx.coroutines.sync.Mutex()

    /** 整包写出并记录；容器占用时拒绝，不与它混写。返回失败原因。 */
    suspend fun send(bytes: ByteArray): String? = withContext(Dispatchers.IO) {
        writing.withLock {
            if (closed.get()) return@withLock "串口已断开"
            if (active.value) return@withLock "容器正在使用串口"
            runCatching { port.write(bytes, 5000) }.fold({ link.buffer.append(SerialFlow.OUT, bytes); null }, { "发送失败，请检查连接" })
        }
    }

    private fun configure(value: Int): Int {
        if (value in 300..4000000 && value != speed.value) {
            port.setParameters(value, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
            speed.value = value
            link.buffer.event("波特率 $value")
        }
        return speed.value
    }

    private fun control(value: Int): Boolean {
        when (value) {
            1 -> Unit
            5, 6 -> port.setBreak(value == 5)
            8, 9 -> port.dtr = value == 8
            11, 12 -> port.rts = value == 11
            else -> return false
        }
        return true
    }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { client?.close() }
        runCatching { LocalSocket().use { it.connect(LocalSocketAddress("deskone-usb-$id")) } }
        runCatching { server.close() }
        runCatching { port.close() }
        link.buffer.event("已断开")
    }
}
