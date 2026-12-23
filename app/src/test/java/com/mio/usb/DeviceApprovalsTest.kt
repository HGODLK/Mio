package com.mio.usb

import com.mio.state.permission.PermissionCenter
import com.mio.state.permission.PermissionChoice
import com.mio.state.permission.PermissionKind
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DeviceApprovalsTest {
    private val center = PermissionCenter(MemoryStore())
    private var clock = 0L
    private var place = "项目" to "会话"
    private val approvals = DeviceApprovals(center) { clock }.apply { context = { place } }
    private val board = deviceIdentity(0x303a, 0x1001, "A1")

    private fun request(kind: PermissionKind = PermissionKind.USB, connection: String = "usb1", identity: DeviceIdentity = board) =
        DeviceRequest(kind, "开发板", identity, connection)

    @Test
    fun `没有可靠序列号时只认型号`() {
        assertTrue(deviceIdentity(1, 2, "A1").exact)
        for (serial in listOf(null, "", "  ", "0000")) assertEquals(DeviceIdentity("0001:0002", false), deviceIdentity(1, 2, serial))
    }

    @Test
    fun `键鼠存储和集线器不自动申请`() {
        assertFalse(wantsAccess(0, listOf(3)))
        assertFalse(wantsAccess(0, listOf(8)))
        assertFalse(wantsAccess(9, listOf(255)))
        assertTrue(wantsAccess(0, listOf(3, 255)))
        assertTrue(wantsAccess(2, listOf(2, 10)))
    }

    @Test
    fun `并发请求逐个显示且不串答`() = runTest {
        val usb = request(); val serial = request(PermissionKind.SERIAL)
        val first = async { approvals.confirm(usb) }
        val second = async { approvals.confirm(serial) }
        runCurrent()
        assertSame(usb, approvals.pending.value)
        approvals.allow(usb); runCurrent()
        assertTrue(first.await())
        assertSame(serial, approvals.pending.value)
        approvals.deny(serial)
        assertFalse(second.await())
        assertNull(approvals.pending.value)
    }

    @Test
    fun `会话授权不扩大到其他能力会话和设备`() = runTest {
        val usb = request()
        val first = async { approvals.confirm(usb) }
        runCurrent(); approvals.allow(usb, forSession = true)
        assertTrue(first.await())
        assertTrue(approvals.confirm(request()))
        assertFalse(center.allows(approvals.subject(request(PermissionKind.SERIAL))))
        assertFalse(center.allows(approvals.subject(request(identity = deviceIdentity(0x303a, 0x1001, "B2")))))
        place = "项目" to "另一会话"
        assertFalse(center.allows(approvals.subject(request())))
    }

    @Test
    fun `拒绝后短时间不再弹且改策略立即恢复`() = runTest {
        val usb = request()
        val first = async { approvals.confirm(usb) }
        runCurrent(); approvals.deny(usb)
        assertFalse(first.await())
        assertFalse(approvals.confirm(request()))
        approvals.clearDenied()
        val again = async { approvals.confirm(request()) }
        runCurrent()
        assertNotNull(approvals.pending.value)
        approvals.cancelAll()
        assertFalse(again.await())
    }

    @Test
    fun `拔出超时和切会话都不执行`() = runTest {
        val gone = async { approvals.confirm(request()) }
        runCurrent(); approvals.retainUsb(emptySet())
        assertFalse(gone.await())
        clock += 60_000
        val late = async { approvals.confirm(request()) }
        runCurrent(); advanceTimeBy(46_000)
        assertFalse(late.await())
        clock += 60_000
        val usb = request()
        val moved = async { approvals.confirm(usb) }
        runCurrent(); place = "别的项目" to "会话"; approvals.allow(usb)
        assertFalse(moved.await())
    }

    @Test
    fun `从不询问直接放行`() = runTest {
        center.setChoice(PermissionKind.USB, PermissionChoice.ALWAYS)
        assertTrue(approvals.confirm(request()))
        assertNull(approvals.pending.value)
    }
}

private class MemoryStore : PermissionCenter.Store {
    private val values = HashMap<String, String?>()
    override fun read(key: String): String? = values[key]
    override fun write(key: String, value: String?) { values[key] = value }
}
