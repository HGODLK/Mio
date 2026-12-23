package com.mio.usb

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import com.mio.state.permission.PermissionCenter
import com.mio.state.permission.PermissionKind
import com.mio.state.permission.PermissionSubject
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/** 设备的长期身份。没有序列号时只能识别到型号，exact 为 false，界面需说明信任范围。 */
internal data class DeviceIdentity(val value: String, val exact: Boolean)

internal fun deviceIdentity(vendor: Int, product: Int, serial: String?): DeviceIdentity {
    val model = "%04x:%04x".format(vendor, product)
    val number = serial?.trim()?.takeIf { it.isNotEmpty() && it.any { ch -> ch != '0' } }
    return if (number == null) DeviceIdentity(model, false) else DeviceIdentity("$model:$number", true)
}

/** 未获系统授权时读取序列号会抛异常，此时退回型号身份。 */
internal fun deviceIdentity(device: UsbDevice): DeviceIdentity =
    deviceIdentity(device.vendorId, device.productId, runCatching { device.serialNumber }.getOrNull())

private val everyday = setOf(
    UsbConstants.USB_CLASS_AUDIO, UsbConstants.USB_CLASS_HID, UsbConstants.USB_CLASS_PRINTER,
    UsbConstants.USB_CLASS_MASS_STORAGE, UsbConstants.USB_CLASS_HUB, UsbConstants.USB_CLASS_VIDEO,
)

/** 键鼠、耳机、U 盘、集线器等由系统接管，插入时不打扰；手动授权入口不受影响。 */
internal fun wantsAccess(deviceClass: Int, interfaces: List<Int>): Boolean =
    deviceClass != UsbConstants.USB_CLASS_HUB && interfaces.any { it !in everyday }

internal fun wantsAccess(device: UsbDevice): Boolean =
    wantsAccess(device.deviceClass, List(device.interfaceCount) { device.getInterface(it).interfaceClass })

internal class DeviceRequest(
    val kind: PermissionKind,
    val label: String,
    val identity: DeviceIdentity,
    /** 本次物理连接，重插后变化；仅用于会话授权与拔出清理。 */
    val connection: String,
    val session: String? = null,
) {
    val answer = CompletableDeferred<Boolean>()
}

/** 容器侧设备请求的排队与审批。并发请求逐个显示，不会互相串答。 */
internal class DeviceApprovals(
    private val permissions: PermissionCenter,
    private val now: () -> Long = System::currentTimeMillis,
) {
    val pending = MutableStateFlow<DeviceRequest?>(null)
    /** 当前工作区与会话；设备请求来自容器，没有自带会话身份。 */
    var context: () -> Pair<String, String> = { "" to "" }
    private val gate = Mutex()
    private val denied = HashMap<PermissionSubject, Long>()

    fun subject(request: DeviceRequest): PermissionSubject {
        val (workspace, thread) = context()
        val target = if (request.identity.exact) request.identity.value else request.identity.value + "@" + request.connection
        return PermissionSubject(workspace, thread, request.kind, target, request.identity.value)
    }

    suspend fun confirm(request: DeviceRequest): Boolean {
        if (permissions.allows(subject(request))) return true
        return gate.withLock {
            // 排队期间可能已被前一个请求授权，或用户刚拒绝过同一目标。
            val subject = subject(request)
            if (permissions.allows(subject)) return@withLock true
            if (request.answer.isCompleted) return@withLock request.answer.await()
            synchronized(denied) { denied[subject]?.let { if (now() - it < COOLDOWN_MS) return@withLock false else denied.remove(subject) } }
            pending.value = request
            try {
                val allowed = withTimeoutOrNull(TIMEOUT_MS) { request.answer.await() } == true
                if (!allowed) synchronized(denied) { denied[subject] = now() }
                allowed && subject(request) == subject
            } finally { pending.compareAndSet(request, null) }
        }
    }

    fun allow(request: DeviceRequest, forSession: Boolean = false, trust: Boolean = false) {
        if (request.answer.isCompleted) return
        if (forSession) permissions.grant(subject(request))
        if (trust) permissions.trust(request.kind, request.identity.value, request.label.substringBefore('\n'))
        request.answer.complete(true)
    }

    fun deny(request: DeviceRequest) { request.answer.complete(false) }

    fun cancelSession(id: String) { pending.value?.takeIf { it.session == id }?.answer?.complete(false) }

    /** 拔出后，仍在等待的 USB 与串口请求立即失效。 */
    fun retainUsb(connections: Set<String>) {
        pending.value?.takeIf { it.kind != PermissionKind.BLUETOOTH && it.connection !in connections }?.answer?.complete(false)
    }

    fun cancelAll() { pending.value?.answer?.complete(false) }

    /** 用户改动策略后，旧的拒绝冷却不再适用。 */
    fun clearDenied() = synchronized(denied) { denied.clear() }

    private companion object {
        const val TIMEOUT_MS = 45_000L
        const val COOLDOWN_MS = 30_000L
    }
}
