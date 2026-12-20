package com.deskone.usb

import android.app.PendingIntent
import android.content.*
import android.hardware.usb.UsbManager
import androidx.core.content.ContextCompat
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.driver.UsbSerialProber
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class SerialDevice(val key: String, val label: String, val port: UsbSerialPort)
internal class SerialApproval(val label: String, val session: SerialSession? = null) {
    val answer = CompletableDeferred<Boolean>()
}

/** 生命周期跟随应用。设备拔出即关闭对应端口，重插需要重新授权。 */
internal class UsbDevices(private val app: Context, private val scope: CoroutineScope) {
    val devices = MutableStateFlow<List<SerialDevice>>(emptyList())
    val sessions = MutableStateFlow<Map<String, SerialSession>>(emptyMap())
    val approval = MutableStateFlow<SerialApproval?>(null)
    val visible = MutableStateFlow(false)
    val message = MutableStateFlow("")
    val busy = MutableStateFlow<Set<String>>(emptySet())
    private val deviceTerms = Regex("(?i)usb|ble\\b|蓝牙|串口|设备|局域网|调试|烧录|adb|fastboot|dfu|jtag|esp32|stm32|树莓派|开发板")
    private val gate = Mutex()
    private val manager = app.getSystemService(UsbManager::class.java)
    private val permission = app.packageName + ".USB_SERIAL_PERMISSION"
    private val waiting = mutableMapOf<String, Int>()
    private var scan: Job? = null

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == permission) {
                val key = intent.data?.lastPathSegment ?: return
                val speed = waiting.remove(key) ?: return
                val device = devices.value.find { it.key == key }
                if (device != null && manager?.hasPermission(device.port.device) == true) connect(device, speed)
                else message.value = "未获得 USB 访问权限"
            } else refresh()
        }
    }

    val radio = BluetoothLink(app, scope)
    val network = LocalDevices(app, scope)
    val raw = DeviceAccess(app, scope, radio, sessions) { label ->
        gate.withLock {
            val request = SerialApproval(label)
            approval.value = request
            try { withTimeoutOrNull(45000) { request.answer.await() } == true }
            finally { approval.value = null }
        }
    }
    init {
        if (manager != null) {
            ContextCompat.registerReceiver(app, receiver, IntentFilter(permission).apply {
                addDataScheme("deskone-usb")
            }, ContextCompat.RECEIVER_NOT_EXPORTED)
            ContextCompat.registerReceiver(app, receiver, IntentFilter(UsbManager.ACTION_USB_DEVICE_ATTACHED).apply {
                addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            }, ContextCompat.RECEIVER_NOT_EXPORTED)
            refresh()
        }
    }

    fun refresh() {
        raw.refresh()
        val usb = manager ?: return
        scan?.cancel()
        scan = scope.launch {
            val found = withContext(Dispatchers.IO) {
                runCatching {
                    val probe = UsbSerialProber.getDefaultProber()
                    usb.deviceList.values.mapNotNull { device ->
                        probe.probeDevice(device) ?: if (device.vendorId == 0x303a && device.productId == 0x1001)
                            com.hoho.android.usbserial.driver.CdcAcmSerialDriver(device) else null
                    }.flatMap { driver ->
                        driver.ports.map { port ->
                            val device = driver.device
                            val name = driver.javaClass.simpleName.removeSuffix("SerialDriver")
                            val code = "%04x:%04x".format(device.vendorId, device.productId)
                            SerialDevice("${device.deviceId}-${port.portNumber}", "$name · $code · ${port.portNumber + 1}", port)
                        }
                    }
                }.getOrDefault(emptyList())
            }
            devices.value = found
            val keys = found.map { it.key }.toSet()
            waiting.keys.retainAll(keys)
            (sessions.value.keys - keys).forEach(::disconnect)
        }
    }

    fun connect(device: SerialDevice, speed: Int) {
        val usb = manager ?: return
        val key = device.key
        if (key in busy.value || key in sessions.value || key in waiting) return
        val port = device.port
        message.value = ""
        if (!usb.hasPermission(port.device)) {
            waiting[key] = speed
            val intent = Intent(permission, android.net.Uri.parse("deskone-usb://grant/$key")).setPackage(app.packageName)
            runCatching {
                usb.requestPermission(port.device, PendingIntent.getBroadcast(app, 0, intent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            }.onFailure { waiting.remove(key); message.value = "无法申请 USB 授权" }
            return
        }
        busy.update { it + key }
        scope.launch {
            try {
                val session = withContext(Dispatchers.IO) {
                    val connection = checkNotNull(usb.openDevice(port.device))
                    try {
                        port.open(connection)
                        port.setParameters(speed, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
                        SerialSession(device.label, port, speed, ::confirm) { broken ->
                            scope.launch {
                                if (sessions.value[key] === broken) {
                                    message.value = "串口连接已中断"
                                    disconnect(key)
                                }
                            }
                        }
                    } catch (e: Exception) {
                        runCatching { port.close() }
                        connection.close()
                        throw e
                    }
                }
                if (devices.value.none { it.key == key }) withContext(Dispatchers.IO) { session.close() }
                else {
                    sessions.update { it + (key to session) }
                    session.start(scope)
                }
            } catch (_: Exception) {
                message.value = "无法打开串口，请检查设备是否被占用"
            } finally { busy.update { it - key } }
        }
    }

    private suspend fun confirm(session: SerialSession): Boolean = gate.withLock {
        if (session !in sessions.value.values) return false
        val request = SerialApproval(session.label, session)
        approval.value = request
        try { withTimeoutOrNull(45000) { request.answer.await() } == true }
        finally { approval.value = null }
    }

    fun disconnect(key: String) {
        val session = sessions.value[key] ?: return
        sessions.update { it - key }
        approval.value?.takeIf { it.session === session }?.answer?.complete(false)
        busy.update { it + key }
        scope.launch {
            withContext(Dispatchers.IO) { session.close() }
            busy.update { it - key }
        }
    }

    fun guide(text: String): String = buildString {
        if (sessions.value.isEmpty() && radio.connected.value.isEmpty() && !deviceTerms.containsMatchIn(text)) return@buildString
        append("设备调试任务用 desk-device list 查看，USB 授权后用 desk-device usb ID lsusb 或将 lsusb 替换为 dfu-util、fastboot、adb、pyusb 脚本。无线调试使用 adb。蓝牙用 desk-device ble list/read/write/notify 或 spp。写入、刷机或擦除前先与用户核对目标和操作。")
        for (session in sessions.value.values) {
            append("\n已连接串口 ${session.label}。用 ${session.command} pty 波特率 创建虚拟串口，或传入脚本路径，脚本内 serial.serial_for_url(os.environ['DESKONE_SERIAL'])。")
        }
    }
}
