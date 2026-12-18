package com.deskone.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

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
    val blue: Color,
    val blueSoft: Color,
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
    sidebar = Color(0xFF141517), tray = Color(0xFF1D1E20), composer = Color(0xFF232426),
    textPrimary = Color(0xFFF1F1F1), textEmph = Color(0xFFE3E3E3), textSecondary = Color(0xFFBCC0C3),
    textMuted = Color(0xFF858A8E), subtle = Color(0x2A858A8E), strong = Color(0x57858A8E),
    blue = Color(0xFF0A84FF), blueSoft = Color(0x2E0A84FF), dshAccent = Color(0xFF7EA8FF),
    claudeAccent = Color(0xFFE2A878), agyAccent = Color(0xFF6BD5B1), cdp = Color(0xFF5FD38D),
    approval = Color(0xFFD9794A), danger = Color(0xFFE06C75), diffAddBg = Color(0x2A5FD38D),
    diffDelBg = Color(0x2AE06C75), sendBg = Color(0xFFF1F1F1), sendFg = Color(0xFF121314),
)

private val LightPalette = DeskPalette(
    lowest = Color(0xFFF7F7F8), base = Color(0xFFFFFFFF), low = Color(0xFFF4F4F5),
    container = Color(0xFFEFEFF1), high = Color(0xFFE7E7EA), highest = Color(0xFFDCDCE0),
    sidebar = Color(0xFFF6F6F7), tray = Color(0xFFF0F0F2), composer = Color(0xFFFFFFFF),
    textPrimary = Color(0xFF141517), textEmph = Color(0xFF1D1E20), textSecondary = Color(0xFF4E5258),
    textMuted = Color(0xFF8B9098), subtle = Color(0x14141517), strong = Color(0x29141517),
    blue = Color(0xFF007AFF), blueSoft = Color(0x24007AFF), dshAccent = Color(0xFF3568C8),
    claudeAccent = Color(0xFFB35F2A), agyAccent = Color(0xFF16856A), cdp = Color(0xFF1F9D55),
    approval = Color(0xFFC45D2C), danger = Color(0xFFC83645), diffAddBg = Color(0x265FD38D),
    diffDelBg = Color(0x26E06C75), sendBg = Color(0xFF141517), sendFg = Color(0xFFFFFFFF),
)

val LocalDeskPalette = staticCompositionLocalOf { DarkPalette }

private val DeskTypography = Typography(
    bodyLarge = TextStyle(fontSize = 14.sp, lineHeight = 21.sp),
    bodyMedium = TextStyle(fontSize = 13.sp, lineHeight = 19.sp),
    bodySmall = TextStyle(fontSize = 11.5.sp, lineHeight = 16.sp),
    labelLarge = TextStyle(fontSize = 12.5.sp, fontWeight = FontWeight.Medium),
    labelMedium = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 10.5.sp, fontWeight = FontWeight.Medium),
    titleMedium = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
    titleSmall = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
    headlineSmall = TextStyle(fontSize = 24.sp, fontWeight = FontWeight.SemiBold, lineHeight = 32.sp),
)

private val DarkScheme = darkColorScheme(
    primary = Color(0xFF0A84FF), onPrimary = Color.White, primaryContainer = Color(0xFF1F3552), onPrimaryContainer = Color(0xFFF1F1F1),
    secondary = Color(0xFFBCC0C3), onSecondary = Color(0xFF121314), secondaryContainer = Color(0xFF353739), onSecondaryContainer = Color(0xFFF1F1F1),
    background = Color(0xFF0D0E0F), onBackground = Color(0xFFF1F1F1), surface = Color(0xFF191A1B), onSurface = Color(0xFFF1F1F1),
    surfaceVariant = Color(0xFF292B2D), onSurfaceVariant = Color(0xFFBCC0C3), outline = Color(0xFF858A8E), outlineVariant = Color(0xFF424548),
)

private val LightScheme = lightColorScheme(
    primary = Color(0xFF007AFF), onPrimary = Color.White, primaryContainer = Color(0xFFDCEBFF), onPrimaryContainer = Color(0xFF0B2B4F),
    secondary = Color(0xFF4E5258), onSecondary = Color.White, secondaryContainer = Color(0xFFE7E7EA), onSecondaryContainer = Color(0xFF1D1E20),
    background = Color(0xFFF7F7F8), onBackground = Color(0xFF141517), surface = Color(0xFFFFFFFF), onSurface = Color(0xFF141517),
    surfaceVariant = Color(0xFFEFEFF1), onSurfaceVariant = Color(0xFF4E5258), outline = Color(0xFF8B9098), outlineVariant = Color(0xFFDCDCE0),
)

@Composable
fun DeskOneTheme(forceLight: Boolean?, content: @Composable () -> Unit) {
    val light = forceLight ?: !isSystemInDarkTheme()
    val palette = if (light) LightPalette else DarkPalette
    CompositionLocalProvider(LocalDeskPalette provides palette) {
        MaterialTheme(colorScheme = if (light) LightScheme else DarkScheme, typography = DeskTypography, content = content)
    }
}

val MonoFamily = FontFamily.Monospace