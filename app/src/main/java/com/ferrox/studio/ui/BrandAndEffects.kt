package com.ferrox.studio.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Celebration
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ferrox.studio.DeviceHardwareInfo
import com.ferrox.studio.SkillMode
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

@Composable
fun FerroxAnimatedLogo(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "ferrox_logo")
    val orbitDeg by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(7500, easing = LinearEasing)),
        label = "orbit"
    )
    val pulse by transition.animateFloat(
        initialValue = 0.72f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            tween(1800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse"
    )

    Box(
        modifier = modifier.size(92.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val c = Offset(size.width / 2f, size.height / 2f)
            val r = size.minDimension * 0.44f

            // Radial aura (CSS-style glow)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        AccentRust.copy(alpha = 0.38f * pulse),
                        AccentAmber.copy(alpha = 0.16f * pulse),
                        Color.Transparent
                    ),
                    center = c,
                    radius = size.minDimension * 0.56f
                ),
                radius = size.minDimension * 0.56f,
                center = c
            )

            // Rotating dual-tone prism arc
            rotate(orbitDeg, pivot = c) {
                drawArc(
                    brush = Brush.sweepGradient(
                        listOf(AccentRust, AccentRustBright, AccentYellow, AccentCopper, AccentRust)
                    ),
                    startAngle = 0f,
                    sweepAngle = 290f,
                    useCenter = false,
                    topLeft = Offset(c.x - r, c.y - r),
                    size = Size(r * 2, r * 2),
                    style = Stroke(width = 3.2.dp.toPx(), cap = StrokeCap.Round)
                )
            }

            // Inner rounded obsidian core tile
            val boxSize = r * 1.28f
            drawRoundRect(
                brush = Brush.linearGradient(
                    listOf(Color(0xFF1F140E), Color(0xFF0E0907))
                ),
                topLeft = Offset(c.x - boxSize / 2f, c.y - boxSize / 2f),
                size = Size(boxSize, boxSize),
                cornerRadius = CornerRadius(14.dp.toPx(), 14.dp.toPx())
            )
            drawRoundRect(
                color = AccentRustBright.copy(alpha = 0.65f),
                topLeft = Offset(c.x - boxSize / 2f, c.y - boxSize / 2f),
                size = Size(boxSize, boxSize),
                cornerRadius = CornerRadius(14.dp.toPx(), 14.dp.toPx()),
                style = Stroke(width = 1.4.dp.toPx())
            )
        }

        Text(
            text = ">_",
            color = AccentRustBright,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.ExtraBold,
            fontSize = 22.sp
        )
    }
}

@Composable
fun ChatWelcomeHub(
    selectedMode: SkillMode,
    hardware: DeviceHardwareInfo,
    onSelectMode: (SkillMode) -> Unit,
    onUseStarterPrompt: (String) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        FerroxAnimatedLogo()

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = "Comece a criar com o Ferrox",
                color = TextPrimary,
                fontWeight = FontWeight.Bold,
                fontSize = 17.sp,
                textAlign = TextAlign.Center
            )
            Text(
                text = "Escolha o modo ideal abaixo — a IA aplica padroes reais de engenharia e adapta builds ao seu hardware.",
                color = TextSecondary,
                fontSize = 12.sp,
                textAlign = TextAlign.Center,
                lineHeight = 17.sp
            )
        }

        // Hardware summary chip
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(SurfaceBg)
                .border(1.dp, HairlineBorder, RoundedCornerShape(10.dp))
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(Icons.Default.Memory, null, tint = AccentCyan, modifier = Modifier.size(14.dp))
            Text(
                text = hardware.shortChipLabel(),
                color = TextSecondary,
                fontFamily = FontFamily.Monospace,
                fontSize = 10.5.sp
            )
        }

        // 3 Mode selector cards with icon + short name + badge
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SkillMode.entries.forEach { mode ->
                val active = mode == selectedMode
                val accent = mode.accentColor()
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (active) ElevatedBg else SurfaceBg)
                        .border(
                            1.dp,
                            if (active) accent else HairlineBorder,
                            RoundedCornerShape(12.dp)
                        )
                        .clickable { onSelectMode(mode) }
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Icon(
                            mode.icon,
                            contentDescription = mode.shortTitle,
                            tint = accent,
                            modifier = Modifier.size(19.dp)
                        )
                        Text(
                            text = mode.badge,
                            color = accent,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            fontSize = 9.5.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(accent.copy(alpha = 0.14f))
                                .border(1.dp, accent.copy(alpha = 0.4f), RoundedCornerShape(5.dp))
                                .padding(horizontal = 5.dp, vertical = 1.dp)
                        )
                    }
                    Text(
                        text = mode.shortTitle,
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        maxLines = 1
                    )
                    Text(
                        text = mode.tagline,
                        color = TextSecondary,
                        fontSize = 10.5.sp,
                        lineHeight = 14.sp,
                        maxLines = 3
                    )
                }
            }
        }

        // Quick starter action for active skill
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(SurfaceBg)
                .border(1.dp, selectedMode.accentColor().copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                .clickable { onUseStarterPrompt(selectedMode.starterPrompt) }
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Sugestao (${selectedMode.shortTitle}): ${selectedMode.starterPrompt}",
                color = TextPrimary,
                fontSize = 11.5.sp,
                lineHeight = 16.sp
            )
        }
    }
}

