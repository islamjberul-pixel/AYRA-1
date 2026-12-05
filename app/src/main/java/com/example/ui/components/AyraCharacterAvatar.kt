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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.data.repository.LowEndModeOption
import com.example.session.AssistantPhase
import com.example.session.AssistantSessionSnapshot
import com.example.ui.theme.AyraCyanHighlight
import com.example.ui.theme.AyraError
import com.example.ui.theme.AyraMetallicPurple
import com.example.ui.theme.AyraSapphireBlue
import com.example.ui.theme.AyraSuccess
import com.example.voice.LipSyncFrame
import com.example.voice.Viseme
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.sin

/**
 * Interactive, real-time animated AYRA AI Female Assistant Character modeled after Reference Image 1:
 * - Dark cosmic tech suit with glowing cyan seams & "A" chest emblem
 * - Long violet-indigo shaded hair & glowing cyber-headphones
 * - Natural timed eye blinking, attentive Listening Mode gaze/eyelid softening, gentle breathing & head nod
 * - Sample-accurate audio-driven Lip Synchronization (viseme mouth + jaw + teeth + lip contour)
 * - Dual purple/cyan orbital neon rings matching Normal, Listening, Speaking & all operational states
 */
@Composable
fun AyraCharacterAvatar(
    snapshot: AssistantSessionSnapshot,
    isOnline: Boolean,
    size: Dp = 252.dp,
    lowEndModeOption: LowEndModeOption = LowEndModeOption.AUTO,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val isLowRam = rememberIsLowMemoryDevice(lowEndModeOption)
    val phase = snapshot.phase
    val isStaticPhase = phase == AssistantPhase.SHUTDOWN || phase == AssistantPhase.SILENT

    // Natural timed eye-blinking cycle (every ~3.4–4.6s)
    var isBlinking by remember { mutableStateOf(false) }
    LaunchedEffect(phase) {
        if (phase == AssistantPhase.SHUTDOWN || phase == AssistantPhase.SLEEPING) {
            isBlinking = false
            return@LaunchedEffect
        }
        var cycle = 0
        while (true) {
            val waitMs = when (cycle % 3) {
                0 -> 3400L
                1 -> 4400L
                else -> 2900L
            }
            delay(waitMs)
            isBlinking = true
            delay(145L)
            isBlinking = false
            cycle++
        }
    }

    val eyeOpenTarget = when {
        phase == AssistantPhase.SLEEPING || phase == AssistantPhase.SHUTDOWN -> 0.08f
        isBlinking -> 0.06f
        phase == AssistantPhase.LISTENING -> 0.22f // Serene attentive lowered gaze matching Image 1 Listening Mode
        else -> 1.0f
    }
    val eyeOpenness by animateFloatAsState(
        targetValue = eyeOpenTarget,
        animationSpec = tween(durationMillis = if (isBlinking) 80 else 220),
        label = "avatar_eye_open"
    )

    // Smooth real-time Lip Sync interpolation from PCM/Viseme frames
    val targetLip: LipSyncFrame = if (phase == AssistantPhase.SPEAKING) snapshot.lipSyncFrame else LipSyncFrame()
    val jawOpen by animateFloatAsState(
        targetValue = targetLip.jawOpen.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 55, easing = FastOutSlowInEasing),
        label = "lip_jaw"
    )
    val mouthWidth by animateFloatAsState(
        targetValue = targetLip.mouthWidth.coerceIn(0.22f, 0.96f),
        animationSpec = tween(durationMillis = 60, easing = FastOutSlowInEasing),
        label = "lip_width"
    )
    val lipPucker by animateFloatAsState(
        targetValue = targetLip.lipPucker.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 60),
        label = "lip_pucker"
    )
    val mouthSmile by animateFloatAsState(
        targetValue = targetLip.smile.coerceIn(0f, 0.8f),
        animationSpec = tween(durationMillis = 75),
        label = "lip_smile"
    )
    val smoothSpeakEnergy by animateFloatAsState(
        targetValue = if (phase == AssistantPhase.SPEAKING) snapshot.speakingEnergy else 0f,
        animationSpec = tween(durationMillis = 85),
        label = "avatar_speak_energy"
    )
    val smoothMicLevel by animateFloatAsState(
        targetValue = if (phase == AssistantPhase.LISTENING) snapshot.micRmsNormalized else 0f,
        animationSpec = tween(durationMillis = 75),
        label = "avatar_mic_level"
    )

    // Ambient breathing, ring rotation & subtle head motion
    val transition = rememberInfiniteTransition(label = "ayra_character_anim")
    val rawBreath by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "avatar_breath"
    )
    val breath = if (isStaticPhase || (isLowRam && phase == AssistantPhase.IDLE)) 0.5f else rawBreath

    val rawOrbitAngle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = when (phase) {
                    AssistantPhase.SPEAKING -> 3800
                    AssistantPhase.THINKING, AssistantPhase.EXECUTING -> 2100
                    else -> 6800
                },
                easing = LinearEasing
            ),
            repeatMode = RepeatMode.Restart
        ),
        label = "avatar_ring_orbit"
    )
    val orbitAngle = if (isStaticPhase || (isLowRam && phase == AssistantPhase.IDLE)) 0f else rawOrbitAngle

    val primaryRingColor = when {
        phase == AssistantPhase.ERROR -> AyraError
        phase == AssistantPhase.SUCCESS -> AyraSuccess
        phase == AssistantPhase.SHUTDOWN -> Color(0xFF475569)
        phase == AssistantPhase.SLEEPING -> Color(0xFF6D5CE7)
        phase == AssistantPhase.SILENT -> Color(0xFF64748B)
        !isOnline && phase == AssistantPhase.IDLE -> Color(0xFF64748B)
        phase == AssistantPhase.LISTENING -> AyraCyanHighlight
        phase == AssistantPhase.SPEAKING -> Color(0xFFD946EF) // Bright neon purple-magenta accent from Image 1
        phase == AssistantPhase.THINKING -> AyraMetallicPurple
        else -> AyraMetallicPurple
    }
    val secondaryRingColor = when (phase) {
        AssistantPhase.ERROR -> Color(0xFFFB7185)
        AssistantPhase.SUCCESS -> AyraCyanHighlight
        AssistantPhase.LISTENING -> AyraSapphireBlue
        AssistantPhase.SPEAKING -> AyraCyanHighlight
        else -> AyraCyanHighlight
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
                contentDescription = "AYRA AI অ্যাসিস্ট্যান্ট ক্যারেক্টার, ${phase.name.lowercase()}"
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(size)) {
            val w = this.size.width
            val h = this.size.height
            val cx = w / 2f
            val cy = h / 2f
            val r = minOf(w, h) * 0.42f

            // Subtle body breathing & speaking head tilt/nod
            val breathOffsetY = (breath - 0.5f) * h * 0.014f
            val headBobY = if (phase == AssistantPhase.SPEAKING) {
                -smoothSpeakEnergy * h * 0.015f
            } else if (phase == AssistantPhase.LISTENING) {
                smoothMicLevel * h * 0.008f
            } else {
                0f
            }
            val headTiltDeg = when (phase) {
                AssistantPhase.SPEAKING -> sin(orbitAngle * 0.055f) * (1.2f + smoothSpeakEnergy * 2.2f)
                AssistantPhase.LISTENING -> 1.8f * (breath - 0.5f)
                AssistantPhase.THINKING -> -3.0f
                else -> 1.0f * (breath - 0.5f)
            }

            // 1. Deep outer cosmic backdrop glow behind character
            if (!isLowRam || phase != AssistantPhase.IDLE) {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            primaryRingColor.copy(alpha = if (phase == AssistantPhase.SHUTDOWN) 0.10f else 0.34f),
                            secondaryRingColor.copy(alpha = if (phase == AssistantPhase.SHUTDOWN) 0.04f else 0.14f),
                            Color.Transparent
                        ),
                        center = Offset(cx, cy),
                        radius = w * 0.50f
                    ),
                    radius = w * 0.50f,
                    center = Offset(cx, cy)
                )
            }

            // 2. Back Orbital Ring Arc (Normal / Speaking / Listening)
            drawCharacterHaloBack(
                cx = cx,
                cy = cy,
                r = r,
                phase = phase,
                orbitAngle = orbitAngle,
                speakEnergy = smoothSpeakEnergy,
                micLevel = smoothMicLevel,
                primaryColor = primaryRingColor,
                secondaryColor = secondaryRingColor,
                isLowRam = isLowRam
            )

            // 3. Female Assistant Illustration (Torso + Hair + Face + Headphones + Lip-Synced Mouth)
            val suitShiftY = breathOffsetY
            drawFemaleCharacterTorsoAndSuit(
                cx = cx,
                cy = cy + suitShiftY,
                r = r,
                accentColor = secondaryRingColor,
                isShutdown = phase == AssistantPhase.SHUTDOWN
            )

            // Long dark hair behind head & shoulders
            drawBackHair(
                cx = cx,
                cy = cy + headBobY + breathOffsetY * 0.6f,
                r = r,
                rimColor = primaryRingColor
            )

            // Head & expressive face inside subtle head-tilt transform
            withTransform({
                rotate(degrees = headTiltDeg, pivot = Offset(cx, cy - r * 0.12f))
                translate(top = headBobY + breathOffsetY * 0.5f)
            }) {
                drawHeadAndFace(
                    cx = cx,
                    cy = cy,
                    r = r,
                    eyeOpenness = eyeOpenness,
                    phase = phase,
                    jawOpen = jawOpen,
                    mouthWidth = mouthWidth,
                    lipPucker = lipPucker,
                    mouthSmile = mouthSmile,
                    viseme = targetLip.viseme,
                    speakEnergy = smoothSpeakEnergy,
                    headphoneAccent = secondaryRingColor,
                    hairRimColor = primaryRingColor
                )
            }

            // 4. Foreground Orbiting Neon Ring & Listening/Speaking Side Equalizers (Image 1 signature!)
            drawCharacterHaloFront(
                cx = cx,
                cy = cy,
                r = r,
                phase = phase,
                orbitAngle = orbitAngle,
                speakEnergy = smoothSpeakEnergy,
                micLevel = smoothMicLevel,
                primaryColor = primaryRingColor,
                secondaryColor = secondaryRingColor,
                isLowRam = isLowRam
            )
        }
    }
}

