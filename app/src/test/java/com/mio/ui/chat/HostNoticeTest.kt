package com.mio.ui.chat

import com.mio.engine.EngineStatus
import org.junit.Assert.*
import org.junit.Test

class HostNoticeTest {
    @Test fun restartingIsNotFailure() {
        for (phase in listOf("stopping", "installed", "starting", "running")) {
            assertNull(hostFailure(EngineStatus(phase = phase), false))
        }
        assertNotNull(hostFailure(EngineStatus(phase = "starting"), true))
        assertEquals("失败", hostFailure(EngineStatus(phase = "error", error = "失败"), false))
        assertNull(hostFailure(EngineStatus(phase = "running", baseUrl = "local", token = "test"), true))
    }
}
