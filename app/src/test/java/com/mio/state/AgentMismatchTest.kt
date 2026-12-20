package com.mio.state

import com.mio.core.model.AgentBackend
import org.junit.Assert.*
import org.junit.Test

class AgentMismatchTest {
    @Test fun onlyDifferentConfiguredAgentsLockInput() {
        for (owner in AgentBackend.entries) for (active in AgentBackend.entries) {
            if (owner == AgentBackend.NONE || active == AgentBackend.NONE || owner == active)
                assertFalse(agentMismatch(owner, active))
            else assertTrue(agentMismatch(owner, active))
        }
    }
}
