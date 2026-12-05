package com.example.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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
import com.example.voice.LipSyncEngine
import kotlin.math.abs
import kotlin.math.sin

/**
 * Purple-to-Cyan glowing responsive audio waveform matching Reference Image 1:
 * - Normal: gentle cosmic idle shimmer
 * - Listening: electric cyan bars reacting to live microphone RMS
 * - Speaking: multi-band bars driven directly by Cartesia PCM / TTS LipSyncFrame spectrum
 */
@Composable
fun AyraAudioWaveform(
    snapshot: AssistantSessionSnapshot,
    lowEndModeOption: LowEndModeOption = LowEndModeOption.AUTO,
    height: Dp = 44.dp,
    modifier: Modifier = Modifier
) {
    val isLowRam = rememberIsLowMemoryDevice(lowEndModeOption)
    val phase = snapshot.phase
    val isStatic = phase == AssistantPhase.SHUTDOWN || phase == AssistantPhase.SILENT

    val transition = rememberInfiniteTransition(label = "ayra_waveform")
    val rawShimmer by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1900, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "wave_shimmer"
    )
    val shimmer = if (isStatic || (isLowRam && phase == AssistantPhase.IDLE)) 0.25f else rawShimmer

    val targetBars: List<Float> = when (phase) {
        AssistantPhase.SPEAKING -> snapshot.lipSyncFrame.spectrumBars
        AssistantPhase.LISTENING -> LipSyncEngine.buildListeningWaveformBars(snapshot.micRmsNormalized, shimmer)
        AssistantPhase.THINKING, AssistantPhase.EXECUTING -> {
            List(LipSyncEngine.WAVEFORM_BAR_COUNT) { idx ->
                val center = 1f - abs(idx - (LipSyncEngine.WAVEFORM_BAR_COUNT - 1) / 2f) / (LipSyncEngine.WAVEFORM_BAR_COUNT / 2f)
                val wave = 0.5f + 0.5f * sin((shimmer * 6.283f + idx * 0.55f).toDouble()).toFloat()
                (0.14f + 0.44f * center * wave).coerceIn(0.10f, 0.72f)
            }
        }
        AssistantPhase.SHUTDOWN, AssistantPhase.SILENT, AssistantPhase.SLEEPING -> {
            List(LipSyncEngine.WAVEFORM_BAR_COUNT) { 0.08f }
        }
        else -> {
            List(LipSyncEngine.WAVEFORM_BAR_COUNT) { idx ->
                val center = 1f - abs(idx - (LipSyncEngine.WAVEFORM_BAR_COUNT - 1) / 2f) / (LipSyncEngine.WAVEFORM_BAR_COUNT / 2f)
                val wave = 0.5f + 0.5f * sin((shimmer * 6.283f + idx * 0.45f).toDouble()).toFloat()
                (0.10f + 0.24f * center * (0.4f + 0.6f * wave)).coerceIn(0.08f, 0.44f)
            }
        }
    }

    val smoothLevelBoost by animateFloatAsState(
        targetValue = when (phase) {
            AssistantPhase.SPEAKING -> snapshot.speakingEnergy
            AssistantPhase.LISTENING -> snapshot.micRmsNormalized
            else -> 0.25f
        },
        animationSpec = tween(durationMillis = 70),
        label = "wave_boost"
    )

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .semantics { contentDescription = "অডিও ওয়েভফর্ম" }
    ) {
        val barCount = LipSyncEngine.WAVEFORM_BAR_COUNT
        val maxW = size.width * 0.86f
        val startX = (size.width - maxW) / 2f
        val slotW = maxW / barCount
        val barW = (slotW * 0.46f).coerceIn(2.4.dp.toPx(), 6.dp.toPx())
        val midY = size.height / 2f
        val maxBarHalfH = size.height * 0.44f

        val barBrush = when (phase) {
            AssistantPhase.LISTENING -> Brush.horizontalGradient(
                colors = listOf(
                    AyraSapphireBlue,
                    AyraCyanHighlight,
                    Color.White.copy(alpha = 0.92f),
                    AyraCyanHighlight,
                    AyraSapphireBlue
                )
            )
            AssistantPhase.ERROR -> Brush.horizontalGradient(listOf(AyraError, Color(0xFFFB7185), AyraError))
            AssistantPhase.SUCCESS -> Brush.horizontalGradient(listOf(AyraSuccess, AyraCyanHighlight, AyraSuccess))
            AssistantPhase.SHUTDOWN, AssistantPhase.SILENT -> Brush.horizontalGradient(
                listOf(Color(0xFF334155), Color(0xFF475569), Color(0xFF334155))
            )
            else -> Brush.horizontalGradient(
                colors = listOf(
                    Color(0xFFC026D3),
                    AyraMetallicPurple,
                    AyraCyanHighlight,
                    AyraSapphireBlue,
                    Color(0xFFC026D3)
                )
            )
        }

        // Faint horizontal neon baseline matching Image 1
        drawLine(
            brush = barBrush,
            start = Offset(startX * 0.6f, midY),
            end = Offset(size.width - startX * 0.6f, midY),
            strokeWidth = 1.dp.toPx(),
            alpha = 0.35f
        )

        for (i in 0 until barCount) {
            val amp = targetBars.getOrElse(i) { 0.1f }
            val centerScale = 1f - abs(i - (barCount - 1) / 2f) / (barCount / 2f)
            val blendedAmp = (amp * 0.82f + smoothLevelBoost * centerScale * 0.18f).coerceIn(0.08f, 1f)
            val halfH = (maxBarHalfH * blendedAmp).coerceAtLeast(2.dp.toPx())
            val bx = startX + i * slotW + (slotW - barW) / 2f
            drawRoundRect(
                brush = barBrush,
                topLeft = Offset(bx, midY - halfH),
                size = Size(barW, halfH * 2f),
                cornerRadius = CornerRadius(barW / 2f, barW / 2f)
            )
        }
    }
}