private fun DrawScope.drawCharacterHaloBack(
    cx: Float,
    cy: Float,
    r: Float,
    phase: AssistantPhase,
    orbitAngle: Float,
    speakEnergy: Float,
    micLevel: Float,
    primaryColor: Color,
    secondaryColor: Color,
    isLowRam: Boolean
) {
    // Base circular framing halo behind character (visible in Normal, Listening, Speaking)
    drawCircle(
        brush = Brush.sweepGradient(
            colors = listOf(
                primaryColor.copy(alpha = 0.55f),
                secondaryColor.copy(alpha = 0.85f),
                primaryColor.copy(alpha = 0.55f)
            ),
            center = Offset(cx, cy)
        ),
        radius = r * 1.03f,
        center = Offset(cx, cy),
        style = Stroke(width = 2.6.dp.toPx())
    )

    if (phase == AssistantPhase.LISTENING) {
        // Image 1 Listening Mode concentric upper acoustic halos
        val pulseR1 = r * (0.94f + micLevel * 0.08f)
        val pulseR2 = r * (1.07f + micLevel * 0.12f)
        drawArc(
            color = AyraCyanHighlight.copy(alpha = 0.72f),
            startAngle = 202f,
            sweepAngle = 136f,
            useCenter = false,
            topLeft = Offset(cx - pulseR1, cy - r * 0.10f - pulseR1),
            size = Size(pulseR1 * 2f, pulseR1 * 2f),
            style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round)
        )
        drawArc(
            color = AyraSapphireBlue.copy(alpha = 0.45f),
            startAngle = 210f,
            sweepAngle = 120f,
            useCenter = false,
            topLeft = Offset(cx - pulseR2, cy - r * 0.10f - pulseR2),
            size = Size(pulseR2 * 2f, pulseR2 * 2f),
            style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round)
        )

        // Left & right mini cyan listening equalizer bars next to headphones (Image 1 middle screen)
        if (!isLowRam) {
            val sideOffsets = listOf(-0.22f, -0.11f, 0f, 0.11f, 0.22f)
            for (side in listOf(-1f, 1f)) {
                sideOffsets.forEachIndexed { idx, xShiftFrac ->
                    val centerFactor = 1f - abs(idx - 2) * 0.26f
                    val barH = r * (0.08f + micLevel * 0.18f) * centerFactor
                    val bx = cx + side * (r * 0.84f + xShiftFrac * r * 0.45f)
                    val by = cy - r * 0.05f
                    drawLine(
                        color = AyraCyanHighlight.copy(alpha = 0.88f),
                        start = Offset(bx, by - barH),
                        end = Offset(bx, by + barH),
                        strokeWidth = 2.2.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                }
            }
        }
    } else if (phase == AssistantPhase.SPEAKING) {
        // Upper bright purple/cyan ring in Speaking Mode (Image 1 right screen)
        rotate(degrees = -12f + sin(orbitAngle * 0.04f) * 3f, pivot = Offset(cx, cy + r * 0.12f)) {
            val rx = r * (1.14f + speakEnergy * 0.06f)
            val ry = r * 0.34f
            drawOval(
                color = primaryColor.copy(alpha = 0.78f),
                topLeft = Offset(cx - rx, cy - r * 0.08f - ry),
                size = Size(rx * 2f, ry * 2f),
                style = Stroke(width = (2.6f + speakEnergy * 1.4f).dp.toPx())
            )
        }
    }
}

