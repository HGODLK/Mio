package com.deskone.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.deskone.AppGraph
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette

@Composable
fun AgentSettingsSection(graph: AppGraph) {
    val palette = LocalDeskPalette.current
    val backend by graph.settings.agentBackend.collectAsState()
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        SettingsGroupTitle("外部 Agent")
        SettingsCard {
            SettingsCardBody {
                Text("当前默认后端：${backend.label}", color = palette.textSecondary, fontSize = DeskType.body)
                Spacer(Modifier.height(8.dp))
                Text("连接 DSH 引擎后，这里显示 Claude Code、Codex 与 Antigravity 的安装和登录状态。", color = palette.textMuted, fontSize = DeskType.caption)
            }
        }
    }
}
