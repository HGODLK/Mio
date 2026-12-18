package com.deskone.theme

import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * DeskOne 配色。深色沿用 MusicOne 的石墨灰与中性强调色，浅色沿用 MusicOne 的白底、珊瑚红与薄荷绿。
 * [accent] 是唯一强调色，压在它上面的文字与图标统一用 [onAccent]。
 */
@Immutable
data class DeskPalette(
    val lowest: Color,
    val base: Color,
    val low: Color,
    val container: Color,
    val high: Color,
    val highest: Color,
    val sidebar: Color,
    val tray: Color,
    val composer: Color,
    val textPrimary: Color,
    val textEmph: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val subtle: Color,
    val strong: Color,
    val accent: Color,
    val accentSoft: Color,
    val onAccent: Color,
    val dshAccent: Color,
    val claudeAccent: Color,
    val agyAccent: Color,
    val cdp: Color,
    val approval: Color,
    val danger: Color,
    val diffAddBg: Color,
    val diffDelBg: Color,
    val sendBg: Color,
    val sendFg: Color,
)

private val DarkPalette = DeskPalette(
    lowest = Color(0xFF0D0E0F), base = Color(0xFF121314), low = Color(0xFF191A1B),
    container = Color(0xFF202123), high = Color(0xFF292B2D), highest = Color(0xFF343638),
    sidebar = Color(0xFF0F1011), tray = Color(0xFF1D1E20), composer = Color(0xFF202123),
    textPrimary = Color(0xFFF1F1F1), textEmph = Color(0xFFE3E3E3), textSecondary = Color(0xFFBCC0C3),
    textMuted = Color(0xFF858A8E), subtle = Color(0x22858A8E), strong = Color(0x57858A8E),
    accent = Color(0xFFE3E3E3), accentSoft = Color(0x1FE3E3E3), onAccent = Color(0xFF202124),
    dshAccent = Color(0xFF7EA8FF),
    claudeAccent = Color(0xFFE2A878), agyAccent = Color(0xFF6BD5B1), cdp = Color(0xFF5FD38D),
    approval = Color(0xFFD9794A), danger = Color(0xFFE06C75), diffAddBg = Color(0x2A5FD38D),
    diffDelBg = Color(0x2AE06C75), sendBg = Color(0xFFF1F1F1), sendFg = Color(0xFF121314),
)

private val LightPalette = DeskPalette(
    lowest = Color(0xFFF7F8FA), base = Color(0xFFFFFFFF), low = Color(0xFFF7F8FA),
    container = Color(0xFFF3F4F6), high = Color(0xFFECEEF2), highest = Color(0xFFE5E8ED),
    sidebar = Color(0xFFF7F8FA), tray = Color(0xFFF3F4F6), composer = Color(0xFFF3F4F6),
    textPrimary = Color(0xFF19202C), textEmph = Color(0xFF242B38), textSecondary = Color(0xFF4A5262),
    textMuted = Color(0xFF8A92A0), subtle = Color(0x1419202C), strong = Color(0x2919202C),
    accent = Color(0xFFFF7867), accentSoft = Color(0x24FF7867), onAccent = Color(0xFF321416),
    dshAccent = Color(0xFF3568C8),
    claudeAccent = Color(0xFFB35F2A), agyAccent = Color(0xFF2E9C82), cdp = Color(0xFF2E9C82),
    approval = Color(0xFFC45D2C), danger = Color(0xFFC83645), diffAddBg = Color(0x265ABFA7),
    diffDelBg = Color(0x26E06C75), sendBg = Color(0xFF19202C), sendFg = Color(0xFFFFFFFF),
)

val LocalDeskPalette = staticCompositionLocalOf { DarkPalette }

/**
 * 字号表，数值取自 MusicOne 的 Typography：过程行比正文安静一档（[detail]），
 * 页面里不再手写零散字号。
 */
