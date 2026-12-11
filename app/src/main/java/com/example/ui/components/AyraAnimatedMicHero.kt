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
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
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
import com.example.ui.theme.AyraSapphireBlue
import com.example.ui.theme.AyraSuccess
import com.example.ui.theme.AyraVioletDeep
import com.example.ui.theme.AyraWarning
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Premium Animated AI Microphone + Live Acoustic Wave Hero for the AYRA AI Home Screen.
 * Replaces the previous female portrait completely while preserving glowing obsidian/violet/cyan polish
 * and Nokia C30 low-RAM frame-throttling.
 */
@Composable
fun AyraAnimatedMicHero(
    snapshot: AssistantSessionSnapshot,
    isOnline: Boolean,
    size: Dp = 240.dp,
    lowEndModeOption: LowEndModeOption = LowEndModeOption.AUTO,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val isLowRam = rememberIsLowMemoryDevice(lowEndModeOption)
    val phase = snapshot.phase
    val isStaticPhase = phase == AssistantPhase.SHUTDOWN || phase == AssistantPhase.SILENT
    val transition = rememberInfiniteTransition(label = "ayra_mic_hero")

    val rawBreath by transition.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = when (phase) {
                    AssistantPhase.USER_INTERRUPTING, AssistantPhase.ERROR -> 380
                    AssistantPhase.STARTING, AssistantPhase.LISTENING, AssistantPhase.SPEAKING -> 1150
                    AssistantPhase.SLEEPING -> 3400
                    else -> 2100
                },
                easing = FastOutSlowInEasing
            ),
            repeatMode = RepeatMode.Reverse
        ),
        label = "mic_hero_breath"
    )
    val breath = if (isStaticPhase || (isLowRam && phase == AssistantPhase.IDLE)) 1.0f else rawBreath

    val rawOrbit by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = when (phase) {
                    AssistantPhase.STARTING, AssistantPhase.THINKING, AssistantPhase.EXECUTING -> 1600
                    AssistantPhase.RECOVERING, AssistantPhase.TRANSCRIBING -> 1900
                    else -> 5200
                },
                easing = LinearEasing
            ),
            repeatMode = RepeatMode.Restart
        ),
        label = "mic_hero_orbit"
    )
    val orbitAngle = if (isStaticPhase || (isLowRam && phase == AssistantPhase.IDLE)) 0f else rawOrbit

    val smoothMicLevel by animateFloatAsState(
        targetValue = snapshot.micRmsNormalized.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 80),
        label = "mic_hero_rms"
    )
    val smoothSpeakLevel by animateFloatAsState(
        targetValue = snapshot.speakingEnergy.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 100),
        label = "mic_hero_speak"
    )

    val primaryGlow = when (phase) {
        AssistantPhase.STARTING -> AyraCyanHighlight
        AssistantPhase.LISTENING -> AyraCyanHighlight
        AssistantPhase.SPEAKING -> Color(0xFFD946EF)
        AssistantPhase.USER_INTERRUPTING -> Color(0xFFF43F5E)
        AssistantPhase.INTERRUPTED -> AyraWarning
        AssistantPhase.THINKING, AssistantPhase.TRANSCRIBING -> AyraMetallicPurple
        AssistantPhase.EXECUTING -> AyraCyanHighlight
        AssistantPhase.RECOVERING -> AyraCyanHighlight
        AssistantPhase.SUCCESS -> AyraSuccess
        AssistantPhase.ERROR -> AyraError
        AssistantPhase.PAUSED -> AyraWarning
        AssistantPhase.WAITING -> AyraSapphireBlue
        AssistantPhase.SILENT -> Color(0xFF64748B)
        AssistantPhase.SLEEPING -> Color(0xFF5B4B9E)
        AssistantPhase.SHUTDOWN -> Color(0xFF334155)
        AssistantPhase.IDLE -> if (isOnline) AyraSapphireBlue else Color(0xFF64748B)
    }

    val secondaryGlow = when (phase) {
        AssistantPhase.SPEAKING -> AyraSapphireBlue
        AssistantPhase.USER_INTERRUPTING -> AyraMetallicPurple
        AssistantPhase.STARTING, AssistantPhase.LISTENING -> AyraSapphireBlue
        AssistantPhase.SUCCESS -> AyraCyanHighlight
        AssistantPhase.ERROR -> Color(0xFF991B1B)
        else -> AyraVioletDeep
    }

    val coreDiameter = size * 0.44f
    val micIconSize = size * 0.19f
    val activeEnergy = when (phase) {
        AssistantPhase.STARTING -> 0.28f
        AssistantPhase.LISTENING -> smoothMicLevel
        AssistantPhase.SPEAKING -> smoothSpeakLevel
        AssistantPhase.USER_INTERRUPTING -> maxOf(smoothMicLevel, 0.55f)
        else -> 0f
    }

    val centerIcon = when (phase) {
        AssistantPhase.SILENT, AssistantPhase.SHUTDOWN -> Icons.Filled.MicOff
        AssistantPhase.PAUSED -> Icons.Filled.Pause
        AssistantPhase.SPEAKING -> Icons.Filled.GraphicEq
        else -> Icons.Filled.Mic
    }

    val clickModifier = if (onClick != null) {
        Modifier
            .clip(CircleShape)
            .clickable(onClick = onClick)
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .size(size)
            .then(clickModifier)
            .semantics {
                contentDescription = "AYRA AI অ্যানিমেটেড মাইক্রোফোন — ${phase.name.lowercase()}"
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(size)) {
            val minDim = this.size.minDimension
            val center = Offset(this.size.width / 2f, this.size.height / 2f)
            val coreR = (coreDiameter.toPx() / 2f) * (0.96f + activeEnergy * 0.12f)

            // Ambient radial halo
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        primaryGlow.copy(alpha = if (phase == AssistantPhase.SHUTDOWN) 0.14f else 0.42f),
                        secondaryGlow.copy(alpha = 0.16f),
                        Color.Transparent
                    ),
                    center = center,
                    radius = minDim * 0.50f
                ),
                radius = minDim * 0.50f,
                center = center
            )

            // Outer harmonic sound rings
            val ring1R = (coreR * (1.28f + activeEnergy * 0.22f) * breath).coerceAtMost(minDim * 0.46f)
            val ring2R = (coreR * (1.56f + activeEnergy * 0.26f)).coerceAtMost(minDim * 0.49f)
            drawCircle(
                color = primaryGlow.copy(alpha = if (isStaticPhase) 0.20f else 0.52f),
                radius = ring1R,
                center = center,
                style = Stroke(width = 2.4.dp.toPx())
            )
            drawCircle(
                color = secondaryGlow.copy(alpha = if (isStaticPhase) 0.14f else 0.34f),
                radius = ring2R,
                center = center,
                style = Stroke(width = 1.6.dp.toPx())
            )

            // Phase-specific live acoustic bars or orbital thinking arcs
            when (phase) {
                AssistantPhase.LISTENING, AssistantPhase.SPEAKING, AssistantPhase.USER_INTERRUPTING -> {
                    val spokeCount = if (isLowRam) 14 else 24
                    val rStart = coreR * 1.15f
                    for (i in 0 until spokeCount) {
                        val theta = Math.toRadians(i * (360.0 / spokeCount) + orbitAngle * 0.45)
                        val wave = 0.35f + 0.65f * abs(sin(i * 0.85 + Math.toRadians(orbitAngle.toDouble()) * 2.0)).toFloat()
                        val barLen = (4.dp.toPx() + (activeEnergy.coerceAtLeast(0.18f) * 20.dp.toPx() * wave))
                        val rEnd = (rStart + barLen).coerceAtMost(minDim * 0.49f)
                        drawLine(
                            color = (if (i % 2 == 0) primaryGlow else AyraCyanHighlight).copy(alpha = 0.85f),
                            start = Offset(
                                center.x + (rStart * cos(theta)).toFloat(),
                                center.y + (rStart * sin(theta)).toFloat()
                            ),
                            end = Offset(
                                center.x + (rEnd * cos(theta)).toFloat(),
                                center.y + (rEnd * sin(theta)).toFloat()
                            ),
                            strokeWidth = 2.6.dp.toPx(),
                            cap = StrokeCap.Round
                        )
                    }
                }

                AssistantPhase.THINKING, AssistantPhase.TRANSCRIBING, AssistantPhase.EXECUTING, AssistantPhase.RECOVERING -> {
                    drawArc(
                        color = primaryGlow,
                        startAngle = orbitAngle,
                        sweepAngle = 145f,
                        useCenter = false,
                        topLeft = Offset(center.x - ring1R, center.y - ring1R),
                        size = Size(ring1R * 2f, ring1R * 2f),
                        style = Stroke(width = 3.2.dp.toPx(), cap = StrokeCap.Round)
                    )
                    drawArc(
                        color = AyraCyanHighlight.copy(alpha = 0.8f),
                        startAngle = -orbitAngle * 1.2f,
                        sweepAngle = 110f,
                        useCenter = false,
                        topLeft = Offset(center.x - ring2R, center.y - ring2R),
                        size = Size(ring2R * 2f, ring2R * 2f),
                        style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
                    )
                }

                else -> {
                    val dotCount = if (isLowRam) 4 else 6
                    for (i in 0 until dotCount) {
                        val theta = Math.toRadians(orbitAngle.toDouble() + i * (360.0 / dotCount))
                        drawCircle(
                            color = primaryGlow.copy(alpha = if (isStaticPhase) 0.25f else 0.72f),
                            radius = 2.6.dp.toPx(),
                            center = Offset(
                                center.x + (ring1R * cos(theta)).toFloat(),
                                center.y + (ring1R * sin(theta)).toFloat()
                            )
                        )
                    }
                }
            }
        }

        // Core obsidian-glow circle holding the crisp Vector Microphone
        Box(
            modifier = Modifier
                .size(coreDiameter)
                .clip(CircleShape)
                .background(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            primaryGlow.copy(alpha = 0.92f),
                            secondaryGlow,
                            AyraDeepBlack
                        )
                    )
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = centerIcon,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(micIconSize)
            )
        }
    }
}
