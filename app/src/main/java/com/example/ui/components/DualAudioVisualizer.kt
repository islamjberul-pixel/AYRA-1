package com.example.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.session.AssistantSessionSnapshot
import com.example.ui.theme.AyraCyanHighlight
import com.example.ui.theme.AyraGlassBorder
import com.example.ui.theme.AyraGlassSurface
import com.example.ui.theme.AyraMetallicPurple
import com.example.ui.theme.AyraSapphireBlue

/**
 * Dual-Channel Real-Time Audio Visualizer:
 * - MIC 1 ("user_mic_visualizer"): Strictly reflects User Mic input (micRmsNormalized, isUserMicActive, userMicStatusText).
 * - MIC 2 ("ai_speaker_visualizer"): Strictly reflects AI Speaker output (speakingEnergy, isAiSpeakerActive, aiSpeakerStatusText).
 * Both operate independently so full-duplex barge-in monitoring can light MIC 1 while MIC 2 is speaking without cross-contamination.
 */
@Composable
fun DualAudioVisualizer(
    snapshot: AssistantSessionSnapshot,
    modifier: Modifier = Modifier
) {
    val userLevel by animateFloatAsState(
        targetValue = if (snapshot.isUserMicActive || snapshot.isBargeInMonitoring) {
            snapshot.micRmsNormalized.coerceIn(0f, 1f)
        } else {
            0f
        },
        animationSpec = tween(durationMillis = 75),
        label = "dual_user_mic_level"
    )
    val aiLevel by animateFloatAsState(
        targetValue = if (snapshot.isAiSpeakerActive) {
            snapshot.speakingEnergy.coerceIn(0f, 1f)
        } else {
            0f
        },
        animationSpec = tween(durationMillis = 85),
        label = "dual_ai_speaker_level"
    )

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .testTag("dual_audio_panel")
    ) {
        val stacked = maxWidth < 300.dp
        if (stacked) {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                AudioChannelMeterCard(
                    title = "MIC 1 • আপনার ভয়েস",
                    statusText = snapshot.userMicStatusText,
                    active = snapshot.isUserMicActive,
                    level = userLevel,
                    accentColor = AyraCyanHighlight,
                    secondaryColor = AyraSapphireBlue,
                    icon = Icons.Filled.Mic,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("user_mic_visualizer")
                )
                AudioChannelMeterCard(
                    title = "MIC 2 • AYRA স্পিকার",
                    statusText = snapshot.aiSpeakerStatusText,
                    active = snapshot.isAiSpeakerActive,
                    level = aiLevel,
                    accentColor = Color(0xFFD946EF),
                    secondaryColor = AyraMetallicPurple,
                    icon = Icons.Filled.GraphicEq,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ai_speaker_visualizer")
                )
            }
        } else {
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                AudioChannelMeterCard(
                    title = "MIC 1 • আপনার ভয়েস",
                    statusText = snapshot.userMicStatusText,
                    active = snapshot.isUserMicActive,
                    level = userLevel,
                    accentColor = AyraCyanHighlight,
                    secondaryColor = AyraSapphireBlue,
                    icon = Icons.Filled.Mic,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("user_mic_visualizer")
                )
                AudioChannelMeterCard(
                    title = "MIC 2 • AYRA স্পিকার",
                    statusText = snapshot.aiSpeakerStatusText,
                    active = snapshot.isAiSpeakerActive,
                    level = aiLevel,
                    accentColor = Color(0xFFD946EF),
                    secondaryColor = AyraMetallicPurple,
                    icon = Icons.Filled.GraphicEq,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("ai_speaker_visualizer")
                )
            }
        }
    }
}

@Composable
private fun AudioChannelMeterCard(
    title: String,
    statusText: String,
    active: Boolean,
    level: Float,
    accentColor: Color,
    secondaryColor: Color,
    icon: ImageVector,
    modifier: Modifier = Modifier
) {
    val weights = listOf(0.42f, 0.70f, 0.92f, 1.0f, 0.85f, 0.62f, 0.38f)
    Surface(
        color = AyraGlassSurface.copy(alpha = 0.85f),
        border = BorderStroke(
            width = 1.dp,
            color = if (active) accentColor.copy(alpha = 0.72f) else AyraGlassBorder
        ),
        shape = RoundedCornerShape(16.dp),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(if (active) accentColor else Color(0xFF475569))
                )
                Icon(
                    imageVector = icon,
                    contentDescription = title,
                    tint = if (active) accentColor else Color(0xFF94A3B8),
                    modifier = Modifier.size(15.dp)
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (active) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }

            // 7-bar reactive equalizer isolated strictly to this channel's energy
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(22.dp),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                weights.forEach { w ->
                    val frac = if (active) (0.22f + level * 0.78f * w).coerceIn(0.18f, 1f) else 0.16f
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height((22f * frac).dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(
                                brush = Brush.verticalGradient(
                                    colors = if (active) {
                                        listOf(accentColor, secondaryColor)
                                    } else {
                                        listOf(Color(0xFF475569), Color(0xFF334155))
                                    }
                                )
                            )
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (active) accentColor else Color(0xFF94A3B8),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.size(4.dp))
                Text(
                    text = if (active) "${(level * 100).toInt()}%" else "0%",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (active) Color.White.copy(alpha = 0.82f) else Color(0xFF64748B)
                )
            }
        }
    }
}