object DeskType {
    /** 角标、徽章。 */
    val micro: TextUnit = 11.sp
    /** 说明、时间、次要信息。 */
    val caption: TextUnit = 12.sp
    /** 过程行里的命令、路径与预览。 */
    val detail: TextUnit = 13.sp
    /** 控件文字与界面正文。 */
    val body: TextUnit = 14.sp
    /** 对话正文。 */
    val reading: TextUnit = 15.sp
    /** 卡片与弹层标题。 */
    val title: TextUnit = 16.sp
    /** 页面分区标题。 */
    val headline: TextUnit = 20.sp
    /** 欢迎页大标题。 */
    val display: TextUnit = 24.sp
    /** 统计大数字。 */
    val hero: TextUnit = 28.sp
}

/** 与 MusicOne 一致的主题圆角：控件 12dp、卡片 20dp、弹层 28dp、胶囊 99dp。 */
object DeskRadius {
    val control = 12.dp
    val card = 20.dp
    val sheet = 28.dp
    val pill = 99.dp
}

private val DeskTypography = Typography(
    headlineMedium = TextStyle(fontSize = 24.sp, lineHeight = 32.sp, fontWeight = FontWeight.SemiBold),
    headlineSmall = TextStyle(fontSize = 20.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold),
    titleLarge = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium),
    titleSmall = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 18.sp),
    labelLarge = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
    labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 11.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium),
)

private val DarkScheme = darkColorScheme(
    primary = Color(0xFFE3E3E3), onPrimary = Color(0xFF202124), primaryContainer = Color(0xFF353739), onPrimaryContainer = Color(0xFFF1F1F1),
    secondary = Color(0xFFCECECE), onSecondary = Color(0xFF202124), secondaryContainer = Color(0xFF353739), onSecondaryContainer = Color(0xFFF1F1F1),
    background = Color(0xFF121314), onBackground = Color(0xFFF1F1F1), surface = Color(0xFF121314), onSurface = Color(0xFFF1F1F1),
    surfaceVariant = Color(0xFF292B2D), onSurfaceVariant = Color(0xFFBCC0C3), outline = Color(0xFF858A8E), outlineVariant = Color(0xFF424548),
    surfaceTint = Color.Transparent,
)

private val LightScheme = lightColorScheme(
    primary = Color(0xFFFF7867), onPrimary = Color(0xFF321416), primaryContainer = Color(0xFFFFE4DE), onPrimaryContainer = Color(0xFF5D2021),
    secondary = Color(0xFF5ABFA7), onSecondary = Color.White, secondaryContainer = Color(0xFFE5E8ED), onSecondaryContainer = Color(0xFF19202C),
    background = Color.White, onBackground = Color(0xFF19202C), surface = Color.White, onSurface = Color(0xFF19202C),
    surfaceVariant = Color(0xFFF4F5F7), onSurfaceVariant = Color(0xFF687181), outline = Color(0xFFDCE0E6), outlineVariant = Color(0xFFE4E7ED),
    surfaceTint = Color.Transparent,
)

/** 与 MusicOne 一致：不画水波纹，点击、长按与拖动事件照常产生。 */
private object NoRippleIndication : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = object : Modifier.Node() {}
    override fun equals(other: Any?): Boolean = other === this
    override fun hashCode(): Int = 0
}

@Composable
fun DeskOneTheme(forceLight: Boolean?, content: @Composable () -> Unit) {
    val light = forceLight ?: !isSystemInDarkTheme()
    val palette = if (light) LightPalette else DarkPalette
    CompositionLocalProvider(LocalDeskPalette provides palette) {
        MaterialTheme(colorScheme = if (light) LightScheme else DarkScheme, typography = DeskTypography) {
            CompositionLocalProvider(
                LocalIndication provides NoRippleIndication,
                LocalTextStyle provides MaterialTheme.typography.bodyMedium,
                content = content,
            )
        }
    }
}

val MonoFamily = FontFamily.Monospace