private data class ConfettiPiece(
    val angleRad: Float,
    val speed: Float,
    val sizePx: Float,
    val color: Color,
    val spin: Float
)

@Composable
fun ConfettiExplosionOverlay(
    triggerKey: Int,
    onFinished: () -> Unit
) {
    if (triggerKey <= 0) return

    val progress = remember(triggerKey) { Animatable(0f) }
    val pieces = remember(triggerKey) {
        val rng = Random(triggerKey * 9973)
        val palette = listOf(
            AccentEmerald,
            AccentCyan,
            Color(0xFFFBBF24),
            Color(0xFFF472B6),
            Color(0xFFA78BFA),
            Color(0xFF38BDF8)
        )
        List(76) {
            ConfettiPiece(
                angleRad = (rng.nextFloat() * Math.PI * 2.0).toFloat(),
                speed = 260f + rng.nextFloat() * 720f,
                sizePx = 10f + rng.nextFloat() * 12f,
                color = palette[it % palette.size],
                spin = (rng.nextFloat() - 0.5f) * 720f
            )
        }
    }

    LaunchedEffect(triggerKey) {
        progress.snapTo(0f)
        progress.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 2400, easing = FastOutSlowInEasing)
        )
        onFinished()
    }

    Canvas(modifier = Modifier.fillMaxSize()) {
        val t = progress.value
        val origin = Offset(size.width / 2f, size.height * 0.28f)
        val gravity = 980f * t * t
        val alpha = (1f - t).coerceIn(0f, 1f)

        pieces.forEach { p ->
            val dx = cos(p.angleRad) * p.speed * t
            val dy = sin(p.angleRad) * p.speed * t * 0.72f + gravity
            val pos = Offset(origin.x + dx, origin.y + dy)
            rotate(p.spin * t, pivot = pos) {
                drawRect(
                    color = p.color.copy(alpha = alpha),
                    topLeft = Offset(pos.x - p.sizePx / 2f, pos.y - p.sizePx * 0.3f),
                    size = Size(p.sizePx, p.sizePx * 0.6f)
                )
            }
        }
    }
}

@Composable
fun AppReadyPopupDialog(
    summary: String,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SurfaceBg,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Default.Celebration, null, tint = AccentEmerald, modifier = Modifier.size(22.dp))
                Text(
                    "Seu app esta pronto!",
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Resumo do que a IA construiu:",
                    color = AccentCyan,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    summary.ifBlank { "Aplicacao Web gerada e carregada no Preview sandbox." },
                    color = TextSecondary,
                    fontSize = 13.sp,
                    lineHeight = 19.sp
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald)
            ) {
                Text("Explorar Preview", color = Color(0xFF1F0D04), fontWeight = FontWeight.SemiBold)
            }
        }
    )
}
