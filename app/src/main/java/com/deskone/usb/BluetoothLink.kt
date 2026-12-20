package com.deskone.usb

import android.annotation.SuppressLint
import android.bluetooth.*
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Context
import android.net.LocalSocket
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal data class Peer(val device: BluetoothDevice, val name: String, val rssi: Int? = null, val advertisement: String = "")
private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
internal fun hexPayload(value: String): ByteArray {
    require(value.length in 2..1024 && value.length % 2 == 0 && value.all { it.digitToIntOrNull(16) != null })
    return ByteArray(value.length/2) { value.substring(it*2,it*2+2).toInt(16).toByte() }
}

@SuppressLint("MissingPermission")
@Suppress("DEPRECATION")
internal class BluetoothLink(private val app: Context, private val scope: CoroutineScope) {
    private val adapter get() = app.getSystemService(BluetoothManager::class.java)?.adapter
    val peers = MutableStateFlow<Map<String,Peer>>(emptyMap())
    val connected = MutableStateFlow("")
    val message = MutableStateFlow("")
    val attributes = MutableStateFlow<List<BluetoothGattCharacteristic>>(emptyList())
    @Volatile private var gatt: BluetoothGatt? = null
    @Volatile private var spp: BluetoothSocket? = null
    private val lock = Mutex()
    private var scanJob: Job? = null
    private var callback: ScanCallback? = null
    private val replies = Channel<Pair<UUID,String>>(16)
    private val notifications = Channel<Pair<UUID,String>>(128,kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST)

    fun stopScan() {
        scanJob?.cancel()
        callback?.let { runCatching { adapter?.bluetoothLeScanner?.stopScan(it) } }
        callback = null
    }

    fun scan() {
        stopScan()
        runCatching {
            val bt = checkNotNull(adapter?.takeIf { it.isEnabled })
            peers.value = bt.bondedDevices.associate { it.address to Peer(it,it.name ?: it.address) }
            val scanner = checkNotNull(bt.bluetoothLeScanner)
            val listener = object: ScanCallback() {
                override fun onScanFailed(errorCode: Int) { message.value = "扫描失败 · $errorCode" }
                override fun onScanResult(type: Int,result: ScanResult) {
                    if (callback !== this) return
                    val d = result.device
                    val peer = Peer(d,result.scanRecord?.deviceName ?: d.name ?: d.address,result.rssi,
                        result.scanRecord?.bytes?.hex().orEmpty())
                    peers.update { it + (d.address to peer) }
                }
            }
            callback = listener
            scanner.startScan(listener)
            message.value = "正在扫描 BLE · 经典蓝牙请先在系统配对"
            scanJob = scope.launch {
                delay(10000)
                callback = null
                runCatching { scanner.stopScan(listener) }
                if (message.value.startsWith("正在扫描")) message.value = "扫描结束"
            }
        }.onFailure { message.value = "请打开蓝牙并允许扫描" }
    }

    fun disconnect() {
        val old = gatt
        gatt = null
        runCatching { old?.close() }
        val serial = spp
        spp = null
        runCatching { serial?.close() }
        attributes.value = emptyList()
        connected.value = ""
        message.value = ""
    }

