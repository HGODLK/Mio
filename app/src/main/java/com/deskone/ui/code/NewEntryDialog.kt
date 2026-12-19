package com.deskone.ui.code

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.unit.dp
import com.deskone.AppGraph
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import com.deskone.ui.components.DeskModalDialog
import com.deskone.ui.settings.SettingsChoice
import com.deskone.ui.settings.SettingsField
import kotlinx.coroutines.launch

internal fun entryPath(parent: String, raw: String): String {
    val name = raw.trim().replace('\\', '/')
    require(name.split('/').all { it.isNotBlank() && it != "." && it != ".." && it.none(Char::isISOControl) }) { "请输入有效名称" }
    return if (parent.isEmpty()) name else "$parent/$name"
}

@Composable
internal fun NewEntryDialog(graph: AppGraph, op: FileOp, project: String, dismiss: () -> Unit) {
    val palette = LocalDeskPalette.current
    val folder = op.title == "新建文件夹"
    val parent = op.source.orEmpty()
    var atRoot by remember { mutableStateOf(parent.isBlank()) }
    var name by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    DeskModalDialog({ if (!saving) dismiss() }, Modifier.widthIn(max = 460.dp).fillMaxWidth(0.92f)) { close ->
        val dir = if (atRoot) "" else parent
        fun create() {
            if (saving || name.isBlank()) return
            error = null
            saving = true
            scope.launch {
                runCatching { graph.workspace.createEntry(entryPath(dir, name), folder) }
                    .onFailure { error = it.message ?: "创建失败" }
                saving = false
                if (error == null) close()
            }
        }
        Text(op.title, color = palette.textPrimary, fontSize = DeskType.title)
        Text("$project / $dir", color = palette.textMuted, fontSize = DeskType.detail)
        SettingsField(if (folder) "文件夹名称" else "文件名", name, { name = it; error = null },
            Modifier.fillMaxWidth().focusRequester(focus).onPreviewKeyEvent {
                if (it.key != Key.Enter && it.key != Key.NumPadEnter) false
                else { if (it.type == KeyEventType.KeyUp) create(); true }
            })
        LaunchedEffect(Unit) { focus.requestFocus() }
        error?.let { Text(it, color = palette.danger, fontSize = DeskType.caption) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (parent.isNotBlank()) SettingsChoice(if (atRoot) "所选目录" else "根目录", false, { atRoot = !atRoot; error = null })
            Spacer(Modifier.weight(1f))
            SettingsChoice("取消", false, close, enabled = !saving)
            SettingsChoice("创建", true, ::create, enabled = !saving && name.isNotBlank())
        }
    }
}
