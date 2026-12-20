package com.mio.engine.runtime

import com.mio.core.model.AgentFileAccessMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** PhoneStorage 的纯策略部分：不触碰 Android API，只验证全盘挂载的准入条件。 */
class PhoneStoragePolicyTest {
    private val available = listOf("/storage/emulated/0:/sdcard", "/storage", "/mnt/shared/MuMuShared")

    @Test fun onlyFullDeviceWithGrantAllowsPhoneStorageBinds() {
        assertTrue(PhoneStorage.shouldBind(AgentFileAccessMode.FULL_DEVICE, true))
        assertFalse(PhoneStorage.shouldBind(AgentFileAccessMode.FULL_DEVICE, false))
        assertFalse(PhoneStorage.shouldBind(AgentFileAccessMode.WORKSPACE_ONLY, true))
        assertFalse(PhoneStorage.shouldBind(AgentFileAccessMode.WORKSPACE_ONLY, false))
        assertFalse(PhoneStorage.shouldBind(AgentFileAccessMode.SELECTED_FILES, true))
        assertFalse(PhoneStorage.shouldBind(AgentFileAccessMode.SELECTED_FILES, false))
    }

    @Test fun bindsForReturnsAvailableBindsOnlyWhenAllowed() {
        assertEquals(available, PhoneStorage.bindsFor(AgentFileAccessMode.FULL_DEVICE, true) { available })

        var probed = false
        val denied = PhoneStorage.bindsFor(AgentFileAccessMode.FULL_DEVICE, false) {
            probed = true
            available
        }
        assertTrue(denied.isEmpty())
        assertFalse("未授权时不应探测宿主路径", probed)

        val workspace = PhoneStorage.bindsFor(AgentFileAccessMode.WORKSPACE_ONLY, true) {
            probed = true
            available
        }
        assertTrue(workspace.isEmpty())
        assertFalse("非全盘模式不应探测宿主路径", probed)

        val selected = PhoneStorage.bindsFor(AgentFileAccessMode.SELECTED_FILES, true) {
            probed = true
            available
        }
        assertTrue(selected.isEmpty())
        assertFalse("仅选择文件模式不应探测宿主路径", probed)
    }

    @Test fun guestPathStaysSdcard() {
        assertEquals("/sdcard", PhoneStorage.GUEST_PATH)
    }

    @Test fun fullReadOnlyOpensOnAndroid11AndAbove() {
        // Android 10 及以下的 legacy 存储无法隔离 Android/data、Android/obb，全盘读取不开放。
        assertFalse(PhoneStorage.supportsFullRead(26))
        assertFalse(PhoneStorage.supportsFullRead(29))
        assertTrue(PhoneStorage.supportsFullRead(30))
        assertTrue(PhoneStorage.supportsFullRead(35))
    }
}
