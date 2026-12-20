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
import androidx.compose.ui.text.font.Font
import com.deskone.R
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * DeskOne 配色：统一偏冷蓝灰色体系。
 * 浅色为冷白底配蓝灰强调色，深色为石墨底配浅蓝灰强调色；[accent] 是唯一强调色，
 * 压在它上面的文字与图标统一用 [onAccent]。语义色（danger、approval、diffAddBg 等）保持独立。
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
    /** 选中背景：浅色 #E5EAF1，深色 #30353E。 */
    val selected: Color,
    /** 通用描边。 */
    val border: Color,
    /** 悬停叠层：浅色黑 4%，深色白 5%，使用时再乘以淡入淡出进度。 */
    val hover: Color,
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

internal val DarkPalette = DeskPalette(
    lowest = Color(0xFF101114), base = Color(0xFF141619), low = Color(0xFF191C20),
    container = Color(0xFF202328), high = Color(0xFF292D33), highest = Color(0xFF343941),
    sidebar = Color(0xFF111317), tray = Color(0xFF1C1F24), composer = Color(0xFF202328),
    textPrimary = Color(0xFFE8EBF0), textEmph = Color(0xFFDCE2EB), textSecondary = Color(0xFFBBC3CF),
    textMuted = Color(0xFF909BAA), subtle = Color(0x22909BAA), strong = Color(0x57909BAA),
    accent = Color(0xFFA3B8D4), accentSoft = Color(0x20A3B8D4), onAccent = Color(0xFF172230),
    selected = Color(0xFF30353E), border = Color(0xFF30343B), hover = Color.White.copy(alpha = 0.05f),
    dshAccent = Color(0xFF7EA8FF),
    claudeAccent = Color(0xFFE2A878), agyAccent = Color(0xFF6BD5B1), cdp = Color(0xFF5FD38D),
    approval = Color(0xFFD9794A), danger = Color(0xFFE06C75), diffAddBg = Color(0x2A5FD38D),
    diffDelBg = Color(0x2AE06C75), sendBg = Color(0xFFE8EBF0), sendFg = Color(0xFF141619),
)

internal val LightPalette = DeskPalette(
    lowest = Color(0xFFF7F8FA), base = Color(0xFFFFFFFF), low = Color(0xFFF4F6F8),
    container = Color(0xFFF1F3F6), high = Color(0xFFE9EDF2), highest = Color(0xFFDFE5EC),
    sidebar = Color(0xFFF7F8FA), tray = Color(0xFFF1F3F6), composer = Color(0xFFF1F3F6),
    textPrimary = Color(0xFF19212E), textEmph = Color(0xFF242D3B), textSecondary = Color(0xFF485568),
    textMuted = Color(0xFF758195), subtle = Color(0x1419212E), strong = Color(0x2919212E),
    accent = Color(0xFF405F85), accentSoft = Color(0x16405F85), onAccent = Color(0xFFFFFFFF),
    selected = Color(0xFFE5EAF1), border = Color(0xFFE1E5EA), hover = Color.Black.copy(alpha = 0.04f),
    dshAccent = Color(0xFF3568C8),
    claudeAccent = Color(0xFFB35F2A), agyAccent = Color(0xFF2E9C82), cdp = Color(0xFF2E9C82),
    approval = Color(0xFFC45D2C), danger = Color(0xFFC83645), diffAddBg = Color(0x265ABFA7),
    diffDelBg = Color(0x26E06C75), sendBg = Color(0xFF19212E), sendFg = Color(0xFFFFFFFF),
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

val SarasaUi = FontFamily(
    Font(R.font.sarasa_ui_sc_regular),
    Font(R.font.sarasa_ui_sc_semibold, FontWeight.SemiBold),
    Font(R.font.sarasa_ui_sc_bold, FontWeight.Bold),
)

private val DeskTypography = Typography(
    displayLarge = Typography().displayLarge.copy(fontFamily = SarasaUi),
    displayMedium = Typography().displayMedium.copy(fontFamily = SarasaUi),
    displaySmall = Typography().displaySmall.copy(fontFamily = SarasaUi),
    headlineLarge = Typography().headlineLarge.copy(fontFamily = SarasaUi),
    headlineMedium = TextStyle(fontFamily = SarasaUi, fontSize = 24.sp, lineHeight = 32.sp, fontWeight = FontWeight.SemiBold),
    headlineSmall = TextStyle(fontFamily = SarasaUi, fontSize = 20.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold),
    titleLarge = TextStyle(fontFamily = SarasaUi, fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontFamily = SarasaUi, fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium),
    titleSmall = TextStyle(fontFamily = SarasaUi, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
    bodyLarge = TextStyle(fontFamily = SarasaUi, fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontFamily = SarasaUi, fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontFamily = SarasaUi, fontSize = 12.sp, lineHeight = 18.sp),
    labelLarge = TextStyle(fontFamily = SarasaUi, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
    labelMedium = TextStyle(fontFamily = SarasaUi, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontFamily = SarasaUi, fontSize = 11.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium),
)

internal val DarkScheme = darkColorScheme(
    primary = DarkPalette.accent, onPrimary = DarkPalette.onAccent,
    primaryContainer = DarkPalette.selected, onPrimaryContainer = DarkPalette.textPrimary,
    secondary = DarkPalette.textSecondary, onSecondary = DarkPalette.onAccent,
    secondaryContainer = DarkPalette.highest, onSecondaryContainer = DarkPalette.textPrimary,
    background = DarkPalette.base, onBackground = DarkPalette.textPrimary,
    surface = DarkPalette.base, onSurface = DarkPalette.textPrimary,
    surfaceVariant = DarkPalette.high, onSurfaceVariant = DarkPalette.textSecondary,
    outline = DarkPalette.border, outlineVariant = DarkPalette.highest,
    surfaceTint = Color.Transparent,
)

internal val LightScheme = lightColorScheme(
    primary = LightPalette.accent, onPrimary = LightPalette.onAccent,
    primaryContainer = LightPalette.selected, onPrimaryContainer = LightPalette.textPrimary,
    secondary = LightPalette.textSecondary, onSecondary = LightPalette.onAccent,
    secondaryContainer = LightPalette.highest, onSecondaryContainer = LightPalette.textPrimary,
    background = LightPalette.base, onBackground = LightPalette.textPrimary,
    surface = LightPalette.base, onSurface = LightPalette.textPrimary,
    surfaceVariant = LightPalette.low, onSurfaceVariant = LightPalette.textSecondary,
    outline = LightPalette.border, outlineVariant = LightPalette.highest,
    surfaceTint = Color.Transparent,
)

@Composable
fun DeskOneTheme(forceLight: Boolean?, content: @Composable () -> Unit) {
    val light = forceLight ?: !isSystemInDarkTheme()
    val palette = animatedDeskPalette(light).withAccent(light)
    CompositionLocalProvider(LocalDeskPalette provides palette) {
        MaterialTheme(colorScheme = (if (light) LightScheme else DarkScheme).copy(primary = palette.accent), typography = DeskTypography) {
            CompositionLocalProvider(
                LocalIndication provides DeskIndication(light),
                LocalTextStyle provides MaterialTheme.typography.bodyMedium,
                content = content,
            )
        }
    }
}

val MonoFamily = FontFamily(Font(R.font.sarasa_mono_sc_regular))
