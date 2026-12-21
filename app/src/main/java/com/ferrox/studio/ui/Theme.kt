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

val CanvasBg = Color(0xFF0A0807)
val SurfaceBg = Color(0xFF140F0C)
val ElevatedBg = Color(0xFF1E1510)
val CardBorder = Color(0xFF3A261B)
val HairlineBorder = Color(0xFF2B1D16)

// Paleta Ferrugem Laranja (Ferrox Rust Forge)
val AccentRust = Color(0xFFEA580C)       // Laranja ferrugem ("Aceitar tudo")
val AccentRustBright = Color(0xFFF97316) // Laranja vivo principal
val AccentCopper = Color(0xFFFB923C)     // Cobre claro
val AccentYellow = Color(0xFFFACC15)     // Amarelo ("Aceitar")
val AccentEmerald = AccentRustBright
val AccentCyan = AccentCopper
val AccentAmber = Color(0xFFF59E0B)
val TextPrimary = Color(0xFFF8F4F0)
val TextSecondary = Color(0xFFB5A397)
val DangerRed = Color(0xFFF87171)

private val FerroxDarkScheme = darkColorScheme(
    primary = AccentRustBright,
    onPrimary = Color(0xFF1F0D04),
    secondary = AccentAmber,
    onSecondary = Color(0xFF1F1400),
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
