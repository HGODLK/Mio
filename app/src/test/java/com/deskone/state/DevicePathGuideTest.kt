package com.deskone.state

import org.junit.Assert.*
import org.junit.Test

class DevicePathGuideTest {
    @Test fun 只提示实际共享路径并按字面引用特殊目录名() {
        val guide = devicePathHint("/storage/emulated/0", listOf("\$MuMuSharedFolder", "私人目录", "MuMuShared;id"))
        assertTrue(guide.contains("'/sdcard/\$MuMuSharedFolder'"))
        assertTrue(guide.contains("/sdcard/Download"))
        assertFalse(guide.contains("私人目录"))
        assertFalse(guide.contains(";id"))
        assertFalse(devicePathHint("/storage/emulated/0", emptyList()).contains("本机发现"))
    }
}
