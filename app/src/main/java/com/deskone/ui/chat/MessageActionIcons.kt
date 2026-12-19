package com.deskone.ui.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CallSplit
import com.deskone.ui.components.DeskIconButton
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.ui.unit.dp
import com.deskone.theme.LocalDeskPalette
import kotlinx.coroutines.delay

/** 消息与回复下方的轻量图标操作槽位。 */
@Composable
internal fun MessageActionIconBar(
    copyText: String,
    copyDescription: String,
    onBranch: () -> Unit,
    onEdit: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    if (copyText.isBlank()) return
    val palette = LocalDeskPalette.current
    val context = LocalContext.current
    var copied by remember(copyText) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1400)
            copied = false
        }
    }
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(RoundedCornerShape(8.dp))
                .clickable {
                    copyToClipboard(context, copyText)
                    copied = true
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                contentDescription = if (copied) "已复制" else copyDescription,
                tint = if (copied) palette.cdp else palette.textMuted,
                modifier = Modifier.size(15.dp),
            )
        }
        if (onEdit != null) DeskIconButton(Icons.Rounded.Edit, "编辑并从这里重新开始", onEdit, size = 28.dp, iconSize = 16.dp)
        DeskIconButton(Icons.Rounded.CallSplit, "从这里分叉为新草稿", onBranch, size = 28.dp, iconSize = 16.dp)
    }
}
