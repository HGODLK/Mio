package com.mio.usb

import android.app.PendingIntent
import android.content.*
import android.hardware.usb.*
import android.net.LocalServerSocket
import android.net.LocalSocket
import android.os.ParcelFileDescriptor
import android.os.Process
import androidx.core.content.ContextCompat
import com.mio.engine.runtime.deviceSocket
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

internal fun interfaceName(cls: Int, sub: Int, protocol: Int): String = when {
    cls == 255 && sub == 66 && protocol == 1 -> "ADB"
    cls == 255 && sub == 66 && protocol == 3 -> "Fastboot"
    cls == 254 && sub == 1 -> "DFU"
    cls == 3 -> "HID"
    cls == 2 || cls == 10 -> "CDC"
    cls == 8 -> "存储"
    cls == 255 -> "厂商接口"
    else -> "接口 $cls"
}

internal data class UsbEntry(val device: UsbDevice, val allowed: Boolean) {
    val id = device.deviceId.toString()
    val code = "%04x:%04x".format(device.vendorId,device.productId)
    val ports = List(device.interfaceCount) { device.getInterface(it) }
    val kinds = ports.map { interfaceName(it.interfaceClass,it.interfaceSubclass,it.interfaceProtocol) }.distinct()
    val label = listOfNotNull(when(code) {
        "303a:1001" -> "Espressif 原生 USB Serial/JTAG"
        "0483:df11" -> "STM32 DFU"
        else -> device.productName?.take(52)
    },code).joinToString(" · ")
    fun info() = JSONObject().put("id",id).put("vidPid",code).put("name",label).put("authorized",allowed)
        .put("interfaces",JSONArray(ports.map { iface ->
            JSONObject().put("id",iface.id).put("class",iface.interfaceClass).put("subclass",iface.interfaceSubclass)
                .put("protocol",iface.interfaceProtocol).put("endpoints",JSONArray(List(iface.endpointCount) {
                    val ep = iface.getEndpoint(it)
                    JSONObject().put("address",ep.address).put("type",ep.type).put("packet",ep.maxPacketSize)
                }))
        }))
}

