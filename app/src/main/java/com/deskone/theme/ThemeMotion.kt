package com.deskone.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.unit.dp
import com.deskone.motion.deskTween
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

@Composable
internal fun animatedDeskPalette(light: Boolean): DeskPalette {
    val p = animateFloatAsState(if (light) 1f else 0f, deskTween(240), label = "主题配色").value
    if (p == 0f) return DarkPalette
    if (p == 1f) return LightPalette
    return DeskPalette(
        lowest = lerp(DarkPalette.lowest, LightPalette.lowest, p),
        base = lerp(DarkPalette.base, LightPalette.base, p),
        low = lerp(DarkPalette.low, LightPalette.low, p),
        container = lerp(DarkPalette.container, LightPalette.container, p),
        high = lerp(DarkPalette.high, LightPalette.high, p),
        highest = lerp(DarkPalette.highest, LightPalette.highest, p),
        sidebar = lerp(DarkPalette.sidebar, LightPalette.sidebar, p),
        tray = lerp(DarkPalette.tray, LightPalette.tray, p),
        composer = lerp(DarkPalette.composer, LightPalette.composer, p),
        textPrimary = lerp(DarkPalette.textPrimary, LightPalette.textPrimary, p),
        textEmph = lerp(DarkPalette.textEmph, LightPalette.textEmph, p),
        textSecondary = lerp(DarkPalette.textSecondary, LightPalette.textSecondary, p),
        textMuted = lerp(DarkPalette.textMuted, LightPalette.textMuted, p),
        subtle = lerp(DarkPalette.subtle, LightPalette.subtle, p),
        strong = lerp(DarkPalette.strong, LightPalette.strong, p),
        accent = lerp(DarkPalette.accent, LightPalette.accent, p),
        accentSoft = lerp(DarkPalette.accentSoft, LightPalette.accentSoft, p),
        onAccent = lerp(DarkPalette.onAccent, LightPalette.onAccent, p),
        selected = lerp(DarkPalette.selected, LightPalette.selected, p),
        border = lerp(DarkPalette.border, LightPalette.border, p),
        hover = lerp(DarkPalette.hover, LightPalette.hover, p),
        dshAccent = lerp(DarkPalette.dshAccent, LightPalette.dshAccent, p),
        claudeAccent = lerp(DarkPalette.claudeAccent, LightPalette.claudeAccent, p),
        agyAccent = lerp(DarkPalette.agyAccent, LightPalette.agyAccent, p),
        cdp = lerp(DarkPalette.cdp, LightPalette.cdp, p),
        approval = lerp(DarkPalette.approval, LightPalette.approval, p),
        danger = lerp(DarkPalette.danger, LightPalette.danger, p),
        diffAddBg = lerp(DarkPalette.diffAddBg, LightPalette.diffAddBg, p),
        diffDelBg = lerp(DarkPalette.diffDelBg, LightPalette.diffDelBg, p),
        sendBg = lerp(DarkPalette.sendBg, LightPalette.sendBg, p),
        sendFg = lerp(DarkPalette.sendFg, LightPalette.sendFg, p),
    )
}

/** 无水波纹的通用反馈。带专用按压反馈的按钮继续使用自己的交互源。 */
internal data class DeskIndication(val light: Boolean) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): androidx.compose.ui.node.DelegatableNode = object : Modifier.Node(), DrawModifierNode {
        private val strength = Animatable(0f)
        override fun onAttach() {
            coroutineScope.launch {
                var pressed = false
                var hovered = false
                interactionSource.interactions.collectLatest { event ->
                    when (event) {
                        is PressInteraction.Press -> pressed = true
                        is PressInteraction.Release, is PressInteraction.Cancel -> pressed = false
                        is HoverInteraction.Enter -> hovered = true
                        is HoverInteraction.Exit -> hovered = false
                    }
                    val target = if (pressed) 1f else if (hovered) 0.4f else 0f
                    strength.animateTo(target, deskTween(if (pressed) 85 else 150))
                }
            }
        }

        override fun ContentDrawScope.draw() {
            val p = strength.value
            drawContent()
            if (p > 0f && size.height <= 120.dp.toPx()) {
                drawRect(if (light) Color.Black else Color.White, alpha = 0.09f * p)
            }
        }
    }
}