    private val events = object: BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt,status: Int,state: Int) {
            scope.launch {
                if (g !== gatt) return@launch
                if (status != 0 || state == BluetoothProfile.STATE_DISCONNECTED) {
                    disconnect()
                    message.value = "BLE 已断开 · $status"
                } else if (state == BluetoothProfile.STATE_CONNECTED && !g.discoverServices()) message.value = "服务发现失败"
            }
        }
        override fun onServicesDiscovered(g: BluetoothGatt,status: Int) {
            if (g !== gatt) return
            attributes.value = g.services.flatMap { it.characteristics }
            message.value = if (status == 0) "BLE 已连接" else "服务发现失败 · $status"
        }
        override fun onCharacteristicRead(g: BluetoothGatt,c: BluetoothGattCharacteristic,status: Int) {
            if (g === gatt) replies.trySend(c.uuid to if (status == 0) c.value.hex() else "error $status")
        }
        override fun onCharacteristicWrite(g: BluetoothGatt,c: BluetoothGattCharacteristic,status: Int) {
            if (g === gatt) replies.trySend(c.uuid to if (status == 0) "ok" else "error $status")
        }
        override fun onDescriptorWrite(g: BluetoothGatt,d: BluetoothGattDescriptor,status: Int) {
            if (g === gatt) replies.trySend(d.characteristic.uuid to if (status == 0) "ok" else "error $status")
        }
        override fun onCharacteristicChanged(g: BluetoothGatt,c: BluetoothGattCharacteristic) {
            if (g === gatt) notifications.trySend(c.uuid to c.value.hex())
        }
    }

    fun connect(peer: Peer, classic: Boolean) {
        stopScan()
        disconnect()
        connected.value = peer.name+" · "+peer.device.address
        message.value = "连接中…"
        runCatching {
            if (classic) {
                val socket = peer.device.createRfcommSocketToServiceRecord(UUID.fromString("00001101-0000-1000-8000-00805f9b34fb"))
                spp = socket
                scope.launch(Dispatchers.IO) {
                    val ok = runCatching { socket.connect() }.isSuccess
                    withContext(Dispatchers.Main) {
                        if (spp === socket) {
                            if (!ok) disconnect()
                            message.value = if (ok) "SPP 已连接 · desk-device spp" else "SPP 连接失败"
                        }
                    }
                }
            } else gatt = checkNotNull(peer.device.connectGatt(app,false,events,BluetoothDevice.TRANSPORT_LE))
        }.onFailure { disconnect(); message.value = "请检查蓝牙权限与设备状态" }
    }

    fun summary() = JSONObject().put("connected",connected.value).put("peers",JSONArray(peers.value.values.map {
        JSONObject().put("name",it.name).put("address",it.device.address).put("rssi",it.rssi).put("advertisement",it.advertisement)
    })).put("gatt",JSONArray(attributes.value.map {
        JSONObject().put("service",it.service.uuid.toString()).put("uuid",it.uuid.toString()).put("properties",it.properties)
    }))

    suspend fun transfer(socket: LocalSocket,args: List<String>) {
        fun send(value: String) = socket.outputStream.write((value+"\n").toByteArray())
        if (args == listOf("ble","list")) return send(summary().toString())
        if (!lock.tryLock()) return send("设备忙")
        try {
            if (args.first()=="spp") {
                val stream = checkNotNull(spp)
                coroutineScope {
                    val writer = launch(Dispatchers.IO) { runCatching { socket.inputStream.copyTo(stream.outputStream) }; runCatching { stream.close() } }
                    try { stream.inputStream.copyTo(socket.outputStream) }
                    finally { socket.close(); writer.cancel(); if (spp === stream) disconnect() }
                }
                return
            }
            val g = checkNotNull(gatt)
            val c = attributes.value.single { it.uuid.toString().equals(args[2],true) }
            while (replies.tryReceive().isSuccess) Unit
            suspend fun result(): String = withTimeout(10000) {
                var r = replies.receive()
                while (r.first != c.uuid) r = replies.receive()
                r.second
            }
            when (args[1]) {
                "read" -> { check(g.readCharacteristic(c)); send(result()) }
                "write" -> {
                    if (c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE == 0)
                        c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                    c.value = hexPayload(args[3])
                    check(g.writeCharacteristic(c))
                    send(result())
                }
                "notify" -> {
                    val desc = checkNotNull(c.getDescriptor(UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")))
                    while (notifications.tryReceive().isSuccess) Unit
                    check(g.setCharacteristicNotification(c,true))
                    try {
                        desc.value = if (c.properties and 16 != 0) BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE else BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
                        check(g.writeDescriptor(desc))
                        val status = result()
                        send(status)
                        if (status == "ok") while (g === gatt) {
                            val item = withTimeoutOrNull(3000) { notifications.receive() }
                            if (item == null) send("") else if (item.first == c.uuid) send(item.second)
                        }
                    } finally {
                        g.setCharacteristicNotification(c,false)
                        desc.value = BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE
                        g.writeDescriptor(desc)
                    }
                }
                else -> send("ble read UUID | write UUID HEX | notify UUID")
            }
        } catch (_: Exception) { runCatching { send("蓝牙操作失败，请检查连接、特征 UUID 和属性") } }
        finally { lock.unlock() }
    }
}