private fun DrawScope.drawCharacterHaloFront(
    cx: Float,
    cy: Float,
    r: Float,
    phase: AssistantPhase,
    orbitAngle: Float,
    speakEnergy: Float,
    micLevel: Float,
    primaryColor: Color,
    secondaryColor: Color,
    isLowRam: Boolean
) {
    // Sweeping front lower neon orbital ring framing the shoulders (signature Image 1 element)
    val tilt = when (phase) {
        AssistantPhase.SPEAKING -> 10f
        AssistantPhase.LISTENING -> 4f
        else -> 8f
    }
    rotate(degrees = tilt, pivot = Offset(cx, cy + r * 0.42f)) {
        val rx = r * (1.12f + if (phase == AssistantPhase.SPEAKING) speakEnergy * 0.06f else micLevel * 0.05f)
        val ry = r * 0.28f
        drawArc(
            brush = Brush.horizontalGradient(
                colors = listOf(
                    primaryColor.copy(alpha = 0.90f),
                    secondaryColor,
                    Color.White.copy(alpha = 0.92f),
                    secondaryColor
                )
            ),
            startAngle = 8f,
            sweepAngle = 164f,
            useCenter = false,
            topLeft = Offset(cx - rx, cy + r * 0.42f - ry),
            size = Size(rx * 2f, ry * 2f),
            style = Stroke(width = (2.8f + speakEnergy * 1.4f).dp.toPx(), cap = StrokeCap.Round)
        )
    }

    if (phase == AssistantPhase.THINKING || phase == AssistantPhase.EXECUTING) {
        val ringR = r * 1.08f
        drawArc(
            color = secondaryColor,
            startAngle = orbitAngle,
            sweepAngle = 95f,
            useCenter = false,
            topLeft = Offset(cx - ringR, cy - ringR),
            size = Size(ringR * 2f, ringR * 2f),
            style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
        )
    } else if (!isLowRam && phase != AssistantPhase.SHUTDOWN) {
        // Crisp tiny orbiting energy spark particle
        val rad = Math.toRadians(orbitAngle.toDouble())
        val px = cx + (r * 1.03f * kotlin.math.cos(rad)).toFloat()
        val py = cy + (r * 1.03f * kotlin.math.sin(rad)).toFloat()
        drawCircle(
            color = Color.White.copy(alpha = 0.85f),
            radius = 2.6.dp.toPx(),
            center = Offset(px, py)
        )
    }
}

