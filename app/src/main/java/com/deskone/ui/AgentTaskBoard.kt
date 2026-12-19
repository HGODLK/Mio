package com.deskone.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.deskone.core.model.TaskPhase
import com.deskone.motion.deskTween
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette

@Composable
internal fun PhaseLabel(phase: TaskPhase, label: String = phase.label) {
    val palette = LocalDeskPalette.current
    val tint by animateColorAsState(when (phase) {
        TaskPhase.APPROVAL, TaskPhase.QUESTION, TaskPhase.UNKNOWN -> palette.approval
        TaskPhase.RUNNING -> palette.dshAccent
        TaskPhase.FAILED -> palette.danger
        TaskPhase.DONE -> palette.cdp
        TaskPhase.IDLE -> palette.textMuted
    }, deskTween(160), label = "任务状态")
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        if (phase == TaskPhase.RUNNING) CircularProgressIndicator(Modifier.size(12.dp), color = tint, strokeWidth = 1.5.dp)
        Text(label, color = tint, fontSize = DeskType.caption)
    }
}
