package com.mio.ui.command

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.mio.theme.LocalDeskPalette
import com.mio.ui.components.GlassPrompt
import com.mio.ui.task.TaskAction

@Composable
internal fun CommandConfirm() {
    val command by pendingCommand.collectAsState()
    val shown = command ?: return
    val palette = LocalDeskPalette.current
    GlassPrompt({ pendingCommand.value = null }, { Text(shown.title) }, { Text(shown.confirm.orEmpty(), color = palette.textSecondary) },
        { close -> TaskAction("确定", palette.danger) { close(); shown.run() } }, { close -> TaskAction("取消", palette.textSecondary, onClick = close) })
}

/** 最近使用的命令编号，只保存在本机。 */
internal class CommandRecents(context: android.content.Context) {
    private val prefs = context.getSharedPreferences("commands", android.content.Context.MODE_PRIVATE)
    fun read(): List<String> = prefs.getString("recent", "").orEmpty().split('\n').filter { it.isNotEmpty() }
    fun add(id: String) = prefs.edit().putString("recent", (listOf(id) + (read() - id)).take(8).joinToString("\n")).apply()
}