private fun DrawScope.drawFemaleCharacterTorsoAndSuit(
    cx: Float,
    cy: Float,
    r: Float,
    accentColor: Color,
    isShutdown: Boolean
) {
    val suitTopY = cy + r * 0.28f
    val shoulderW = r * 0.82f
    val neckW = r * 0.16f

    // Neck shadow & skin
    val neckPath = Path().apply {
        moveTo(cx - neckW, cy + r * 0.06f)
        lineTo(cx + neckW, cy + r * 0.06f)
        lineTo(cx + neckW * 1.15f, suitTopY + r * 0.08f)
        lineTo(cx - neckW * 1.15f, suitTopY + r * 0.08f)
        close()
    }
    drawPath(
        path = neckPath,
        brush = Brush.verticalGradient(
            colors = listOf(Color(0xFFE7B6A2), Color(0xFFF6CFC0)),
            startY = cy + r * 0.04f,
            endY = suitTopY + r * 0.10f
        )
    )

    // Futuristic dark navy cosmic suit torso
    val suitPath = Path().apply {
        moveTo(cx - shoulderW, cy + r * 0.86f)
        cubicTo(
            cx - shoulderW * 0.96f, cy + r * 0.50f,
            cx - r * 0.44f, suitTopY + r * 0.06f,
            cx - neckW * 1.35f, suitTopY
        )
        // High tech collar
        lineTo(cx - neckW * 1.05f, suitTopY - r * 0.07f)
        lineTo(cx, suitTopY + r * 0.14f)
        lineTo(cx + neckW * 1.05f, suitTopY - r * 0.07f)
        lineTo(cx + neckW * 1.35f, suitTopY)
        cubicTo(
            cx + r * 0.44f, suitTopY + r * 0.06f,
            cx + shoulderW * 0.96f, cy + r * 0.50f,
            cx + shoulderW, cy + r * 0.86f
        )
        close()
    }
    drawPath(
        path = suitPath,
        brush = Brush.verticalGradient(
            colors = listOf(Color(0xFF192247), Color(0xFF0E142D), Color(0xFF070A18)),
            startY = suitTopY,
            endY = cy + r * 0.90f
        )
    )

    // Glowing cyan collar trim & shoulder seam lines (Image 1 suit pattern)
    val seamColor = if (isShutdown) Color(0xFF475569) else accentColor
    val collarLine = Path().apply {
        moveTo(cx - neckW * 1.1f, suitTopY - r * 0.05f)
        lineTo(cx, suitTopY + r * 0.14f)
        lineTo(cx + neckW * 1.1f, suitTopY - r * 0.05f)
    }
    drawPath(
        path = collarLine,
        color = seamColor.copy(alpha = 0.90f),
        style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
    )

    for (side in listOf(-1f, 1f)) {
        val seam = Path().apply {
            moveTo(cx + side * neckW * 1.3f, suitTopY + r * 0.03f)
            quadraticTo(
                cx + side * r * 0.46f, suitTopY + r * 0.16f,
                cx + side * r * 0.64f, cy + r * 0.72f
            )
        }
        drawPath(
            path = seam,
            color = seamColor.copy(alpha = 0.52f),
            style = Stroke(width = 1.4.dp.toPx(), cap = StrokeCap.Round)
        )
    }

    // Chest "A" emblem (left chest just like Image 1)
    val ex = cx + r * 0.23f
    val ey = cy + r * 0.58f
    val eSize = r * 0.095f
    val emblemA = Path().apply {
        moveTo(ex, ey - eSize)
        lineTo(ex - eSize * 0.75f, ey + eSize * 0.75f)
        moveTo(ex, ey - eSize)
        lineTo(ex + eSize * 0.75f, ey + eSize * 0.75f)
        moveTo(ex - eSize * 0.45f, ey + eSize * 0.25f)
        lineTo(ex + eSize * 0.45f, ey + eSize * 0.25f)
    }
    drawPath(
        path = emblemA,
        color = seamColor.copy(alpha = 0.95f),
        style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
    )
}

