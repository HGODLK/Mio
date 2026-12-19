package com.deskone.motion

import org.junit.Assert.*
import org.junit.Test

class FrameDeadlineTest {
    @Test fun samplesWithoutSlowingAnimation() {
        for (hz in listOf(60, 90, 120, 144)) for (fps in listOf(0, 30, 60, 90, 120)) {
            val gate = FrameDeadline()
            val count = (0 until hz).count {
                val frame = it * 1_000_000_000L / hz
                gate.allows(frame, fps).also { sent -> assertEquals(sent, gate.allows(frame, fps)) }
            }
            assertEquals(if (fps == 0) hz else minOf(hz, fps), count)
        }
    }

    @Test fun resumesWithoutBurst() {
        val gate = FrameDeadline()
        assertTrue(gate.allows(0, 30))
        assertTrue(gate.allows(30_000_000_000, 30))
        assertFalse(gate.allows(30_005_000_000, 30))
        assertTrue(gate.allows(30_005_000_000, 120))
    }
}
