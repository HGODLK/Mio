package com.mio.usb

import android.content.*
import android.hardware.usb.UsbManager
import androidx.core.content.ContextCompat
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.driver.UsbSerialProber
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import com.mio.state.permission.PermissionCenter
import com.mio.state.permission.PermissionKind
import com.mio.state.permission.PermissionSubject
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

internal data class SerialDevice(val key: String, val label: String, val port: UsbSerialPort)

/** 模型连接串口时的波特率，省略时为 115200，无效时返回 null。 */
internal fun serialSpeed(text: String?): Int? =
    if (text == null) 115200 else text.toIntOrNull()?.takeIf { it in 300..4000000 }

/** 生命周期跟随应用。设备拔出即关闭对应端口，重插需要重新授权。 */
internal class UsbDevices(private val app: Context, private val scope: CoroutineScope, permissions: PermissionCenter) {
    val approvals = DeviceApprovals(permissions)
    val devices = MutableStateFlow<List<SerialDevice>>(emptyList())
    val sessions = MutableStateFlow<Map<String, SerialSession>>(emptyMap())
    /** 按设备型号保留的收发历史与显示设置；拔插、重连和切换显示方式都不清空。 */
    val links = MutableStateFlow<Map<String, SerialLink>>(emptyMap())
    private fun link(label: String) = links.value[label] ?: SerialLink(label).also { new -> links.update { it + (label to new) } }
    /** 串口页当前查看的设备，只影响显示。 */
    val chosen = MutableStateFlow<SerialChoice?>(null)
    val message = MutableStateFlow("")
    val busy = MutableStateFlow<Set<String>>(emptySet())
    private val deviceTerms = Regex("(?i)usb|ble\\b|蓝牙|串口|设备|局域网|调试|烧录|adb|fastboot|dfu|jtag|esp32|stm32|树莓派|开发板")
    private val manager = app.getSystemService(UsbManager::class.java)
    private val waiting = mutableMapOf<String, Int>()
    private var scan: Job? = null
    /** 系统 USB 授权框每次有结果就加一，供等待中的模型请求继续。 */
    private val settled = MutableStateFlow(0)
    /** 模型连接串口时已获允许，同一会话首次读写不再重复询问。 */
    private val passes = ConcurrentHashMap<String, PermissionSubject>()

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            refresh()
            if (intent.action == UsbManager.ACTION_USB_DEVICE_ATTACHED) attached()
        }
    }
    /** 应用不在前台时系统授权框弹不出来，回前台再补。 */
    private var foreground = false
    private var settle: Job? = null

    /** 常见芯片插入时系统可能先弹自己的授权框，稍等再决定是否申请，避免连弹两次。 */
    private fun attached() {
        settle?.cancel()
        settle = scope.launch {
            delay(700)
            requestAccess()
        }
    }

    fun onForeground(active: Boolean) {
        // 刚插入就失去焦点，说明系统授权框已出现，由它给出结果。
        if (!active && foreground && settle?.isActive == true) {
            settle?.cancel()
            raw.markAsked()
        }
        foreground = active
        if (active) {
            refresh()
            requestAccess()
        }
    }

    private fun requestAccess() {
        if (foreground) raw.authorizeNew()
        else raw.pendingNames().takeIf { it.isNotEmpty() }?.let { UsbNotice.post(app, it) }
    }

    /** 系统授权有了结果：等待中的串口连接继续或给出提示。 */
    private fun permissionSettled() {
        val ready = waiting.toMap()
        for ((key, speed) in ready) {
            val device = devices.value.find { it.key == key }
            if (device == null) { waiting.remove(key); continue }
            waiting.remove(key)
            if (manager?.hasPermission(device.port.device) == true) connect(device, speed)
            else message.value = "未获得 USB 访问权限"
        }
        settled.update { it + 1 }
    }

    val radio = BluetoothLink(app, scope)
    val network = LocalDevices(app, scope)
    val raw = DeviceAccess(app, scope, radio, sessions, ::permissionSettled, approvals::confirm, ::ports, ::open)
    init {
        if (manager != null) {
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
            approvals.retainUsb(usb.deviceList.keys)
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
            raw.authorize(port.device)
            return
        }
        busy.update { it + key }
        scope.launch { establish(usb, device, speed) }
    }

    /** 打开端口并登记会话，调用前须已标记 busy；失败返回 null。 */
    private suspend fun establish(usb: UsbManager, device: SerialDevice, speed: Int): SerialSession? {
        val key = device.key
        val port = device.port
        try {
            val session = withContext(Dispatchers.IO) {
                val connection = checkNotNull(usb.openDevice(port.device))
                try {
                    port.open(connection)
                    port.setParameters(speed, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
                    SerialSession(device.label, port, speed, link(device.label), { confirm(device, it) }) { broken ->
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
            if (devices.value.none { it.key == key }) {
                withContext(Dispatchers.IO) { session.close() }
                return null
            }
            sessions.update { it + (key to session) }
            link(device.label).buffer.event("已连接，波特率 $speed")
            session.start(scope)
            return session
        } catch (_: Exception) {
            message.value = "无法打开串口，请检查设备是否被占用"
            return null
        } finally { busy.update { it - key } }
    }

    /** 供 desk-device list 展示的可连接串口。 */
    private fun ports() = JSONArray(devices.value.map {
        JSONObject().put("port", it.key).put("label", it.label).put("connected", it.key in sessions.value)
    })

    /** 模型从容器请求连接串口：先过系统 USB 授权，再过应用内“串口读写”权限。 */
    private suspend fun open(key: String, speed: Int): JSONObject = withContext(scope.coroutineContext.minusKey(Job)) {
        fun fail(text: String) = JSONObject().put("error", text)
        fun opened(session: SerialSession) = JSONObject().put("id", session.id).put("label", session.label)
            .put("baud", session.speed.value).put("command", session.command)
        val usb = manager ?: return@withContext fail("此设备不支持 USB")
        val target = devices.value.find { it.key == key }
            ?: return@withContext fail("没有这个串口，请用 desk-device list 查看 ports")
        sessions.value[key]?.let { return@withContext opened(it) }
        if (!allowUsb(usb, target)) return@withContext fail("未获得 USB 访问权限，请用户回到 DeskOne 并允许后重试")
        val request = DeviceRequest(PermissionKind.SERIAL, target.label + "\n模型请求连接并读写，波特率 $speed",
            deviceIdentity(target.port.device), target.port.device.deviceName)
        val subject = approvals.subject(request)
        if (!approvals.confirm(request)) return@withContext fail("用户未允许连接此串口")
        // 等待期间设备可能已拔出，或已由用户连接。
        val device = devices.value.find { it.key == key } ?: return@withContext fail("串口已拔出")
        sessions.value[key]?.let { return@withContext opened(it) }
        if (key in busy.value || key in waiting) return@withContext fail("串口正在连接或断开，请稍后重试")
        busy.update { it + key }
        val session = establish(usb, device, speed) ?: return@withContext fail("无法打开串口，请检查设备是否被占用")
        passes[session.id] = subject
        opened(session)
    }

    private suspend fun allowUsb(usb: UsbManager, device: SerialDevice): Boolean {
        fun granted() = runCatching { usb.hasPermission(device.port.device) }.getOrDefault(false)
        if (granted()) return true
        if (!foreground) return false
        val seen = settled.value
        raw.authorize(device.port.device)
        withTimeoutOrNull(45_000) { settled.first { it != seen } }
        return granted()
    }

    private suspend fun confirm(device: SerialDevice, session: SerialSession): Boolean {
        if (session !in sessions.value.values) return false
        val usb = device.port.device
        val request = DeviceRequest(PermissionKind.SERIAL, session.label, deviceIdentity(usb), usb.deviceName, session.id)
        if (passes.remove(session.id) == approvals.subject(request)) return true
        return approvals.confirm(request) && session in sessions.value.values
    }

    /** 主动退出：断开全部串口、蓝牙并拒绝待处理请求，返回后句柄都已关闭。 */
    suspend fun shutdown() {
        waiting.clear()
        passes.clear()
        approvals.cancelAll()
        radio.stopScan()
        radio.disconnect()
        val open = sessions.value.values.toList()
        sessions.value = emptyMap()
        withContext(Dispatchers.IO) { open.forEach { it.close() } }
        links.value = emptyMap()
    }

    fun disconnect(key: String) {
        val session = sessions.value[key] ?: return
        sessions.update { it - key }
        passes.remove(session.id)
        approvals.cancelSession(session.id)
        busy.update { it + key }
        scope.launch {
            withContext(Dispatchers.IO) { session.close() }
            busy.update { it - key }
        }
    }

    fun guide(text: String): String = buildString {
        if (sessions.value.isEmpty() && radio.connected.value.isEmpty() && !deviceTerms.containsMatchIn(text)) return@buildString
        append("设备调试任务用 desk-device list 查看，USB 授权后用 desk-device usb ID lsusb 或将 lsusb 替换为 dfu-util、fastboot、adb、pyusb 脚本。无线调试使用 adb。串口未连接时可自行连接：从 list 的 ports 取端口，运行 desk-device serial open 端口 波特率，再用返回的 command 读写。蓝牙用 desk-device ble list/read/write/notify 或 spp。写入、刷机或擦除前先与用户核对目标和操作。")
        for (session in sessions.value.values) {
            append("\n已连接串口 ${session.label}。用 ${session.command} pty 波特率 创建虚拟串口，或传入脚本路径，脚本内 serial.serial_for_url(os.environ['DESKONE_SERIAL'])。")
        }
    }
}
