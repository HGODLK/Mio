package com.deskone.ui.settings

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import com.deskone.BuildConfig
import com.deskone.theme.LocalDeskPalette

/** “关于”分类：版本、诊断入口与开源许可。 */
@Composable
internal fun AboutSettingsSection(
    scrollState: ScrollState,
    onOpenRuntime: () -> Unit,
) {
    val palette = LocalDeskPalette.current
    val uriHandler = LocalUriHandler.current
    SettingsPage(scrollState) {
        SettingsGroupTitle("DeskOne", Modifier.searchTarget("about"))
        SettingsCard {
            SettingsRow(
                title = "版本",
                trailing = {
                    Text(
                        text = BuildConfig.VERSION_NAME,
                        color = palette.textSecondary,
                        fontSize = SettingsType.secondary,
                    )
                },
            )
            SettingsRow(
                title = "诊断",
                subtitle = "Agent 主机状态、版本、内存与技术日志",
                onClick = onOpenRuntime,
                trailing = { ChevronMark() },
            )
        }
        SettingsGroupTitle("开源与许可")
        SettingsCard {
            SettingsCardBody {
                SettingsDescription("DeskOne 基于 ccch1mneyyy/dsh-go 二次开发，不是官方应用，也不使用它的 Logo、吉祥物和美术资产。")
            }
            SettingsRow(
                title = "上游仓库",
                subtitle = "github.com/ccch1mneyyy/dsh-go",
                onClick = { uriHandler.openUri("https://github.com/ccch1mneyyy/dsh-go") },
                trailing = { ChevronMark() },
            )
            SettingsRow(
                title = "许可",
                subtitle = "GNU Affero General Public License v3.0（AGPL-3.0）",
            )
        }
    }
}

@Composable
private fun ChevronMark() {
    Icon(
        imageVector = Icons.Rounded.KeyboardArrowRight,
        contentDescription = null,
        tint = LocalDeskPalette.current.textMuted,
        modifier = Modifier.size(18.dp),
    )
}