internal class DeviceAccess(
    private val app: Context, private val scope: CoroutineScope, private val radio: BluetoothLink,
    private val sessions: StateFlow<Map<String,SerialSession>>,
    private val settled: () -> Unit,
    private val confirm: suspend (DeviceRequest) -> Boolean,
    private val ports: () -> JSONArray,
    private val open: suspend (String, Int) -> JSONObject,
) {
    val usb = MutableStateFlow<List<UsbEntry>>(emptyList())
    val error = MutableStateFlow("")
    private val manager = app.getSystemService(UsbManager::class.java)
    private val permission = app.packageName+".RAW_PERMISSION"
    private var scan: Job? = null
    /** 已经发起过系统授权的连接；拔出后才允许再次自动申请。 */
    private val asked = mutableSetOf<String>()
    init {
        ContextCompat.registerReceiver(app,object: BroadcastReceiver() {
            override fun onReceive(context: Context,intent: Intent) { refresh(); settled() }
        },IntentFilter(permission),ContextCompat.RECEIVER_NOT_EXPORTED)
        scope.launch(Dispatchers.IO) {
            val slots = Semaphore(6)
            try {
                LocalServerSocket(deviceSocket).use { server ->
                    while (isActive) {
                        val socket = server.accept()
                        if (socket.peerCredentials.uid != Process.myUid() || !slots.tryAcquire()) {
                            socket.close()
                            continue
                        }
                        launch {
                            try { socket.use { respond(it) } }
                            catch (_: Exception) { /* 客户端结束或设备拔出。 */ }
                            finally { slots.release() }
                        }
                    }
                }
            } catch (_: Exception) { error.value = "设备通道不可用" }
        }
    }

    fun refresh() {
        val host = manager ?: return
        scan?.cancel()
        scan = scope.launch {
            usb.value = withContext(Dispatchers.IO) {
                runCatching { host.deviceList.values.map { UsbEntry(it,host.hasPermission(it)) }.sortedBy { it.id } }.getOrDefault(emptyList())
            }
        }
    }

    /** 自动申请尚未授权的调试类设备；同一物理设备只申请一次，返回本次申请的设备。 */
    fun authorizeNew(): List<UsbEntry> {
        val host = manager ?: return emptyList()
        val present = runCatching { host.deviceList.values.toList() }.getOrDefault(emptyList())
        asked.retainAll(present.mapTo(HashSet()) { it.deviceName })
        return present.filter { wantsAccess(it) && !host.hasPermission(it) && it.deviceName !in asked }
            .map { UsbEntry(it,false) }.onEach { authorize(it.device) }
    }

    /** 系统已就当前设备询问过用户，不再自动申请。 */
    fun markAsked() {
        runCatching { manager?.deviceList?.values?.forEach { if (wantsAccess(it)) asked += it.deviceName } }
    }

    fun pendingNames(): List<String> {
        val host = manager ?: return emptyList()
        return runCatching { host.deviceList.values.filter { wantsAccess(it) && !host.hasPermission(it) && it.deviceName !in asked } }
            .getOrDefault(emptyList()).map { UsbEntry(it,false).label }
    }

    fun authorize(entry: UsbEntry) = authorize(entry.device)

    fun authorize(device: UsbDevice) {
        asked += device.deviceName
        runCatching {
            manager?.requestPermission(device,PendingIntent.getBroadcast(app,device.deviceId,
                Intent(permission).setPackage(app.packageName),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        }.onFailure { error.value = "无法申请设备权限" }
    }

    private suspend fun respond(socket: LocalSocket) {
        socket.soTimeout = 8000
        val line = StringBuilder()
        while (line.length < 2048) {
            val b = socket.inputStream.read()
            if (b < 0) return
            if (b == 10) break
            line.append(b.toChar())
        }
        if (line.length >= 2048) return
        val args = line.split(" ")
        if (args.any { it.isEmpty() || it.any { ch -> ch.code !in 33..126 } }) return
        when(args.first()) {
            "list" -> socket.outputStream.write(JSONObject().put("usb",JSONArray(usb.value.map { it.info() }))
                .put("serial",JSONArray(sessions.value.values.map { JSONObject().put("id",it.id).put("label",it.label).put("baud",it.speed.value) }))
                .put("ports",ports())
                .put("bluetooth",radio.summary()).toString().toByteArray())
            "open" -> {
                val speed = serialSpeed(args.getOrNull(2))
                val reply = if (args.size !in 2..3 || speed == null) JSONObject().put("error","端口或波特率无效")
                    else open(args[1],speed)
                socket.outputStream.write(reply.toString().toByteArray())
            }
            "usb" -> {
                val host = manager ?: return
                val entry = usb.value.find { it.id == args.getOrNull(1) && it.allowed } ?: return
                if (!confirm(DeviceRequest(com.mio.state.permission.PermissionKind.USB,
                        entry.label + "\n允许进程访问该设备的全部 USB 接口，直到进程关闭句柄或设备拔出。",
                        deviceIdentity(entry.device), entry.device.deviceName))) return
                val current = host.deviceList[entry.device.deviceName] ?: return
                if (!host.hasPermission(current) || current.vendorId != entry.device.vendorId || current.productId != entry.device.productId) return
                val connection = host.openDevice(current) ?: return
                try {
                    ParcelFileDescriptor.fromFd(connection.fileDescriptor).use { copy ->
                        socket.setFileDescriptorsForSend(arrayOf(copy.fileDescriptor))
                        socket.outputStream.write(1)
                    }
                } finally { connection.close() }
            }
            "ble","spp" -> {
                val target = radio.connected.value
                if (args != listOf("ble","list") && !confirm(DeviceRequest(com.mio.state.permission.PermissionKind.BLUETOOTH,
                        "蓝牙 · "+target+"\n操作："+args.take(4).joinToString(" "),
                        DeviceIdentity(target.substringAfterLast(" · "), true), target))) return
                if (target != radio.connected.value) return
                socket.soTimeout = 0
                radio.transfer(socket,args)
            }
        }
    }
}