private fun DrawScope.drawBackHair(
    cx: Float,
    cy: Float,
    r: Float,
    rimColor: Color
) {
    val backHair = Path().apply {
        moveTo(cx - r * 0.50f, cy - r * 0.45f)
        cubicTo(
            cx - r * 0.74f, cy - r * 0.08f,
            cx - r * 0.74f, cy + r * 0.45f,
            cx - r * 0.48f, cy + r * 0.78f
        )
        lineTo(cx + r * 0.48f, cy + r * 0.78f)
        cubicTo(
            cx + r * 0.74f, cy + r * 0.45f,
            cx + r * 0.74f, cy - r * 0.08f,
            cx + r * 0.50f, cy - r * 0.45f
        )
        cubicTo(
            cx + r * 0.30f, cy - r * 0.80f,
            cx - r * 0.30f, cy - r * 0.80f,
            cx - r * 0.50f, cy - r * 0.45f
        )
        close()
    }
    drawPath(
        path = backHair,
        brush = Brush.verticalGradient(
            colors = listOf(Color(0xFF1A1635), Color(0xFF100E24), Color(0xFF1E1740))
        )
    )
    drawPath(
        path = backHair,
        color = rimColor.copy(alpha = 0.35f),
        style = Stroke(width = 1.4.dp.toPx())
    )
}

