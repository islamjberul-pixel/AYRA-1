package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.repository.LowEndModeOption
import com.example.ui.components.rememberIsLowMemoryDevice
import com.example.ui.theme.AyraCyanHighlight
import com.example.ui.theme.AyraDeepBlack
import com.example.ui.theme.AyraMetallicPurple
import com.example.ui.theme.AyraMidnightNavy
import com.example.ui.theme.AyraSapphireBlue
import com.example.ui.theme.AyraTextSecondary
import com.example.ui.theme.AyraVioletDeep
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.sin

/**
 * Lightweight, GPU-friendly Animated Splash Screen displayed immediately at launch:
 * - Zero black screen flash (matches dark navy windowBackground #050814)
 * - Uses Official AYRA AI Logo (Image 2: R.drawable.ayra_official_logo)
 * - Rotating purple & electric-blue neon energy rings + synced wave bars
 * - Smooth fade-in of "AYRA AI" + "Your Personal AI Assistant"
 * - Runs concurrently without blocking initialization, auto-fades out smoothly
 */
@Composable
fun AyraSplashOverlay(
    visible: Boolean,
    lowEndModeOption: LowEndModeOption = LowEndModeOption.AUTO,
    onFinished: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isLowRam = rememberIsLowMemoryDevice(lowEndModeOption)
    var revealContent by remember { mutableStateOf(false) }

    LaunchedEffect(visible) {
        if (!visible) return@LaunchedEffect
        revealContent = true
        val holdMs = if (isLowRam) 850L else 1250L
        delay(holdMs)
        onFinished()
    }

    val logoAlpha by animateFloatAsState(
        targetValue = if (revealContent) 1f else 0.35f,
        animationSpec = tween(durationMillis = 420, easing = FastOutSlowInEasing),
        label = "splash_logo_alpha"
    )
    val logoScale by animateFloatAsState(
        targetValue = if (revealContent) 1f else 0.90f,
        animationSpec = tween(durationMillis = 480, easing = FastOutSlowInEasing),
        label = "splash_logo_scale"
    )
    val textAlpha by animateFloatAsState(
        targetValue = if (revealContent) 1f else 0f,
        animationSpec = tween(durationMillis = 520, delayMillis = 120),
        label = "splash_text_alpha"
    )

    val transition = rememberInfiniteTransition(label = "ayra_splash_rings")
    val ringRotation by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "splash_ring_rot"
    )
    val wavePhase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1100, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "splash_wave"
    )

    AnimatedVisibility(
        visible = visible,
        exit = fadeOut(animationSpec = tween(durationMillis = 320)),
        modifier = modifier
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(AyraDeepBlack, AyraMidnightNavy, AyraDeepBlack)
                    )
                )
                .testTag("ayra_splash_screen"),
            contentAlignment = Alignment.Center
        ) {
            // Soft ambient cosmic aura
            Canvas(modifier = Modifier.fillMaxSize()) {
                val center = Offset(size.width / 2f, size.height * 0.44f)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            AyraVioletDeep.copy(alpha = 0.36f),
                            AyraSapphireBlue.copy(alpha = 0.14f),
                            Color.Transparent
                        ),
                        center = center,
                        radius = size.minDimension * 0.52f
                    ),
                    radius = size.minDimension * 0.52f,
                    center = center
                )
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                modifier = Modifier.padding(horizontal = 28.dp)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.size(214.dp)
                ) {
                    // Rotating Neon Energy Rings surrounding Official Image 2 Logo
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val cx = size.width / 2f
                        val cy = size.height / 2f
                        val outerR = size.minDimension * 0.46f
                        val innerR = size.minDimension * 0.41f

                        drawCircle(
                            color = AyraMetallicPurple.copy(alpha = 0.24f),
                            radius = outerR,
                            center = Offset(cx, cy),
                            style = Stroke(width = 1.6.dp.toPx())
                        )

                        drawArc(
                            brush = Brush.sweepGradient(
                                colors = listOf(Color(0xFFC026D3), AyraMetallicPurple, Color.Transparent),
                                center = Offset(cx, cy)
                            ),
                            startAngle = ringRotation,
                            sweepAngle = 160f,
                            useCenter = false,
                            topLeft = Offset(cx - outerR, cy - outerR),
                            size = Size(outerR * 2f, outerR * 2f),
                            style = Stroke(width = 3.2.dp.toPx(), cap = StrokeCap.Round)
                        )

                        if (!isLowRam) {
                            drawArc(
                                brush = Brush.sweepGradient(
                                    colors = listOf(AyraCyanHighlight, AyraSapphireBlue, Color.Transparent),
                                    center = Offset(cx, cy)
                                ),
                                startAngle = 360f - ringRotation,
                                sweepAngle = 140f,
                                useCenter = false,
                                topLeft = Offset(cx - innerR, cy - innerR),
                                size = Size(innerR * 2f, innerR * 2f),
                                style = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round)
                            )
                        }
                    }

                    // Official AYRA AI Crest Logo (IMAGE 2)
                    Image(
                        painter = painterResource(id = R.drawable.ayra_official_logo),
                        contentDescription = "AYRA AI লোগো",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(152.dp)
                            .scale(logoScale)
                            .alpha(logoAlpha)
                            .clip(RoundedCornerShape(34.dp))
                            .testTag("splash_official_logo")
                    )
                }

                Spacer(modifier = Modifier.height(18.dp))

                Text(
                    text = buildAnnotatedString {
                        withStyle(SpanStyle(color = Color.White, fontWeight = FontWeight.ExtraBold)) {
                            append("AYRA ")
                        }
                        withStyle(SpanStyle(color = AyraMetallicPurple, fontWeight = FontWeight.ExtraBold)) {
                            append("AI")
                        }
                    },
                    style = MaterialTheme.typography.headlineLarge,
                    letterSpacing = 2.sp,
                    modifier = Modifier.alpha(textAlpha)
                )

                Spacer(modifier = Modifier.height(6.dp))

                Text(
                    text = "Your Personal AI Assistant",
                    style = MaterialTheme.typography.labelLarge,
                    color = AyraTextSecondary,
                    letterSpacing = 1.4.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.alpha(textAlpha)
                )

                Spacer(modifier = Modifier.height(18.dp))

                // Compact glowing splash wave equalizer
                Canvas(
                    modifier = Modifier
                        .width(148.dp)
                        .height(26.dp)
                        .alpha(textAlpha)
                ) {
                    val count = 11
                    val slotW = size.width / count
                    val barW = slotW * 0.44f
                    val midY = size.height / 2f
                    val brush = Brush.horizontalGradient(
                        listOf(Color(0xFFC026D3), AyraMetallicPurple, AyraCyanHighlight, AyraSapphireBlue)
                    )
                    for (i in 0 until count) {
                        val centerW = 1f - abs(i - 5f) / 5.5f
                        val pulse = if (isLowRam) 0.7f else 0.4f + 0.6f * abs(sin(wavePhase * 6.283f + i * 0.65f))
                        val halfH = (size.height * 0.42f * centerW * pulse).coerceAtLeast(2.dp.toPx())
                        val bx = i * slotW + (slotW - barW) / 2f
                        drawRoundRect(
                            brush = brush,
                            topLeft = Offset(bx, midY - halfH),
                            size = Size(barW, halfH * 2f),
                            cornerRadius = CornerRadius(barW / 2f, barW / 2f)
                        )
                    }
                }
            }
        }
    }
}
