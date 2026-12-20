package com.gemai.studio.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

val CanvasBg = Color(0xFF0A0C10)
val SurfaceBg = Color(0xFF11141B)
val ElevatedBg = Color(0xFF181D27)
val HairlineBorder = Color(0xFF232A38)
val AccentEmerald = Color(0xFF10B981)
val AccentCyan = Color(0xFF22D3EE)
val TextPrimary = Color(0xFFF1F5F9)
val TextSecondary = Color(0xFF94A3B8)
val DangerRed = Color(0xFFF87171)

private val Scheme = darkColorScheme(
    primary = AccentEmerald,
    onPrimary = Color(0xFF052E1E),
    secondary = AccentCyan,
    background = CanvasBg,
    onBackground = TextPrimary,
    surface = SurfaceBg,
    onSurface = TextPrimary,
    surfaceVariant = ElevatedBg,
    onSurfaceVariant = TextSecondary,
    outline = HairlineBorder,
    error = DangerRed
)

private val AppType = Typography(
    titleLarge = TextStyle(fontWeight = FontWeight.Bold, fontSize = 19.sp, color = TextPrimary),
    titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = TextPrimary),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, color = TextPrimary),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, color = TextSecondary),
    labelMedium = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp)
)

@Composable
fun GemAiTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Scheme, typography = AppType, content = content)
}
