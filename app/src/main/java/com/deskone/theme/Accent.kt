package com.deskone.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

private enum class Accent(val title: String, val day: Color, val night: Color) {
    Blue("雾蓝", LightPalette.accent, DarkPalette.accent),
    Jade("青玉", Color(0xff14695d), Color(0xff87d9c4)),
    Iris("鸢尾", Color(0xff695099), Color(0xffcbb5fa)),
    Clay("陶红", Color(0xff954530), Color(0xffffb49e)),
    Amber("琥珀", Color(0xff815706), Color(0xffefc476))
}

private val choice = mutableStateOf<Accent?>(null)
@Composable
private fun selected(): Accent {
    val context = LocalContext.current
    return choice.value ?: remember {
        val saved = context.getSharedPreferences("appearance", 0).getString("accent", null)
        Accent.entries.find { it.name == saved } ?: Accent.Blue
    }
}

@Composable
internal fun DeskPalette.withAccent(light: Boolean): DeskPalette {
    val value = selected()
    if (value == Accent.Blue) return this
    val tint = if (light) value.day else value.night
    return copy(accent = tint, accentSoft = tint.copy(alpha = 0.14f), sendBg = tint, sendFg = onAccent)
}

@Composable
internal fun AccentChoices() {
    val current = selected()
    val context = LocalContext.current
    Row(Modifier.fillMaxWidth()) {
        Accent.entries.forEach { option ->
            Column(Modifier.weight(1f).clickable {
                restoreAccent(context, option.name)
            }.padding(vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(30.dp).background(option.day, CircleShape), contentAlignment = Alignment.Center) {
                    if (current == option) Text("✓", color = Color.White)
                }
                Text(option.title, fontSize = DeskType.caption, color = LocalDeskPalette.current.textPrimary)
            }
        }
    }
}

internal fun savedAccent(context: android.content.Context): String =
    context.getSharedPreferences("appearance", 0).getString("accent", null) ?: Accent.Blue.name

internal fun restoreAccent(context: android.content.Context, name: String) {
    val option = Accent.entries.find { it.name == name } ?: return
    choice.value = option
    context.getSharedPreferences("appearance", 0).edit().putString("accent", option.name).apply()
}
