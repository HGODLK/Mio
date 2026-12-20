package com.mio.data.browser

import com.mio.core.model.ToolCallState
import com.mio.core.model.ToolCallStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CaptureOwnerTest {
    private val tool = ToolCallState("a", "browser", """{"action":"screenshot"}""", startedAtMs = 90)
    private fun capture(id: String? = null) = BrowserCapture("c", "t", byteArrayOf(1), 1, 1, 1, 1, null, 0, 100, id)

    @Test fun matchesDelayedEventsOnlyInsideTheCaptureWindow() {
        val done = tool.copy(status = ToolCallStatus.SUCCESS, endedAtMs = 110)
        assertEquals("a", capture().owner(listOf(done)))
        assertNull(capture().owner(listOf(done.copy(endedAtMs = 99))))
        assertNull(capture().owner(listOf(done.copy(startedAtMs = 101))))
        assertNull(runningCaptureOwner(listOf(done)))
    }

    @Test fun avoidsGuessingBetweenConcurrentTools() {
        val pair = listOf(tool, tool.copy(id = "b"))
        assertNull(runningCaptureOwner(pair))
        assertNull(capture().owner(pair))
        assertEquals("b", capture("b").owner(pair))
        assertEquals("a", runningCaptureOwner(listOf(tool, tool.copy(id = "c", name = "bash"))))
    }
}
