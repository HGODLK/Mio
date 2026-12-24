package com.mio.usb

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mio.motion.deskTween
import com.mio.theme.DeskType
import com.mio.theme.LocalDeskPalette
import com.mio.theme.MonoFamily
import com.mio.ui.chat.PopupCard
import com.mio.ui.chat.PopupDivider
import com.mio.ui.chat.PopupHeading
import com.mio.ui.chat.PopupOption
import com.mio.ui.components.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 串口页统一的单行输入框。 */
@Composable
internal fun SerialInputBox(value: String, onChange: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier,
    keyboard: KeyboardType = KeyboardType.Text, onSend: (() -> Unit)? = null, trailing: (@Composable () -> Unit)? = null) {
    val palette = LocalDeskPalette.current
    Row(modifier.height(38.dp).clip(RoundedCornerShape(11.dp)).background(palette.high), verticalAlignment = Alignment.CenterVertically) {
        BasicTextField(value, onChange, Modifier.weight(1f).padding(horizontal = 11.dp).semantics { contentDescription = placeholder }, singleLine = true,
            textStyle = TextStyle(color = palette.textPrimary, fontSize = DeskType.detail, fontFamily = MonoFamily), cursorBrush = SolidColor(palette.accent),
            keyboardOptions = KeyboardOptions(keyboardType = keyboard, imeAction = if (onSend != null) ImeAction.Send else ImeAction.Done),
            keyboardActions = if (onSend != null) KeyboardActions(onSend = { onSend() }) else KeyboardActions.Default,
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) Text(placeholder, color = palette.textMuted, fontSize = DeskType.detail, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    inner()
                }
            })
        trailing?.invoke()
    }
}

/** 底部固定发送栏；格式与行尾收进输入框右侧的按钮。 */
@Composable
internal fun SerialSend(link: SerialLink, session: SerialSession, active: Boolean) {
    val palette = LocalDeskPalette.current
    val scope = rememberCoroutineScope()
    var error by remember(session) { mutableStateOf<String?>(null) }
    var sending by remember(session) { mutableStateOf(false) }
    val input = remember(link.draft, link.hexInput, link.ending) { parseSerialInput(link.draft, link.hexInput, link.ending) }
    val bytes = (input as? SerialInput.Ready)?.bytes
    val ready = !active && !sending && link.draft.isNotEmpty() && bytes?.isNotEmpty() == true
    // 输入到一半的十六进制必然不完整，停顿后仍有误才提示，避免提示条反复伸缩。
    var hint by remember(session) { mutableStateOf("") }
    LaunchedEffect(input) {
        val reason = (input as? SerialInput.Invalid)?.reason
        if (reason != null) delay(700)
        hint = reason.orEmpty()
    }
    fun send() {
        if (!ready || bytes == null) return
        val draft = link.draft
        sending = true
        scope.launch {
            error = session.send(bytes)
            // 发送期间又输入了新内容时不清掉。
            if (error == null && link.draft == draft) link.draft = ""
            sending = false
        }
    }
    Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        SerialNotice(error ?: hint, danger = true)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SerialInputBox(link.draft, { link.draft = it; error = null }, if (link.hexInput) "十六进制，如 01 A0 FF" else "输入要发送的内容", Modifier.weight(1f),
                onSend = ::send, trailing = { SendFormat(link) })
            val background by animateColorAsState(if (ready) palette.accent else palette.high, deskTween(160), label = "串口发送")
            Box(Modifier.height(38.dp).clip(RoundedCornerShape(11.dp)).background(background).clickable(ready) { send() }.padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
                Text("发送", color = if (ready) palette.onAccent else palette.textMuted, fontSize = DeskType.detail, maxLines = 1)
            }
        }
    }
}

@Composable
private fun SendFormat(link: SerialLink) {
    var open by remember { mutableStateOf(false) }
    var anchor by remember { mutableStateOf(Rect.Zero) }
    Box(BoundsReporter { anchor = it }) {
        DeskIconButton(Icons.Rounded.Tune, "发送格式：${if (link.hexInput) "HEX" else "文本"}，${link.ending.label}", { open = true }, selected = link.hexInput, size = 36.dp, iconSize = 17.dp)
    }
    AnchoredPopup(open, { open = false }, anchor, Modifier.width(188.dp)) {
        PopupCard {
            PopupHeading("发送格式")
            PopupOption("文本", null, !link.hexInput) { link.hexInput = false }
            PopupOption("HEX", null, link.hexInput) { link.hexInput = true }
            PopupDivider()
            PopupHeading("行尾")
            SerialEnding.entries.forEach { PopupOption(it.label, null, it == link.ending) { link.ending = it } }
        }
    }
}
