package com.mio.state

import com.mio.core.model.AgentBackend

internal fun agentMismatch(owner: AgentBackend, active: AgentBackend): Boolean =
    owner != AgentBackend.NONE && active != AgentBackend.NONE && owner != active
