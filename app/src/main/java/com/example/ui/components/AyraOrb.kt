package com.example.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.data.repository.LowEndModeOption
import com.example.session.AssistantPhase
import com.example.session.AssistantSessionSnapshot
import com.example.ui.theme.AyraCyanHighlight
import com.example.ui.theme.AyraDeepBlack
import com.example.ui.theme.AyraError
import com.example.ui.theme.AyraMetallicPurple
import com.example.ui.theme.AyraOrbGlow
import com.example.ui.theme.AyraSapphireBlue
import com.example.ui.theme.AyraSuccess
import com.example.ui.theme.AyraVioletDeep
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun AyraOrb(
    snapshot: AssistantSessionSnapshot,
    isOnline: Boolean,
    size: Dp = 220.dp,
    lowEndModeOption: LowEndModeOption = LowEndModeOption.AUTO,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val isLowRam = rememberIsLowMemoryDevice(lowEndModeOption)
    val phase = snapshot.phase
    val isStaticPhase = phase == AssistantPhase.SHUTDOWN || phase == AssistantPhase.SILENT
    val transition = rememberInfiniteTransition(label = "ayra_orb")

    val rawBreath by transition.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.07f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = when (phase) {
                    AssistantPhase.ERROR -> 380
                    AssistantPhase.SUCCESS -> 600
                    AssistantPhase.SLEEPING -> 3800
                    else -> 2200
                },
                easing = FastOutSlowInEasing
            ),
            repeatMode = RepeatMode.Reverse
        ),
        label = "orb_breath"
    )
    val breath = if (isStaticPhase || (isLowRam && phase == AssistantPhase.IDLE)) 1.0f else rawBreath

    val rawOrbitAngle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = when (phase) {
                    AssistantPhase.THINKING -> 2000
                    AssistantPhase.EXECUTING -> 1300
                    AssistantPhase.SLEEPING -> 9000
                    else -> 6000
                },
                easing = LinearEasing
            ),
            repeatMode = RepeatMode.Restart
        ),
        label = "orb_orbit"
    )
    val orbitAngle = if (isStaticPhase || (isLowRam && (phase == AssistantPhase.IDLE || phase == AssistantPhase.SLEEPING))) 0f else rawOrbitAngle

    val rawCounterOrbitAngle by transition.animateFloat(
        initialValue = 360f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 4800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "orb_counter_orbit"
    )
    val counterOrbitAngle = if (isStaticPhase) 0f else rawCounterOrbitAngle

    val smoothMicLevel by animateFloatAsState(
        targetValue = snapshot.micRmsNormalized,
        animationSpec = tween(durationMillis = 85),
        label = "mic_rms"
    )
    val smoothSpeakLevel by animateFloatAsState(
        targetValue = snapshot.speakingEnergy,
        animationSpec = tween(durationMillis = 110),
        label = "speak_energy"
    )

    val primaryGlow = when {
        phase == AssistantPhase.ERROR -> AyraError
        phase == AssistantPhase.SUCCESS -> AyraSuccess
        phase == AssistantPhase.SHUTDOWN -> Color(0xFF33394D)
        phase == AssistantPhase.SLEEPING -> Color(0xFF4C3C82)
        phase == AssistantPhase.SILENT -> Color(0xFF56608A)
        phase == AssistantPhase.PAUSED -> Color(0xFFF59E0B)
        phase == AssistantPhase.WAITING -> Color(0xFF38BDF8)
        phase == AssistantPhase.USER_INTERRUPTING -> Color(0xFFF43F5E)
        phase == AssistantPhase.INTERRUPTED -> Color(0xFFF59E0B)
        phase == AssistantPhase.RECOVERING -> AyraCyanHighlight
        phase == AssistantPhase.STARTING -> AyraCyanHighlight
        phase == AssistantPhase.TRANSCRIBING -> AyraMetallicPurple
        !isOnline && phase == AssistantPhase.IDLE -> Color(0xFF56608A)
        phase == AssistantPhase.LISTENING -> AyraCyanHighlight
        phase == AssistantPhase.THINKING -> AyraMetallicPurple
        phase == AssistantPhase.EXECUTING -> AyraCyanHighlight
        phase == AssistantPhase.SPEAKING -> AyraSapphireBlue
        else -> AyraOrbGlow
    }

    val secondaryGlow = when (phase) {
        AssistantPhase.ERROR -> Color(0xFF991B1B)
        AssistantPhase.SUCCESS -> AyraCyanHighlight
        AssistantPhase.STARTING -> AyraSapphireBlue
        AssistantPhase.LISTENING -> AyraSapphireBlue
        AssistantPhase.TRANSCRIBING -> AyraCyanHighlight
        AssistantPhase.THINKING -> AyraCyanHighlight
        AssistantPhase.EXECUTING -> AyraMetallicPurple
        AssistantPhase.WAITING -> AyraMetallicPurple
        AssistantPhase.USER_INTERRUPTING -> AyraMetallicPurple
        AssistantPhase.INTERRUPTED -> Color(0xFFD97706)
        AssistantPhase.RECOVERING -> AyraSapphireBlue
        AssistantPhase.SPEAKING -> AyraMetallicPurple
        AssistantPhase.PAUSED -> Color(0xFFB45309)
        AssistantPhase.SILENT -> Color(0xFF282E45)
        AssistantPhase.SLEEPING -> Color(0xFF231942)
        AssistantPhase.SHUTDOWN -> Color(0xFF171A24)
        AssistantPhase.IDLE -> AyraVioletDeep
    }

    val clickableModifier = if (onClick != null) {
        Modifier
            .clip(CircleShape)
            .clickable(onClick = onClick)
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .size(size)
            .then(clickableModifier)
            .semantics {
                contentDescription = "AYRA AI Orb, ${phase.name.lowercase()}"
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(size)) {
            val minDim = this.size.minDimension
            val center = Offset(this.size.width / 2f, this.size.height / 2f)
            val baseRadius = (minDim / 2f) * 0.50f
            val isHeroScale = minDim >= 120.dp.toPx()

            val animatedRadius = when (phase) {
                AssistantPhase.IDLE -> baseRadius * breath
                AssistantPhase.STARTING -> baseRadius * (0.96f + (breath - 1f) * 0.4f)
                AssistantPhase.LISTENING -> baseRadius * (0.95f + smoothMicLevel * 0.24f)
                AssistantPhase.TRANSCRIBING -> baseRadius * (0.97f + (breath - 1f) * 0.45f)
                AssistantPhase.THINKING -> baseRadius * 0.99f
                AssistantPhase.SPEAKING -> baseRadius * (0.96f + smoothSpeakLevel * 0.22f)
                AssistantPhase.EXECUTING -> baseRadius * 0.98f
                AssistantPhase.WAITING -> baseRadius * (0.95f + (breath - 1f) * 0.35f)
                AssistantPhase.USER_INTERRUPTING -> baseRadius * (1.02f + smoothMicLevel * 0.16f)
                AssistantPhase.INTERRUPTED -> baseRadius * 0.94f
                AssistantPhase.RECOVERING -> baseRadius * (0.95f + (breath - 1f) * 0.4f)
                AssistantPhase.PAUSED -> baseRadius * 0.92f
                AssistantPhase.SUCCESS -> baseRadius * (1.02f + (breath - 1f) * 0.6f)
                AssistantPhase.ERROR -> baseRadius * breath
                AssistantPhase.SILENT -> baseRadius * 0.94f
                AssistantPhase.SLEEPING -> baseRadius * (0.90f + (breath - 0.94f) * 0.5f)
                AssistantPhase.SHUTDOWN -> baseRadius * 0.86f
            }

            // Deep multi-layer outer halo
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        primaryGlow.copy(
                            alpha = when (phase) {
                                AssistantPhase.SHUTDOWN -> 0.12f
                                AssistantPhase.SLEEPING, AssistantPhase.SILENT -> 0.20f
                                AssistantPhase.IDLE -> 0.26f
                                else -> 0.44f
                            }
                        ),
                        secondaryGlow.copy(alpha = if (phase == AssistantPhase.SHUTDOWN) 0.05f else 0.14f),
                        Color.Transparent
                    ),
                    center = center,
                    radius = minDim * 0.50f
                ),
                radius = minDim * 0.50f,
                center = center
            )

            // Soft rotating light rays for hero-sized active orb (skipped on small/low-RAM/inactive phases)
            if (isHeroScale && !isStaticPhase && phase != AssistantPhase.SLEEPING && !isLowRam) {
                val rayCount = 8
                for (i in 0 until rayCount) {
                    val theta = Math.toRadians((i * (360.0 / rayCount)) + orbitAngle * 0.4)
                    val innerR = animatedRadius * 1.06f
                    val outerR = (animatedRadius * 1.62f).coerceAtMost(minDim * 0.48f)
                    drawLine(
                        brush = Brush.linearGradient(
                            colors = listOf(
                                primaryGlow.copy(alpha = 0.34f),
                                Color.Transparent
                            ),
                            start = Offset(
                                center.x + (innerR * cos(theta)).toFloat(),
                                center.y + (innerR * sin(theta)).toFloat()
                            ),
                            end = Offset(
                                center.x + (outerR * cos(theta)).toFloat(),
                                center.y + (outerR * sin(theta)).toFloat()
                            )
                        ),
                        start = Offset(
                            center.x + (innerR * cos(theta)).toFloat(),
                            center.y + (innerR * sin(theta)).toFloat()
                        ),
                        end = Offset(
                            center.x + (outerR * cos(theta)).toFloat(),
                            center.y + (outerR * sin(theta)).toFloat()
                        ),
                        strokeWidth = 2.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                }
            }

            // Outer glass ring & secondary orbital ring
            val outerRingR = (animatedRadius * 1.28f).coerceAtMost(minDim * 0.46f)
            drawCircle(
                color = primaryGlow.copy(alpha = 0.28f),
                radius = outerRingR,
                center = center,
                style = Stroke(width = 1.4.dp.toPx())
            )
            val midRingR = (animatedRadius * 1.15f).coerceAtMost(minDim * 0.43f)
            drawCircle(
                color = secondaryGlow.copy(alpha = 0.42f),
                radius = midRingR,
                center = center,
                style = Stroke(width = 1.8.dp.toPx())
            )

            // State-specific active rings, waveforms, and particles
            when (phase) {
                AssistantPhase.IDLE -> {
                    val particleCount = if (isLowRam || !isHeroScale) 3 else 6
                    for (i in 0 until particleCount) {
                        val rad = Math.toRadians((orbitAngle + i * (360f / particleCount)).toDouble())
                        val pCenter = Offset(
                            x = center.x + (outerRingR * cos(rad)).toFloat(),
                            y = center.y + (outerRingR * sin(rad)).toFloat()
                        )
                        drawCircle(
                            color = AyraCyanHighlight.copy(alpha = 0.65f),
                            radius = if (isHeroScale) 2.4.dp.toPx() else 1.5.dp.toPx(),
                            center = pCenter
                        )
                    }
                }

                AssistantPhase.LISTENING -> {
                    val waveRadius = (animatedRadius * (1.20f + smoothMicLevel * 0.24f)).coerceAtMost(minDim * 0.48f)
                    drawCircle(
                        color = AyraCyanHighlight.copy(alpha = 0.85f),
                        radius = waveRadius,
                        center = center,
                        style = Stroke(width = 2.6.dp.toPx())
                    )
                    val tickCount = if (isLowRam) 10 else 18
                    for (i in 0 until tickCount) {
                        val theta = Math.toRadians((i * (360.0 / tickCount)) + orbitAngle * 0.5)
                        val pulse = 0.55f + 0.45f * sin((i * 0.9) + orbitAngle * 0.08).toFloat()
                        val tickLen = 3.dp.toPx() + (smoothMicLevel * 12.dp.toPx() * pulse)
                        val r0 = animatedRadius * 1.14f
                        val r1 = (r0 + tickLen).coerceAtMost(minDim * 0.49f)
                        drawLine(
                            color = if (i % 2 == 0) AyraCyanHighlight else AyraMetallicPurple,
                            start = Offset(
                                x = center.x + (r0 * cos(theta)).toFloat(),
                                y = center.y + (r0 * sin(theta)).toFloat()
                            ),
                            end = Offset(
                                x = center.x + (r1 * cos(theta)).toFloat(),
                                y = center.y + (r1 * sin(theta)).toFloat()
                            ),
                            strokeWidth = 2.4.dp.toPx(),
                            cap = StrokeCap.Round
                        )
                    }
                }

                AssistantPhase.THINKING -> {
                    drawArc(
                        color = AyraMetallicPurple,
                        startAngle = orbitAngle,
                        sweepAngle = 140f,
                        useCenter = false,
                        topLeft = Offset(center.x - outerRingR, center.y - outerRingR),
                        size = Size(outerRingR * 2f, outerRingR * 2f),
                        style = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round)
                    )
                    drawArc(
                        color = AyraCyanHighlight,
                        startAngle = counterOrbitAngle,
                        sweepAngle = 110f,
                        useCenter = false,
                        topLeft = Offset(center.x - midRingR, center.y - midRingR),
                        size = Size(midRingR * 2f, midRingR * 2f),
                        style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round)
                    )
                    val pCount = if (isLowRam) 3 else 5
                    for (i in 0 until pCount) {
                        val rad = Math.toRadians((orbitAngle + i * (360f / pCount)).toDouble())
                        drawCircle(
                            color = Color.White.copy(alpha = 0.92f),
                            radius = if (isHeroScale) 3.dp.toPx() else 2.dp.toPx(),
                            center = Offset(
                                x = center.x + (outerRingR * cos(rad)).toFloat(),
                                y = center.y + (outerRingR * sin(rad)).toFloat()
                            )
                        )
                    }
                }

                AssistantPhase.SPEAKING -> {
                    val waveR1 = (animatedRadius * (1.16f + smoothSpeakLevel * 0.16f)).coerceAtMost(minDim * 0.47f)
                    val waveR2 = (animatedRadius * (1.30f + smoothSpeakLevel * 0.22f)).coerceAtMost(minDim * 0.49f)
                    drawCircle(
                        color = AyraSapphireBlue.copy(alpha = 0.85f),
                        radius = waveR1,
                        center = center,
                        style = Stroke(width = 2.8.dp.toPx())
                    )
                    drawCircle(
                        color = AyraCyanHighlight.copy(alpha = 0.45f),
                        radius = waveR2,
                        center = center,
                        style = Stroke(width = 1.6.dp.toPx())
                    )
                    val barCount = if (isLowRam) 8 else 14
                    for (i in 0 until barCount) {
                        val theta = Math.toRadians((i * (360.0 / barCount)) - orbitAngle * 0.3)
                        val waveFactor = 0.4f + 0.6f * kotlin.math.abs(sin(orbitAngle * 0.06 + i * 0.8)).toFloat()
                        val r0 = animatedRadius * 1.12f
                        val r1 = (r0 + smoothSpeakLevel * 10.dp.toPx() * waveFactor).coerceAtMost(minDim * 0.49f)
                        drawLine(
                            color = AyraCyanHighlight.copy(alpha = 0.8f),
                            start = Offset(
                                x = center.x + (r0 * cos(theta)).toFloat(),
                                y = center.y + (r0 * sin(theta)).toFloat()
                            ),
                            end = Offset(
                                x = center.x + (r1 * cos(theta)).toFloat(),
                                y = center.y + (r1 * sin(theta)).toFloat()
                            ),
                            strokeWidth = 2.2.dp.toPx(),
                            cap = StrokeCap.Round
                        )
                    }
                }

                AssistantPhase.EXECUTING -> {
                    drawArc(
                        color = AyraCyanHighlight,
                        startAngle = orbitAngle,
                        sweepAngle = 145f,
                        useCenter = false,
                        topLeft = Offset(center.x - outerRingR, center.y - outerRingR),
                        size = Size(outerRingR * 2f, outerRingR * 2f),
                        style = Stroke(width = 3.2.dp.toPx(), cap = StrokeCap.Round)
                    )
                    drawArc(
                        color = AyraMetallicPurple,
                        startAngle = orbitAngle + 180f,
                        sweepAngle = 110f,
                        useCenter = false,
                        topLeft = Offset(center.x - midRingR, center.y - midRingR),
                        size = Size(midRingR * 2f, midRingR * 2f),
                        style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round)
                    )
                }

                AssistantPhase.SUCCESS -> {
                    drawCircle(
                        color = AyraSuccess.copy(alpha = 0.85f),
                        radius = outerRingR,
                        center = center,
                        style = Stroke(width = 3.dp.toPx())
                    )
                    drawCircle(
                        color = AyraCyanHighlight.copy(alpha = 0.45f),
                        radius = (outerRingR * 1.09f).coerceAtMost(minDim * 0.49f),
                        center = center,
                        style = Stroke(width = 1.5.dp.toPx())
                    )
                }

                AssistantPhase.ERROR -> {
                    drawCircle(
                        color = AyraError.copy(alpha = 0.9f),
                        radius = outerRingR,
                        center = center,
                        style = Stroke(width = 2.8.dp.toPx())
                    )
                }

                AssistantPhase.SILENT -> {
                    drawCircle(
                        color = Color(0xFF64748B).copy(alpha = 0.65f),
                        radius = outerRingR,
                        center = center,
                        style = Stroke(width = 2.dp.toPx())
                    )
                }

                AssistantPhase.SLEEPING -> {
                    drawArc(
                        color = AyraMetallicPurple.copy(alpha = 0.6f),
                        startAngle = -35f + orbitAngle * 0.1f,
                        sweepAngle = 210f,
                        useCenter = false,
                        topLeft = Offset(center.x - outerRingR, center.y - outerRingR),
                        size = Size(outerRingR * 2f, outerRingR * 2f),
                        style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round)
                    )
                }

                AssistantPhase.SHUTDOWN -> {
                    drawCircle(
                        color = Color(0xFF33394D).copy(alpha = 0.55f),
                        radius = outerRingR,
                        center = center,
                        style = Stroke(width = 1.8.dp.toPx())
                    )
                }

                AssistantPhase.TRANSCRIBING -> {
                    drawArc(
                        color = AyraMetallicPurple,
                        startAngle = orbitAngle,
                        sweepAngle = 160f,
                        useCenter = false,
                        topLeft = Offset(center.x - outerRingR, center.y - outerRingR),
                        size = Size(outerRingR * 2f, outerRingR * 2f),
                        style = Stroke(width = 2.8.dp.toPx(), cap = StrokeCap.Round)
                    )
                    drawCircle(
                        color = AyraCyanHighlight.copy(alpha = 0.5f),
                        radius = midRingR,
                        center = center,
                        style = Stroke(width = 1.8.dp.toPx())
                    )
                }

                AssistantPhase.WAITING -> {
                    drawArc(
                        color = AyraCyanHighlight.copy(alpha = 0.78f),
                        startAngle = -orbitAngle * 0.6f,
                        sweepAngle = 120f,
                        useCenter = false,
                        topLeft = Offset(center.x - outerRingR, center.y - outerRingR),
                        size = Size(outerRingR * 2f, outerRingR * 2f),
                        style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round)
                    )
                }

                AssistantPhase.USER_INTERRUPTING -> {
                    drawCircle(
                        color = Color(0xFFF43F5E).copy(alpha = 0.85f),
                        radius = outerRingR,
                        center = center,
                        style = Stroke(width = 2.8.dp.toPx())
                    )
                }

                AssistantPhase.PAUSED, AssistantPhase.INTERRUPTED -> {
                    drawCircle(
                        color = Color(0xFFF59E0B).copy(alpha = 0.72f),
                        radius = outerRingR,
                        center = center,
                        style = Stroke(width = 2.4.dp.toPx())
                    )
                }

                AssistantPhase.RECOVERING -> {
                    drawArc(
                        color = AyraCyanHighlight.copy(alpha = 0.85f),
                        startAngle = orbitAngle * 1.4f,
                        sweepAngle = 210f,
                        useCenter = false,
                        topLeft = Offset(center.x - outerRingR, center.y - outerRingR),
                        size = Size(outerRingR * 2f, outerRingR * 2f),
                        style = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round)
                    )
                }

                AssistantPhase.STARTING -> {
                    drawArc(
                        color = AyraCyanHighlight.copy(alpha = 0.85f),
                        startAngle = orbitAngle * 1.2f,
                        sweepAngle = 150f,
                        useCenter = false,
                        topLeft = Offset(center.x - outerRingR, center.y - outerRingR),
                        size = Size(outerRingR * 2f, outerRingR * 2f),
                        style = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round)
                    )
                }
            }

            // Glassmorphic core sphere with flowing inner luminous highlight
            val radAngle = Math.toRadians(orbitAngle.toDouble())
            val innerOffsetX = (cos(radAngle) * animatedRadius * 0.14f).toFloat()
            val innerOffsetY = (sin(radAngle) * animatedRadius * 0.14f).toFloat()
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color.White.copy(alpha = if (phase == AssistantPhase.SHUTDOWN) 0.35f else 0.94f),
                        primaryGlow,
                        secondaryGlow,
                        AyraDeepBlack
                    ),
                    center = Offset(
                        center.x - animatedRadius * 0.24f + innerOffsetX,
                        center.y - animatedRadius * 0.24f + innerOffsetY
                    ),
                    radius = animatedRadius * 1.25f
                ),
                radius = animatedRadius,
                center = center
            )

            // Subtle inner glass rim reflection
            drawCircle(
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.55f),
                        Color.Transparent,
                        primaryGlow.copy(alpha = 0.35f)
                    ),
                    start = Offset(center.x - animatedRadius, center.y - animatedRadius),
                    end = Offset(center.x + animatedRadius, center.y + animatedRadius)
                ),
                radius = animatedRadius,
                center = center,
                style = Stroke(width = 1.6.dp.toPx())
            )

            // Crisp checkmark emblem inside core during SUCCESS phase
            if (phase == AssistantPhase.SUCCESS && isHeroScale) {
                val checkPath = Path().apply {
                    moveTo(center.x - animatedRadius * 0.28f, center.y + animatedRadius * 0.02f)
                    lineTo(center.x - animatedRadius * 0.06f, center.y + animatedRadius * 0.24f)
                    lineTo(center.x + animatedRadius * 0.30f, center.y - animatedRadius * 0.18f)
                }
                drawPath(
                    path = checkPath,
                    color = Color.White,
                    style = Stroke(
                        width = 4.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                )
            }
        }
    }
}
