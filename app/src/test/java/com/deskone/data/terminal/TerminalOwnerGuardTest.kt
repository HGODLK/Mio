package com.deskone.data.terminal

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalOwnerGuardTest {
    @Test
    fun acceptsOnlySelectedOwnerCurrentGenerationAndRunningSession() {
        assertTrue(TerminalOwnerGuard.accepts("ws-a", "ws-a", 3L, 3L, running = true))
        assertFalse(TerminalOwnerGuard.accepts("ws-a", "ws-b", 3L, 3L, running = true))
        assertFalse(TerminalOwnerGuard.accepts("ws-b", "ws-a", 3L, 3L, running = true))
        assertFalse(TerminalOwnerGuard.accepts("ws-a", "ws-a", 4L, 3L, running = true))
        assertFalse(TerminalOwnerGuard.accepts("ws-a", "ws-a", 3L, 2L, running = true))
        assertFalse(TerminalOwnerGuard.accepts("ws-a", "ws-a", 3L, 3L, running = false))
    }

    @Test
    fun rejectsMissingOwnersAndInvalidGeneration() {
        assertFalse(TerminalOwnerGuard.accepts(null, "ws-a", 1L, 1L, running = true))
        assertFalse(TerminalOwnerGuard.accepts("", "ws-a", 1L, 1L, running = true))
        assertFalse(TerminalOwnerGuard.accepts("ws-a", null, 1L, 1L, running = true))
        assertFalse(TerminalOwnerGuard.accepts("ws-a", "", 1L, 1L, running = true))
        assertFalse(TerminalOwnerGuard.accepts("ws-a", "ws-a", 0L, 0L, running = true))
        assertFalse(TerminalOwnerGuard.accepts("ws-a", "ws-a", -1L, -1L, running = true))
    }
}
