package com.deskone.ui.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deskone.AppGraph
import com.deskone.core.model.effortTitle
import com.deskone.state.SettingsSection
import com.deskone.theme.LocalDeskPalette
import com.deskone.theme.MonoFamily
import com.deskone.ui.components.AnchoredPopup
import com.deskone.ui.components.SpringAppear
import androidx.compose.material3.Icon
import com.deskone.theme.DeskType

@Composable
fun ModelPicker(graph: AppGraph) {
    val palette = LocalDeskPalette.current
    val profiles by graph.channels.profiles.collectAsState()
    val selectedId by graph.channels.selectedId.collectAsState()
    val effort by graph.channels.selectedEffort.collectAsState()
    val profile = profiles.firstOrNull { it.id == selectedId } ?: profiles.firstOrNull()
    var expanded by remember { mutableStateOf(false) }
    var anchor by remember { mutableStateOf(Rect.Zero) }

    Box(
        modifier = Modifier.onGloballyPositioned { anchor = it.boundsInWindow() },
    ) {
        Row(
            modifier = Modifier
                .height(32.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(palette.low)
                .clickable { expanded = true }
                .padding(horizontal = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = profile?.modelId ?: "未配置模型",
                color = palette.textSecondary,
                fontSize = DeskType.detail,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.width(132.dp),
            )
            Spacer(Modifier.width(6.dp))
            Box(
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(palette.accentSoft).padding(horizontal = 6.dp, vertical = 2.dp),
            ) {
                Text(effortTitle(effort), color = palette.accent, fontSize = DeskType.caption, fontWeight = FontWeight.SemiBold)
            }
        }
    }

    AnchoredPopup(
        expanded = expanded,
        onDismiss = { expanded = false },
        anchorBounds = anchor,
        modifier = Modifier.width(306.dp),
    ) {
        ModelPopoverCard(graph, onClose = { expanded = false })
    }
}

@Composable
private fun ModelPopoverCard(graph: AppGraph, onClose: () -> Unit) {
    val palette = LocalDeskPalette.current
    val profiles by graph.channels.profiles.collectAsState()
    val selectedId by graph.channels.selectedId.collectAsState()
    val effort by graph.channels.selectedEffort.collectAsState()
    val profile = profiles.firstOrNull { it.id == selectedId } ?: profiles.firstOrNull()
    var page by remember { mutableStateOf(0) }

    LaunchedEffect(selectedId) { page = 0 }

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = palette.container,
        border = BorderStroke(1.dp, palette.strong),
        shadowElevation = 18.dp,
    ) {
        SpringAppear {
            if (page == 0 && profile != null) {
                val levels = profile.reasoningLevels
                val selectedIndex = levels.indexOf(effort).takeIf { it >= 0 } ?: levels.indexOf("high").coerceAtLeast(0)
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 17.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = effortTitle(effort),
                        color = palette.textPrimary,
                        fontSize = DeskType.hero,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = effort,
                        color = palette.accent,
                        fontSize = DeskType.caption,
                        fontFamily = MonoFamily,
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { page = 1 }.padding(horizontal = 8.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(profile.modelId, color = palette.textSecondary, fontSize = DeskType.detail, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.width(5.dp))
                        Text("›", color = palette.textMuted, fontSize = DeskType.title)
                    }
                    Spacer(Modifier.height(10.dp))
                    ReasoningSlider(
                        levels = levels,
                        selectedIndex = selectedIndex,
                        onLevelSelected = { index -> graph.settings.setEffort(profile.id, levels[index]) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "拖动蓝色胶囊调节思考强度 · ${profile.contextWindow / 1000}K 上下文",
                        color = palette.textMuted,
                        fontSize = DeskType.caption,
                    )
                }
            } else if (page == 1) {
                Column(Modifier.fillMaxWidth().padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp)) {
                        Text(
                            "‹ 返回",
                            color = palette.accent,
                            fontSize = DeskType.detail,
                            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { page = 0 }.padding(horizontal = 6.dp, vertical = 4.dp),
                        )
                        Spacer(Modifier.width(5.dp))
                        Text("选择模型", color = palette.textPrimary, fontSize = DeskType.body, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Text(
                            "管理渠道",
                            color = palette.textMuted,
                            fontSize = DeskType.caption,
                            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                                graph.shell.openSettings(SettingsSection.MODEL)
                                onClose()
                            }.padding(horizontal = 6.dp, vertical = 4.dp),
                        )
                    }
                    Spacer(Modifier.height(5.dp))
                    Column(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 300.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        profiles.forEach { item ->
                            val active = item.id == selectedId
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (active) palette.high else Color.Transparent)
                                    .clickable {
                                        graph.settings.selectModel(item.id)
                                        page = 0
                                    }
                                    .padding(horizontal = 9.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(item.modelId, color = palette.textPrimary, fontSize = DeskType.detail, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("${item.provider.shortLabel} · ${item.name}", color = palette.textMuted, fontSize = DeskType.micro, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                if (active) Icon(Icons.Rounded.Check, contentDescription = "当前模型", tint = palette.accent, modifier = Modifier.width(16.dp))
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text("测试渠道与 Key 请在 设置 → 模型渠道 中录入", color = palette.textMuted, fontSize = DeskType.micro, modifier = Modifier.padding(horizontal = 5.dp))
                }
            }
        }
    }
}