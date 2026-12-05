package com.example.ui.components

import android.app.ActivityManager
import android.content.Context
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.data.repository.LowEndModeOption
import com.example.ui.theme.AyraCyanHighlight
import com.example.ui.theme.AyraDeepBlack
import com.example.ui.theme.AyraGlassBorder
import com.example.ui.theme.AyraGlassSurface
import com.example.ui.theme.AyraMetallicPurple
import com.example.ui.theme.AyraMidnightNavy
import com.example.ui.theme.AyraSapphireBlue
import com.example.ui.theme.AyraVioletDeep
import kotlin.math.cos
import kotlin.math.sin

fun isLowMemoryDevice(
    context: Context,
    modeOption: LowEndModeOption = LowEndModeOption.AUTO
): Boolean {
    return when (modeOption) {
        LowEndModeOption.FORCE_LOW -> true
        LowEndModeOption.STANDARD -> false
        LowEndModeOption.AUTO -> {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return false
            if (am.isLowRamDevice) return true
            val memInfo = ActivityManager.MemoryInfo()
            am.getMemoryInfo(memInfo)
            val totalMb = memInfo.totalMem / (1024L * 1024L)
            totalMb in 1L..2560L
        }
    }
}

@Composable
fun rememberIsLowMemoryDevice(lowEndModeOption: LowEndModeOption = LowEndModeOption.AUTO): Boolean {
    val context = LocalContext.current
    return remember(context, lowEndModeOption) { isLowMemoryDevice(context, lowEndModeOption) }
}

private data class StarParticle(
    val xFrac: Float,
    val yFrac: Float,
    val radiusDp: Float,
    val phaseOffset: Float,
    val isCyan: Boolean
)

private val ambientParticles = listOf(
    StarParticle(0.14f, 0.16f, 1.5f, 0.2f, true),
    StarParticle(0.84f, 0.14f, 1.8f, 1.4f, false),
    StarParticle(0.24f, 0.34f, 1.2f, 2.6f, false),
    StarParticle(0.76f, 0.30f, 1.6f, 3.7f, true),
    StarParticle(0.11f, 0.56f, 1.4f, 0.9f, true),
    StarParticle(0.89f, 0.52f, 1.7f, 2.1f, false),
    StarParticle(0.20f, 0.78f, 1.5f, 4.4f, false),
    StarParticle(0.82f, 0.76f, 1.4f, 5.1f, true),
    StarParticle(0.50f, 0.12f, 1.3f, 3.0f, true),
    StarParticle(0.45f, 0.86f, 1.5f, 1.9f, false)
)

@Composable
fun AyraMidnightBackdrop(
    modifier: Modifier = Modifier,
    lowEndModeOption: LowEndModeOption = LowEndModeOption.AUTO,
    content: @Composable BoxScope.() -> Unit
) {
    val isLowRam = rememberIsLowMemoryDevice(lowEndModeOption)
    val ambientDrift = if (!isLowRam) {
        val transition = rememberInfiniteTransition(label = "ayra_backdrop")
        val value by transition.animateFloat(
            initialValue = 0f,
            targetValue = (2f * Math.PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 12000, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "backdrop_drift"
        )
        value
    } else {
        0f
    }

    Box(
        modifier = modifier
            .background(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        AyraDeepBlack,
                        AyraMidnightNavy,
                        AyraDeepBlack
                    )
                )
            )
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val w = size.width
            val h = size.height
            val dx = if (isLowRam) 0f else cos(ambientDrift) * w * 0.06f
            val dy = if (isLowRam) 0f else sin(ambientDrift) * h * 0.04f

            // Primary purple-violet upper aura
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        AyraVioletDeep.copy(alpha = 0.28f),
                        AyraMetallicPurple.copy(alpha = 0.12f),
                        Color.Transparent
                    ),
                    center = Offset(w * 0.48f + dx, h * 0.28f + dy),
                    radius = maxOf(w, h) * 0.52f
                ),
                radius = maxOf(w, h) * 0.52f,
                center = Offset(w * 0.48f + dx, h * 0.28f + dy)
            )

            // Secondary electric-blue / cyan lower ambient aura
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        AyraSapphireBlue.copy(alpha = 0.16f),
                        AyraCyanHighlight.copy(alpha = 0.06f),
                        Color.Transparent
                    ),
                    center = Offset(w * 0.54f - dx, h * 0.66f - dy),
                    radius = maxOf(w, h) * 0.45f
                ),
                radius = maxOf(w, h) * 0.45f,
                center = Offset(w * 0.54f - dx, h * 0.66f - dy)
            )

            // Subtle drifting cosmic particles (trimmed on low-RAM Android 11 devices)
            val count = if (isLowRam) 4 else ambientParticles.size
            for (i in 0 until count) {
                val p = ambientParticles[i]
                val alphaPulse = if (isLowRam) {
                    0.26f
                } else {
                    0.18f + 0.32f * (0.5f + 0.5f * sin(ambientDrift + p.phaseOffset))
                }
                val yShift = if (isLowRam) 0f else sin(ambientDrift * 0.5f + p.phaseOffset) * 8.dp.toPx()
                drawCircle(
                    color = (if (p.isCyan) AyraCyanHighlight else AyraMetallicPurple).copy(alpha = alphaPulse),
                    radius = p.radiusDp.dp.toPx(),
                    center = Offset(w * p.xFrac, h * p.yFrac + yShift)
                )
            }
        }
        content()
    }
}

@Composable
fun AyraGlassCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 22.dp,
    borderColor: Color = AyraGlassBorder,
    containerColor: Color = AyraGlassSurface,
    content: @Composable ColumnScope.() -> Unit
) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(cornerRadius),
        colors = CardDefaults.cardColors(containerColor = containerColor),
        border = BorderStroke(1.dp, borderColor),
        content = content
    )
}

@Composable
fun ayraAccentGradientBrush(): Brush {
    return Brush.linearGradient(
        colors = listOf(
            AyraVioletDeep,
            AyraSapphireBlue,
            AyraCyanHighlight
        )
    )
}