private fun DrawScope.drawHeadAndFace(
    cx: Float,
    cy: Float,
    r: Float,
    eyeOpenness: Float,
    phase: AssistantPhase,
    jawOpen: Float,
    mouthWidth: Float,
    lipPucker: Float,
    mouthSmile: Float,
    viseme: Viseme,
    speakEnergy: Float,
    headphoneAccent: Color,
    hairRimColor: Color
) {
    val headCy = cy - r * 0.16f
    val faceW = r * 0.36f
    val faceH = r * 0.44f
    val chinDrop = jawOpen * r * 0.045f

    // Cyber headphone band arching cleanly over top of head
    drawArc(
        brush = Brush.horizontalGradient(
            colors = listOf(AyraSapphireBlue, Color(0xFF1E294E), AyraSapphireBlue)
        ),
        startAngle = 192f,
        sweepAngle = 156f,
        useCenter = false,
        topLeft = Offset(cx - r * 0.52f, headCy - r * 0.58f),
        size = Size(r * 1.04f, r * 0.92f),
        style = Stroke(width = 7.dp.toPx(), cap = StrokeCap.Round)
    )

    // Face contour with smooth chin/jaw drop synced to lip articulation
    val facePath = Path().apply {
        moveTo(cx, headCy - faceH * 0.95f)
        cubicTo(
            cx + faceW * 1.05f, headCy - faceH * 0.90f,
            cx + faceW * 1.02f, headCy + faceH * 0.12f,
            cx + faceW * 0.72f, headCy + faceH * 0.52f + chinDrop * 0.5f
        )
        quadraticTo(
            cx, headCy + faceH * 0.98f + chinDrop,
            cx - faceW * 0.72f, headCy + faceH * 0.52f + chinDrop * 0.5f
        )
        cubicTo(
            cx - faceW * 1.02f, headCy + faceH * 0.12f,
            cx - faceW * 1.05f, headCy - faceH * 0.90f,
            cx, headCy - faceH * 0.95f
        )
        close()
    }
    drawPath(
        path = facePath,
        brush = Brush.radialGradient(
            colors = listOf(Color(0xFFFFE5D8), Color(0xFFFBD1BF), Color(0xFFEEB6A1)),
            center = Offset(cx, headCy - faceH * 0.15f),
            radius = faceH * 1.25f
        )
    )

    // Soft rosy cheek glow
    for (side in listOf(-1f, 1f)) {
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Color(0x55F472B6), Color.Transparent),
                center = Offset(cx + side * faceW * 0.54f, headCy + faceH * 0.14f),
                radius = faceW * 0.34f
            ),
            radius = faceW * 0.34f,
            center = Offset(cx + side * faceW * 0.54f, headCy + faceH * 0.14f)
        )
    }

    // Front hair bangs parting naturally at center forehead & framing cheekbones
    for (side in listOf(-1f, 1f)) {
        val bang = Path().apply {
            moveTo(cx, headCy - faceH * 0.78f)
            cubicTo(
                cx + side * faceW * 0.45f, headCy - faceH * 1.05f,
                cx + side * faceW * 1.18f, headCy - faceH * 0.72f,
                cx + side * faceW * 1.08f, headCy + faceH * 0.25f
            )
            cubicTo(
                cx + side * faceW * 0.95f, headCy - faceH * 0.15f,
                cx + side * faceW * 0.75f, headCy - faceH * 0.55f,
                cx, headCy - faceH * 0.78f
            )
            close()
        }
        drawPath(
            path = bang,
            brush = Brush.linearGradient(
                colors = listOf(Color(0xFF15122B), Color(0xFF231C4A)),
                start = Offset(cx, headCy - faceH),
                end = Offset(cx + side * faceW, headCy + faceH * 0.25f)
            )
        )
        drawPath(
            path = bang,
            color = hairRimColor.copy(alpha = 0.26f),
            style = Stroke(width = 1.dp.toPx())
        )
    }

    // Expressive eyebrows with micro-motion
    val browLift = when {
        phase == AssistantPhase.SPEAKING -> -speakEnergy * faceH * 0.06f
        phase == AssistantPhase.LISTENING -> -faceH * 0.02f
        else -> 0f
    }
    val eyeY = headCy - faceH * 0.07f
    val eyeOffsetX = faceW * 0.43f
    val eyeW = faceW * 0.27f
    val eyeH = faceW * 0.18f

    for (side in listOf(-1f, 1f)) {
        val ex = cx + side * eyeOffsetX
        val browPath = Path().apply {
            moveTo(ex - eyeW * 1.05f, eyeY - eyeH * 1.35f + browLift)
            quadraticTo(
                ex,
                eyeY - eyeH * 1.85f + browLift,
                ex + eyeW * 1.05f,
                eyeY - eyeH * 1.25f + browLift
            )
        }
        drawPath(
            path = browPath,
            color = Color(0xFF231B3D),
            style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round)
        )

        // Eyes (open expressive indigo-violet irises or serene curved closed lashes)
        if (eyeOpenness > 0.30f) {
            val openH = eyeH * eyeOpenness
            // Sclera
            drawOval(
                color = Color(0xFFFFFBFB),
                topLeft = Offset(ex - eyeW, eyeY - openH),
                size = Size(eyeW * 2f, openH * 2f)
            )
            // Iris with violet-indigo glow (matching Image 1 & 2 character eyes)
            val irisR = (minOf(eyeW, openH) * 0.85f).coerceAtLeast(1f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0xFF312E81), Color(0xFF6D28D9), Color(0xFF1E1B4B)),
                    center = Offset(ex, eyeY),
                    radius = irisR
                ),
                radius = irisR,
                center = Offset(ex, eyeY)
            )
            // Pupil + crisp catchlight reflection
            drawCircle(
                color = Color(0xFF0F0D1D),
                radius = irisR * 0.48f,
                center = Offset(ex, eyeY)
            )
            drawCircle(
                color = Color.White.copy(alpha = 0.94f),
                radius = irisR * 0.24f,
                center = Offset(ex - irisR * 0.32f, eyeY - irisR * 0.30f)
            )
            // Upper lash curve
            val lash = Path().apply {
                moveTo(ex - eyeW * 1.08f, eyeY)
                quadraticTo(ex, eyeY - openH * 1.22f, ex + eyeW * 1.08f, eyeY)
            }
            drawPath(
                path = lash,
                color = Color(0xFF151128),
                style = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round)
            )
        } else {
            // Serene / blinking / attentive Listening Mode soft downward eyelash arc (matches Image 1 Listening!)
            val closedLash = Path().apply {
                moveTo(ex - eyeW * 1.0f, eyeY - eyeH * 0.10f)
                quadraticTo(ex, eyeY + eyeH * 0.65f, ex + eyeW * 1.0f, eyeY - eyeH * 0.10f)
            }
            drawPath(
                path = closedLash,
                color = Color(0xFF1B1530),
                style = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round)
            )
        }
    }

    // Subtle delicate nose bridge & tip shadow
    val noseY = headCy + faceH * 0.20f
    drawArc(
        color = Color(0xFFD59B86),
        startAngle = 25f,
        sweepAngle = 130f,
        useCenter = false,
        topLeft = Offset(cx - faceW * 0.08f, noseY - faceW * 0.04f),
        size = Size(faceW * 0.16f, faceW * 0.10f),
        style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round)
    )

    // Audio-Synchronized Lip & Mouth Viseme Renderer
    drawLipSyncedMouth(
        cx = cx,
        mouthCy = headCy + faceH * 0.50f + chinDrop * 0.35f,
        maxHalfWidth = faceW * 0.36f,
        maxOpenHeight = faceH * 0.22f,
        jawOpen = jawOpen,
        mouthWidth = mouthWidth,
        lipPucker = lipPucker,
        smile = mouthSmile,
        viseme = viseme
    )

    // Glowing Futuristic Cyber-Headphones over both ears (Image 1 signature)
    for (side in listOf(-1f, 1f)) {
        val cupX = cx + side * (faceW * 1.15f)
        val cupY = headCy + faceH * 0.02f
        val cupW = r * 0.15f
        val cupH = r * 0.28f

        drawRoundRect(
            color = Color(0xFF0E1733),
            topLeft = Offset(cupX - cupW / 2f, cupY - cupH / 2f),
            size = Size(cupW, cupH),
            cornerRadius = CornerRadius(cupW * 0.45f, cupW * 0.45f)
        )
        drawRoundRect(
            brush = Brush.verticalGradient(
                colors = listOf(headphoneAccent, AyraSapphireBlue, AyraMetallicPurple)
            ),
            topLeft = Offset(cupX - cupW / 2f, cupY - cupH / 2f),
            size = Size(cupW, cupH),
            cornerRadius = CornerRadius(cupW * 0.45f, cupW * 0.45f),
            style = Stroke(width = 2.4.dp.toPx())
        )
        // Bright inner cyan LED accent bar on ear cup
        drawLine(
            color = Color.White.copy(alpha = 0.90f),
            start = Offset(cupX + side * cupW * 0.12f, cupY - cupH * 0.25f),
            end = Offset(cupX + side * cupW * 0.12f, cupY + cupH * 0.25f),
            strokeWidth = 2.2.dp.toPx(),
            cap = StrokeCap.Round
        )
    }
}

