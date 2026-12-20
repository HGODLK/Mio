package com.deskone.ui.settings

import androidx.compose.foundation.ScrollState
import androidx.compose.material3.Switch
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import com.deskone.state.OfficeController

@Composable
internal fun OfficeSettingsSection(office: OfficeController, scroll: ScrollState) {
    val enabled by office.preferCollabora.collectAsState()
    SettingsPage(scroll) {
        SettingsCard(Modifier.searchTarget("office-engine")) {
            SettingsRow("默认使用 Collabora", "直接在 Office 面板中渲染。关闭后使用快速预览。",
                onClick = { office.preferCollabora(!enabled) }) {
                Switch(checked = enabled, onCheckedChange = office::preferCollabora)
            }
        }
    }
}
