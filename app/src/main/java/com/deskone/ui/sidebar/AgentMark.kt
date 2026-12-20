package com.deskone.ui.sidebar

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.deskone.R
import com.deskone.core.model.AgentBackend
import com.deskone.theme.LocalDeskPalette

/** 品牌标识来自 https://github.com/lobehub/lobe-icons ，只表示会话所属工具。 */
@Composable
internal fun AgentMark(backend: AgentBackend) {
    val icon = when (backend) {
        AgentBackend.DSH -> R.drawable.agent_deepseek
        AgentBackend.CLAUDE_CODE -> R.drawable.agent_claude
        AgentBackend.ANTIGRAVITY -> R.drawable.agent_gemini
        AgentBackend.CODEX -> R.drawable.agent_openai
        AgentBackend.NONE -> return
    }
    Image(painterResource(icon), backend.label, Modifier.padding(end = 6.dp).size(16.dp),
        colorFilter = if (backend == AgentBackend.CODEX) ColorFilter.tint(LocalDeskPalette.current.textPrimary) else null)
}