private fun DrawScope.drawLipSyncedMouth(
    cx: Float,
    mouthCy: Float,
    maxHalfWidth: Float,
    maxOpenHeight: Float,
    jawOpen: Float,
    mouthWidth: Float,
    lipPucker: Float,
    smile: Float,
    viseme: Viseme
) {
    val halfW = (maxHalfWidth * mouthWidth * (1f - lipPucker * 0.26f)).coerceAtLeast(4.dp.toPx())
    val openH = (maxOpenHeight * jawOpen).coerceAtLeast(0f)

    if (openH < 1.6.dp.toPx() || viseme == Viseme.MBP_CLOSED) {
        // Closed resting smile / pressed bilabial lips
        val curveDepth = halfW * 0.22f * smile
        val restPath = Path().apply {
            moveTo(cx - halfW, mouthCy - curveDepth * 0.35f)
            quadraticTo(cx, mouthCy + curveDepth, cx + halfW, mouthCy - curveDepth * 0.35f)
        }
        drawPath(
            path = restPath,
            color = Color(0xFFB85467),
            style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round)
        )
        // Soft lower-lip highlight
        drawLine(
            color = Color(0x66FFFFFF),
            start = Offset(cx - halfW * 0.42f, mouthCy + curveDepth * 0.85f + 2.dp.toPx()),
            end = Offset(cx + halfW * 0.42f, mouthCy + curveDepth * 0.85f + 2.dp.toPx()),
            strokeWidth = 1.4.dp.toPx(),
            cap = StrokeCap.Round
        )
        return
    }

    // Active speaking oral cavity
    val topY = mouthCy - openH * 0.42f
    val bottomY = mouthCy + openH * 0.72f

    val mouthCavity = Path().apply {
        moveTo(cx - halfW, mouthCy)
        // Upper cupid bow contour
        cubicTo(
            cx - halfW * 0.45f, topY,
            cx + halfW * 0.45f, topY,
            cx + halfW, mouthCy
        )
        // Lower lip curve
        cubicTo(
            cx + halfW * 0.55f, bottomY,
            cx - halfW * 0.55f, bottomY,
            cx - halfW, mouthCy
        )
        close()
    }

    // Inner dark oral cavity
    drawPath(
        path = mouthCavity,
        color = Color(0xFF471222)
    )

    // Soft tongue hint on wider open vowels (AA / CONSONANT_OPEN)
    if (jawOpen > 0.30f) {
        drawOval(
            color = Color(0xFFBE4E63),
            topLeft = Offset(cx - halfW * 0.46f, mouthCy + openH * 0.16f),
            size = Size(halfW * 0.92f, openH * 0.48f)
        )
    }

    // Upper teeth glint (natural, crisp on AE_AA, EE_IH, FV_DENTAL)
    if (jawOpen > 0.16f && viseme != Viseme.OO_UH) {
        val teethPath = Path().apply {
            moveTo(cx - halfW * 0.70f, mouthCy - openH * 0.06f)
            quadraticTo(cx, topY + openH * 0.12f, cx + halfW * 0.70f, mouthCy - openH * 0.06f)
            lineTo(cx + halfW * 0.58f, mouthCy + openH * 0.10f)
            quadraticTo(cx, mouthCy + openH * 0.14f, cx - halfW * 0.58f, mouthCy + openH * 0.10f)
            close()
        }
        drawPath(path = teethPath, color = Color(0xFFFDF8FA))
    }

    // Warm rose-coral lip outline
    drawPath(
        path = mouthCavity,
        color = Color(0xFFD16378),
        style = Stroke(width = 2.2.dp.toPx(), join = StrokeJoin.Round)
    )
}
