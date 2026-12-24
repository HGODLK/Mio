package com.mio.ui.terminal

import android.view.KeyEvent
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.mio.data.terminal.TerminalConfig
import com.mio.motion.deskTween
import com.mio.theme.DeskType
import com.mio.theme.MonoFamily
import com.mio.ui.components.SlideRow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private class TerminalKey(val label: String, val name: String, val code: Int = 0, val char: Char? = null, val repeats: Boolean = false)

private val terminalKeys = listOf(
    TerminalKey("Esc", "Esc", KeyEvent.KEYCODE_ESCAPE),
    TerminalKey("Tab", "Tab", KeyEvent.KEYCODE_TAB),
    TerminalKey("Ctrl", "Ctrl"),
    TerminalKey("↑", "上", KeyEvent.KEYCODE_DPAD_UP, repeats = true),
    TerminalKey("↓", "下", KeyEvent.KEYCODE_DPAD_DOWN, repeats = true),
    TerminalKey("←", "左", KeyEvent.KEYCODE_DPAD_LEFT, repeats = true),
    TerminalKey("→", "右", KeyEvent.KEYCODE_DPAD_RIGHT, repeats = true),
    TerminalKey("/", "斜杠", char = '/'),
    TerminalKey("-", "短横线", char = '-'),
    TerminalKey("|", "竖线", char = '|'),
)

/** 软键盘缺少的按键，只在终端唤起软键盘时显示。Ctrl 点一次对下一个按键生效。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TerminalKeys(client: DeskTerminalViewClient?) {
    TerminalFadeCollapse(client?.focused == true && WindowInsets.isImeVisible, Modifier.fillMaxWidth()) {
        SlideRow(Modifier.fillMaxWidth().height(44.dp).padding(horizontal = 8.dp)) {
            for (key in terminalKeys) {
                val control = key.code == 0 && key.char == null
                KeyCap(key, control && client?.control == true) {
                    if (control) client?.run { this.control = !this.control }
                    else if (key.char != null) client?.type(key.char)
                    else client?.press(key.code)
                }
            }
        }
    }
}

@Composable
private fun KeyCap(key: TerminalKey, active: Boolean, onPress: () -> Unit) {
    val press by rememberUpdatedState(onPress)
    var held by remember { mutableStateOf(false) }
    val foreground = Color(TerminalConfig.TERMINAL_FOREGROUND)
    val background by animateColorAsState(foreground.copy(alpha = if (active) .85f else if (held) .28f else .12f), deskTween(110), label = "终端辅助键")
    // 不用 clickable：它会抢走终端的输入焦点，软键盘随之收起。
    Box(Modifier.height(34.dp).widthIn(min = 42.dp).clip(RoundedCornerShape(9.dp)).background(background)
        .semantics {
            role = Role.Button; contentDescription = key.name; selected = active
            onClick { press(); true }
        }
        .pointerInput(key) {
            coroutineScope {
                var repeated = false
                detectTapGestures(onPress = {
                    repeated = false
                    held = true
                    val job = if (key.repeats) launch {
                        delay(380)
                        while (true) { repeated = true; press(); delay(60) }
                    } else null
                    tryAwaitRelease()
                    job?.cancel()
                    held = false
                }, onTap = { if (!repeated) press() })
            }
        }.padding(horizontal = 11.dp), contentAlignment = Alignment.Center) {
        Text(key.label, color = if (active) Color(TerminalConfig.TERMINAL_BACKGROUND) else foreground, fontFamily = MonoFamily, fontSize = DeskType.detail, maxLines = 1)
    }
}
