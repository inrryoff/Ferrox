package com.ferrox.studio.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

val CanvasBg = Color(0xFF07090D)
val SurfaceBg = Color(0xFF0F141D)
val ElevatedBg = Color(0xFF171F2E)
val CardBorder = Color(0xFF232E42)
val HairlineBorder = Color(0xFF1E293B)
val AccentEmerald = Color(0xFF10B981)
val AccentCyan = Color(0xFF22D3EE)
val AccentAmber = Color(0xFFF59E0B)
val TextPrimary = Color(0xFFF1F5F9)
val TextSecondary = Color(0xFF94A3B8)
val DangerRed = Color(0xFFF87171)

private val FerroxDarkScheme = darkColorScheme(
    primary = AccentEmerald,
    onPrimary = Color(0xFF052E1E),
    secondary = AccentCyan,
    onSecondary = Color(0xFF082F49),
    background = CanvasBg,
    onBackground = TextPrimary,
    surface = SurfaceBg,
    onSurface = TextPrimary,
    surfaceVariant = ElevatedBg,
    onSurfaceVariant = TextSecondary,
    outline = HairlineBorder,
    error = DangerRed
)

private val FerroxTypography = Typography(
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 20.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontSize = 13.5.sp,
        lineHeight = 19.sp
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 10.5.sp,
        lineHeight = 13.sp
    )
)

@Composable
fun FerroxTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = FerroxDarkScheme,
        typography = FerroxTypography,
        content = content
    )
}
