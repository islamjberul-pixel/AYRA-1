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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.repository.LowEndModeOption
import com.example.session.AssistantPhase
import com.example.session.AssistantSessionSnapshot
import com.example.ui.theme.AyraCyanHighlight
import com.example.ui.theme.AyraError
import com.example.ui.theme.AyraMetallicPurple
import com.example.ui.theme.AyraSapphireBlue
import com.example.ui.theme.AyraSuccess
import com.example.ui.theme.AyraWarning
import com.example.voice.LipSyncFrame
import com.example.voice.Viseme
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

// Calibrated UV landmarks on cropped 480x480 R.drawable.ayra_reference_portrait
private const val REF_LEFT_EYE_U = 0.4713f
private const val REF_LEFT_EYE_V = 0.3232f
private const val REF_RIGHT_EYE_U = 0.6307f
private const val REF_RIGHT_EYE_V = 0.3392f
private const val REF_MOUTH_U = 0.5175f
private const val REF_MOUTH_V = 0.4835f
private const val REF_HEAD_AXIS_DEG = 5.7f

/**
 * Permanent AYRA AI Hero Avatar built directly from the user's exact reference girl portrait
 * (`R.drawable.ayra_reference_portrait`), enhanced with:
 * - Natural timed eye-blinking & attentive Listening eyelids matched to her skin tone
 * - Sample-accurate real-time Bengali & English viseme Lip Sync (mouth cavity, teeth, coral lips)
 *   that returns seamlessly to her untouched smiling resting photo portrait when idle
 * - Subtle idle breathing & speaking head motion
 * - Dual purple/cyan glowing orbital rings + reactive equalizers across all 11 operational states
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
    val portraitBitmap = ImageBitmap.imageResource(id = R.drawable.ayra_reference_portrait)
    val phase = snapshot.phase
    val isStaticPhase = phase == AssistantPhase.SHUTDOWN ||
        phase == AssistantPhase.SILENT ||
        phase == AssistantPhase.PAUSED

    // Natural timed eye-blinking cycle (every ~3.0-4.4s)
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
        phase == AssistantPhase.LISTENING -> 0.86f
        phase == AssistantPhase.PAUSED -> 0.50f
        else -> 1.0f
    }
    val eyeOpenness by animateFloatAsState(
        targetValue = eyeOpenTarget,
        animationSpec = tween(durationMillis = if (isBlinking) 80 else 210),
        label = "avatar_eye_open"
    )

    // Smooth real-time Lip Sync interpolation from PCM/Viseme frames (cleanly resets to 0 when idle)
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

    // Ambient breathing, orbital rotation & gentle natural head motion
    val transition = rememberInfiniteTransition(label = "ayra_reference_anim")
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
                    AssistantPhase.SPEAKING -> 3600
                    AssistantPhase.THINKING,
                    AssistantPhase.TRANSCRIBING,
                    AssistantPhase.EXECUTING -> 2100
                    AssistantPhase.WAITING -> 4500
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
        phase == AssistantPhase.PAUSED -> AyraWarning
        phase == AssistantPhase.SILENT -> Color(0xFF64748B)
        !isOnline && phase == AssistantPhase.IDLE -> Color(0xFF64748B)
        phase == AssistantPhase.LISTENING -> AyraCyanHighlight
        phase == AssistantPhase.TRANSCRIBING -> Color(0xFF38BDF8)
        phase == AssistantPhase.SPEAKING -> Color(0xFFD946EF)
        phase == AssistantPhase.EXECUTING -> AyraCyanHighlight
        phase == AssistantPhase.WAITING -> AyraWarning
        phase == AssistantPhase.INTERRUPTED -> AyraWarning
        phase == AssistantPhase.RECOVERING -> AyraCyanHighlight
        phase == AssistantPhase.THINKING -> AyraMetallicPurple
        else -> AyraMetallicPurple
    }
    val secondaryRingColor = when (phase) {
        AssistantPhase.ERROR -> Color(0xFFFB7185)
        AssistantPhase.SUCCESS -> AyraCyanHighlight
        AssistantPhase.LISTENING -> AyraSapphireBlue
        AssistantPhase.TRANSCRIBING -> AyraMetallicPurple
        AssistantPhase.SPEAKING -> AyraCyanHighlight
        AssistantPhase.RECOVERING -> AyraSapphireBlue
        AssistantPhase.WAITING, AssistantPhase.PAUSED, AssistantPhase.INTERRUPTED -> Color(0xFFFBBF24)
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

            val breathOffsetY = (breath - 0.5f) * h * 0.012f
            val headBobY = when (phase) {
                AssistantPhase.SPEAKING -> -smoothSpeakEnergy * h * 0.012f
                AssistantPhase.LISTENING -> smoothMicLevel * h * 0.007f
                else -> 0f
            }
            val headTiltDeg = when (phase) {
                AssistantPhase.SPEAKING -> sin(orbitAngle * 0.055f) * (0.9f + smoothSpeakEnergy * 1.6f)
                AssistantPhase.LISTENING -> 1.4f * (breath - 0.5f)
                AssistantPhase.THINKING, AssistantPhase.TRANSCRIBING -> -2.0f
                else -> 0.8f * (breath - 0.5f)
            }

            // 1. Deep outer cosmic halo glow behind portrait
            if (!isLowRam || phase != AssistantPhase.IDLE) {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            primaryRingColor.copy(alpha = if (phase == AssistantPhase.SHUTDOWN) 0.10f else 0.36f),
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

            // 2. Back Orbital Ring & Equalizers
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

            // 3. Exact Cropped Reference Girl Portrait + Facial Animation Layer
            val portraitDiameter = r * 2.04f
            val portraitLeft = cx - portraitDiameter / 2f
            val portraitTop = cy - portraitDiameter / 2f
            val portraitRadius = portraitDiameter * 0.485f
            val clipCircle = Path().apply {
                addOval(
                    Rect(
                        left = cx - portraitRadius,
                        top = cy - portraitRadius,
                        right = cx + portraitRadius,
                        bottom = cy + portraitRadius
                    )
                )
            }

            clipPath(clipCircle) {
                withTransform({
                    rotate(degrees = headTiltDeg, pivot = Offset(cx, cy - r * 0.10f))
                    translate(top = headBobY + breathOffsetY * 0.65f)
                }) {
                    drawImage(
                        image = portraitBitmap,
                        dstOffset = IntOffset(portraitLeft.roundToInt(), portraitTop.roundToInt()),
                        dstSize = IntSize(portraitDiameter.roundToInt(), portraitDiameter.roundToInt()),
                        alpha = when (phase) {
                            AssistantPhase.SHUTDOWN -> 0.42f
                            AssistantPhase.SLEEPING -> 0.68f
                            AssistantPhase.PAUSED -> 0.78f
                            else -> 1.0f
                        }
                    )

                    // Natural timed blinking / lowered sleeping eyelids (zero overlay when eyes open)
                    if (eyeOpenness < 0.96f) {
                        val lidCloseFraction = (1f - eyeOpenness).coerceIn(0f, 1f)
                        drawReferenceEyelidOverlay(
                            eyeCenter = Offset(
                                x = portraitLeft + portraitDiameter * REF_LEFT_EYE_U,
                                y = portraitTop + portraitDiameter * REF_LEFT_EYE_V
                            ),
                            eyeHalfWidth = portraitDiameter * 0.044f,
                            eyeHalfHeight = portraitDiameter * 0.025f,
                            closeFraction = lidCloseFraction,
                            tiltDeg = REF_HEAD_AXIS_DEG
                        )
                        drawReferenceEyelidOverlay(
                            eyeCenter = Offset(
                                x = portraitLeft + portraitDiameter * REF_RIGHT_EYE_U,
                                y = portraitTop + portraitDiameter * REF_RIGHT_EYE_V
                            ),
                            eyeHalfWidth = portraitDiameter * 0.041f,
                            eyeHalfHeight = portraitDiameter * 0.024f,
                            closeFraction = lidCloseFraction,
                            tiltDeg = REF_HEAD_AXIS_DEG
                        )
                    }

                    // Real-time Viseme Lip Sync overlay calibrated to her exact lips (returns to untouched photo in Idle)
                    if (phase == AssistantPhase.SPEAKING && jawOpen > 0.03f) {
                        drawReferenceLipSyncOverlay(
                            mouthCenter = Offset(
                                x = portraitLeft + portraitDiameter * REF_MOUTH_U,
                                y = portraitTop + portraitDiameter * REF_MOUTH_V
                            ),
                            maxHalfWidth = portraitDiameter * 0.060f,
                            maxOpenHeight = portraitDiameter * 0.056f,
                            jawOpen = jawOpen,
                            mouthWidth = mouthWidth,
                            lipPucker = lipPucker,
                            smile = mouthSmile,
                            viseme = targetLip.viseme,
                            tiltDeg = REF_HEAD_AXIS_DEG
                        )
                    }
                }
            }

            // 4. Foreground Dual Neon Ring, Orbital Arc & State Indicators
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

private fun DrawScope.drawReferenceEyelidOverlay(
    eyeCenter: Offset,
    eyeHalfWidth: Float,
    eyeHalfHeight: Float,
    closeFraction: Float,
    tiltDeg: Float
) {
    if (closeFraction <= 0.02f) return
    val lidAlpha = (0.35f + closeFraction * 0.65f).coerceIn(0f, 1f)
    rotate(degrees = tiltDeg, pivot = eyeCenter) {
        val topY = eyeCenter.y - eyeHalfHeight * 1.15f
        val lidDropY = topY + (eyeHalfHeight * 2.15f) * closeFraction
        val lidPath = Path().apply {
            moveTo(eyeCenter.x - eyeHalfWidth * 1.08f, eyeCenter.y - eyeHalfHeight * 0.1f)
            quadraticTo(
                eyeCenter.x,
                topY - eyeHalfHeight * 0.55f,
                eyeCenter.x + eyeHalfWidth * 1.08f,
                eyeCenter.y - eyeHalfHeight * 0.1f
            )
            quadraticTo(
                eyeCenter.x,
                lidDropY,
                eyeCenter.x - eyeHalfWidth * 1.08f,
                eyeCenter.y - eyeHalfHeight * 0.1f
            )
            close()
        }
        drawPath(
            path = lidPath,
            brush = Brush.verticalGradient(
                colors = listOf(
                    Color(0xFFD5A29B).copy(alpha = lidAlpha),
                    Color(0xFFEAC2BC).copy(alpha = lidAlpha)
                ),
                startY = topY,
                endY = lidDropY + 2f
            )
        )
        // Soft natural lash crease at bottom of closing eyelid
        val lashPath = Path().apply {
            moveTo(eyeCenter.x - eyeHalfWidth * 1.02f, eyeCenter.y - eyeHalfHeight * 0.05f)
            quadraticTo(
                eyeCenter.x,
                lidDropY + if (closeFraction > 0.7f) eyeHalfHeight * 0.15f else 0f,
                eyeCenter.x + eyeHalfWidth * 1.02f,
                eyeCenter.y - eyeHalfHeight * 0.05f
            )
        }
        drawPath(
            path = lashPath,
            color = Color(0xFF201015).copy(alpha = (closeFraction * 0.92f).coerceIn(0f, 0.92f)),
            style = Stroke(width = 1.9.dp.toPx(), cap = StrokeCap.Round)
        )
    }
}

private fun DrawScope.drawReferenceLipSyncOverlay(
    mouthCenter: Offset,
    maxHalfWidth: Float,
    maxOpenHeight: Float,
    jawOpen: Float,
    mouthWidth: Float,
    lipPucker: Float,
    smile: Float,
    viseme: Viseme,
    tiltDeg: Float
) {
    val activeAlpha = ((jawOpen - 0.02f) / 0.14f).coerceIn(0f, 1f)
    if (activeAlpha <= 0.01f) return

    val halfW = (maxHalfWidth * (0.72f + mouthWidth * 0.36f) * (1f - lipPucker * 0.28f))
        .coerceAtLeast(maxHalfWidth * 0.45f)
    val openH = (maxOpenHeight * jawOpen).coerceAtLeast(1.dp.toPx())

    rotate(degrees = tiltDeg, pivot = mouthCenter) {
        // Soft skin-tone blend beneath the lower lip so open jaw looks natural over the resting portrait
        val maskPadX = halfW * 1.24f
        val maskTopY = mouthCenter.y - maxOpenHeight * 0.26f
        val maskBottomY = mouthCenter.y + openH * 1.15f + maxOpenHeight * 0.28f
        drawOval(
            brush = Brush.radialGradient(
                colors = listOf(
                    Color(0xFFE7B9B4).copy(alpha = activeAlpha * 0.94f),
                    Color(0xFFEBC2BC).copy(alpha = activeAlpha * 0.72f),
                    Color.Transparent
                ),
                center = Offset(mouthCenter.x, (maskTopY + maskBottomY) / 2f),
                radius = maxOf(maskPadX, (maskBottomY - maskTopY) * 0.75f)
            ),
            topLeft = Offset(mouthCenter.x - maskPadX, maskTopY),
            size = Size(maskPadX * 2f, maskBottomY - maskTopY)
        )

        if (viseme == Viseme.MBP_CLOSED) {
            val pressCurve = halfW * 0.14f * smile
            val closedPath = Path().apply {
                moveTo(mouthCenter.x - halfW, mouthCenter.y)
                quadraticTo(mouthCenter.x, mouthCenter.y + pressCurve, mouthCenter.x + halfW, mouthCenter.y)
            }
            drawPath(
                path = closedPath,
                color = Color(0xFFB5444F).copy(alpha = activeAlpha),
                style = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round)
            )
            return@rotate
        }

        val upperLipLift = openH * 0.24f
        val lowerLipDrop = openH * 0.78f
        val topInnerY = mouthCenter.y - upperLipLift
        val bottomInnerY = mouthCenter.y + lowerLipDrop
        val outerUpperBowY = topInnerY - maxOpenHeight * 0.24f
        val outerLowerFullY = bottomInnerY + maxOpenHeight * 0.34f

        val cavityPath = Path().apply {
            moveTo(mouthCenter.x - halfW, mouthCenter.y)
            cubicTo(
                mouthCenter.x - halfW * 0.45f, topInnerY,
                mouthCenter.x + halfW * 0.45f, topInnerY,
                mouthCenter.x + halfW, mouthCenter.y
            )
            cubicTo(
                mouthCenter.x + halfW * 0.52f, bottomInnerY,
                mouthCenter.x - halfW * 0.52f, bottomInnerY,
                mouthCenter.x - halfW, mouthCenter.y
            )
            close()
        }

        // Oral interior
        drawPath(
            path = cavityPath,
            color = Color(0xFF330C15).copy(alpha = activeAlpha)
        )

        // Subtle warm tongue hint on wider open vowels (AA / CONSONANT_OPEN)
        if (jawOpen > 0.28f) {
            drawOval(
                color = Color(0xFFB8485A).copy(alpha = activeAlpha * 0.85f),
                topLeft = Offset(mouthCenter.x - halfW * 0.46f, mouthCenter.y + openH * 0.22f),
                size = Size(halfW * 0.92f, openH * 0.42f)
            )
        }

        // Crisp subtle upper teeth highlight (natural on EE_IH, AE_AA, FV_DENTAL)
        if (jawOpen > 0.14f && viseme != Viseme.OO_UH) {
            val teethPath = Path().apply {
                moveTo(mouthCenter.x - halfW * 0.68f, mouthCenter.y - openH * 0.04f)
                quadraticTo(mouthCenter.x, topInnerY + openH * 0.08f, mouthCenter.x + halfW * 0.68f, mouthCenter.y - openH * 0.04f)
                lineTo(mouthCenter.x + halfW * 0.54f, mouthCenter.y + openH * 0.12f)
                quadraticTo(mouthCenter.x, mouthCenter.y + openH * 0.15f, mouthCenter.x - halfW * 0.54f, mouthCenter.y + openH * 0.12f)
                close()
            }
            drawPath(path = teethPath, color = Color(0xFFFDF5F5).copy(alpha = activeAlpha * 0.92f))
        }

        // Realistic upper lip matched to reference rose-coral tone
        val upperLipPath = Path().apply {
            moveTo(mouthCenter.x - halfW * 1.03f, mouthCenter.y)
            cubicTo(
                mouthCenter.x - halfW * 0.45f, outerUpperBowY,
                mouthCenter.x + halfW * 0.45f, outerUpperBowY,
                mouthCenter.x + halfW * 1.03f, mouthCenter.y
            )
            cubicTo(
                mouthCenter.x + halfW * 0.45f, topInnerY,
                mouthCenter.x - halfW * 0.45f, topInnerY,
                mouthCenter.x - halfW * 1.03f, mouthCenter.y
            )
            close()
        }
        drawPath(
            path = upperLipPath,
            color = Color(0xFFC9515B).copy(alpha = activeAlpha)
        )

        // Realistic lower lip + soft highlight
        val lowerLipPath = Path().apply {
            moveTo(mouthCenter.x - halfW * 1.02f, mouthCenter.y)
            cubicTo(
                mouthCenter.x - halfW * 0.52f, bottomInnerY,
                mouthCenter.x + halfW * 0.52f, bottomInnerY,
                mouthCenter.x + halfW * 1.02f, mouthCenter.y
            )
            cubicTo(
                mouthCenter.x + halfW * 0.58f, outerLowerFullY,
                mouthCenter.x - halfW * 0.58f, outerLowerFullY,
                mouthCenter.x - halfW * 1.02f, mouthCenter.y
            )
            close()
        }
        drawPath(
            path = lowerLipPath,
            brush = Brush.verticalGradient(
                colors = listOf(
                    Color(0xFFDD646B).copy(alpha = activeAlpha),
                    Color(0xFFEF8286).copy(alpha = activeAlpha)
                ),
                startY = bottomInnerY,
                endY = outerLowerFullY
            )
        )
        drawLine(
            color = Color(0x55FFFFFF).copy(alpha = activeAlpha * 0.55f),
            start = Offset(mouthCenter.x - halfW * 0.36f, (bottomInnerY + outerLowerFullY) * 0.5f),
            end = Offset(mouthCenter.x + halfW * 0.36f, (bottomInnerY + outerLowerFullY) * 0.5f),
            strokeWidth = 1.2.dp.toPx(),
            cap = StrokeCap.Round
        )

        // Lip contour definition
        drawPath(
            path = cavityPath,
            color = Color(0xFF9E343F).copy(alpha = activeAlpha * 0.72f),
            style = Stroke(width = 1.1.dp.toPx(), join = StrokeJoin.Round)
        )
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
    // Base glowing framing ring matching the reference neon gradient
    drawCircle(
        brush = Brush.sweepGradient(
            colors = listOf(
                primaryColor.copy(alpha = 0.65f),
                secondaryColor.copy(alpha = 0.92f),
                primaryColor.copy(alpha = 0.65f)
            ),
            center = Offset(cx, cy)
        ),
        radius = r * 1.01f,
        center = Offset(cx, cy),
        style = Stroke(width = (2.8f + speakEnergy * 1.2f).dp.toPx())
    )

    if (phase == AssistantPhase.LISTENING) {
        val pulseR1 = r * (0.98f + micLevel * 0.08f)
        val pulseR2 = r * (1.09f + micLevel * 0.12f)
        drawArc(
            color = AyraCyanHighlight.copy(alpha = 0.76f),
            startAngle = 202f,
            sweepAngle = 136f,
            useCenter = false,
            topLeft = Offset(cx - pulseR1, cy - r * 0.06f - pulseR1),
            size = Size(pulseR1 * 2f, pulseR1 * 2f),
            style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round)
        )
        drawArc(
            color = AyraSapphireBlue.copy(alpha = 0.48f),
            startAngle = 210f,
            sweepAngle = 120f,
            useCenter = false,
            topLeft = Offset(cx - pulseR2, cy - r * 0.06f - pulseR2),
            size = Size(pulseR2 * 2f, pulseR2 * 2f),
            style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round)
        )

        if (!isLowRam) {
            val sideOffsets = listOf(-0.22f, -0.11f, 0f, 0.11f, 0.22f)
            for (side in listOf(-1f, 1f)) {
                sideOffsets.forEachIndexed { idx, xShiftFrac ->
                    val centerFactor = 1f - abs(idx - 2) * 0.26f
                    val barH = r * (0.08f + micLevel * 0.18f) * centerFactor
                    val bx = cx + side * (r * 0.92f + xShiftFrac * r * 0.42f)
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
        rotate(degrees = -12f + sin(orbitAngle * 0.04f) * 3f, pivot = Offset(cx, cy + r * 0.10f)) {
            val rx = r * (1.13f + speakEnergy * 0.07f)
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
    val tilt = when (phase) {
        AssistantPhase.SPEAKING -> 10f
        AssistantPhase.LISTENING -> 4f
        else -> 8f
    }
    rotate(degrees = tilt, pivot = Offset(cx, cy + r * 0.42f)) {
        val rx = r * (1.11f + if (phase == AssistantPhase.SPEAKING) speakEnergy * 0.06f else micLevel * 0.05f)
        val ry = r * 0.27f
        drawArc(
            brush = Brush.horizontalGradient(
                colors = listOf(
                    primaryColor.copy(alpha = 0.92f),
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

    if (phase == AssistantPhase.THINKING ||
        phase == AssistantPhase.TRANSCRIBING ||
        phase == AssistantPhase.EXECUTING ||
        phase == AssistantPhase.WAITING
    ) {
        val ringR = r * 1.07f
        drawArc(
            color = secondaryColor,
            startAngle = orbitAngle,
            sweepAngle = if (phase == AssistantPhase.WAITING) 55f else 95f,
            useCenter = false,
            topLeft = Offset(cx - ringR, cy - ringR),
            size = Size(ringR * 2f, ringR * 2f),
            style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
        )
    } else if (!isLowRam && phase != AssistantPhase.SHUTDOWN && phase != AssistantPhase.PAUSED) {
        val rad = Math.toRadians(orbitAngle.toDouble())
        val px = cx + (r * 1.01f * cos(rad)).toFloat()
        val py = cy + (r * 1.01f * sin(rad)).toFloat()
        drawCircle(
            color = Color.White.copy(alpha = 0.88f),
            radius = 2.6.dp.toPx(),
            center = Offset(px, py)
        )
    }
}
