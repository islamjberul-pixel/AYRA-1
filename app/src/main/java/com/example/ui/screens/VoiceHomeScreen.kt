package com.example.ui.screens

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.action.ActionOutcome
import com.example.action.ContactMatch
import com.example.action.PendingSensitiveAction
import com.example.ai.AiProviderDiagnostics
import com.example.data.local.ChatMessageEntity
import com.example.data.local.TaskCheckpointEntity
import com.example.data.repository.AyraSettings
import com.example.data.repository.SettingsRepository
import com.example.session.AssistantPhase
import com.example.session.AssistantSessionSnapshot
import com.example.session.AssistantSessionStateHolder
import com.example.session.MissingPermissionPrompt
import com.example.ui.components.AssistantActionOverlays
import com.example.ui.components.AyraAnimatedMicHero
import com.example.ui.components.AyraAudioWaveform
import com.example.ui.components.AyraGlassCard
import com.example.ui.components.AyraMidnightBackdrop
import com.example.ui.components.DualAudioVisualizer
import com.example.ui.components.rememberIsLowMemoryDevice
import com.example.ui.theme.AyraCyanHighlight
import com.example.ui.theme.AyraError
import com.example.ui.theme.AyraGlassBorder
import com.example.ui.theme.AyraGlassSurface
import com.example.ui.theme.AyraMetallicPurple
import com.example.ui.theme.AyraSapphireBlue
import com.example.ui.theme.AyraSuccess
import com.example.ui.theme.AyraVioletDeep
import com.example.ui.theme.AyraWarning
import com.example.voice.AmbientWakeState
import com.example.voice.VoiceUiState

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VoiceHomeScreen(
    settings: AyraSettings,
    sessionSnapshot: AssistantSessionSnapshot,
    voiceState: VoiceUiState,
    latestAssistantMessage: ChatMessageEntity?,
    isOnline: Boolean,
    hasMicPermission: Boolean,
    pendingConfirmation: PendingSensitiveAction?,
    pendingDisambiguation: ActionOutcome.NeedsDisambiguation?,
    missingPermissionPrompt: MissingPermissionPrompt?,
    browserSearchUrl: String?,
    aiDiagnostics: AiProviderDiagnostics = AiProviderDiagnostics(),
    ambientWakeState: AmbientWakeState = AmbientWakeState(),
    restorableCheckpoint: TaskCheckpointEntity? = null,
    onStartVoice: () -> Unit,
    onStartPrimaryVoice: () -> Unit = onStartVoice,
    onStartBackupVoice: () -> Unit = onStartVoice,
    onStopVoice: () -> Unit,
    onInterruptSpeaking: () -> Unit,
    onEndSession: () -> Unit,
    onStopActiveTask: () -> Unit = {},
    onPauseSession: () -> Unit = {},
    onResumeFromPause: () -> Unit = {},
    onResumeCheckpoint: () -> Unit = {},
    onDismissCheckpoint: () -> Unit = {},
    onWakeUp: () -> Unit = {},
    onRefreshPermissions: () -> Unit,
    onConfirmAction: () -> Unit,
    onCancelAction: () -> Unit,
    onSelectDisambiguatedContact: (ContactMatch) -> Unit,
    onDismissDisambiguation: () -> Unit,
    onDismissPermissionPrompt: () -> Unit,
    onOpenBrowserUrl: (String) -> Unit,
    onDismissBrowserOffer: () -> Unit,
    onRequestAccessibilityPermission: () -> Unit,
    onRequestScreenCapturePermission: () -> Unit,
    onRequestOverlayPermission: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val phase = sessionSnapshot.phase
    val greetingText = SettingsRepository.buildPersonalizedGreeting(settings)
    val isLowRam = rememberIsLowMemoryDevice(settings.lowEndModeOption)

    val micPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        onRefreshPermissions()
        if (granted) onStartPrimaryVoice()
    }

    val (statusLabel, statusColor) = when (phase) {
        AssistantPhase.LISTENING -> "শুনছি" to AyraCyanHighlight
        AssistantPhase.TRANSCRIBING -> "শব্দ বুঝতেছি..." to AyraCyanHighlight
        AssistantPhase.THINKING -> "চিন্তা করছি..." to AyraMetallicPurple
        AssistantPhase.SPEAKING -> "বলছি..." to Color(0xFFD946EF)
        AssistantPhase.EXECUTING -> "কাজ চলছে..." to AyraCyanHighlight
        AssistantPhase.WAITING -> "অপেক্ষা করছি..." to AyraWarning
        AssistantPhase.PAUSED -> "বিরতিতে আছে" to AyraWarning
        AssistantPhase.USER_INTERRUPTING -> "শুনছি..." to Color(0xFFF43F5E)
        AssistantPhase.INTERRUPTED -> "থামানো হয়েছে" to AyraWarning
        AssistantPhase.RECOVERING -> "পুনরায় যুক্ত হচ্ছে..." to AyraCyanHighlight
        AssistantPhase.SUCCESS -> "সম্পন্ন হয়েছে" to AyraSuccess
        AssistantPhase.ERROR -> "সমস্যা হয়েছে" to AyraError
        AssistantPhase.SILENT -> "নীরব মোড" to Color(0xFF94A3B8)
        AssistantPhase.SLEEPING -> "স্লিপ মোড" to AyraMetallicPurple
        AssistantPhase.SHUTDOWN -> "অফলাইন / বন্ধ" to Color(0xFF64748B)
        AssistantPhase.IDLE -> if (!isOnline) {
            "অফলাইন মোড" to AyraWarning
        } else {
            "প্রস্তুত" to AyraSuccess
        }
    }

    val infiniteTransition = rememberInfiniteTransition(label = "mic_pulse")
    val rawMicPulse by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1500, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "mic_pulse_anim"
    )
    val micPulse = if (isLowRam || phase == AssistantPhase.SHUTDOWN || phase == AssistantPhase.SILENT) 0f else rawMicPulse

    AyraMidnightBackdrop(
        lowEndModeOption = settings.lowEndModeOption,
        modifier = modifier.fillMaxSize()
    ) {
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.TopCenter
        ) {
            val isCompactHeight = maxHeight < 640.dp
            val avatarSize = when {
                maxHeight < 580.dp -> 176.dp
                maxHeight < 680.dp -> 208.dp
                else -> 236.dp
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 640.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Top Brand Bar (Official AYRA AI Emblem + Stylized Title + Status Pill)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.ayra_official_logo),
                            contentDescription = "AYRA AI অফিশিয়াল লোগো",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(10.dp))
                        )
                        Column {
                            Text(
                                text = buildAnnotatedString {
                                    withStyle(SpanStyle(color = Color.White, fontWeight = FontWeight.ExtraBold)) {
                                        append("AYRA ")
                                    }
                                    withStyle(SpanStyle(color = AyraMetallicPurple, fontWeight = FontWeight.ExtraBold)) {
                                        append("AI")
                                    }
                                },
                                style = MaterialTheme.typography.headlineSmall,
                                modifier = Modifier.testTag("voice_home_brand_title")
                            )
                            Text(
                                text = "তোমার স্মার্ট ভয়েস অ্যাসিস্ট্যান্ট",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(
                            color = AyraGlassSurface,
                            border = BorderStroke(1.dp, statusColor.copy(alpha = 0.55f)),
                            shape = RoundedCornerShape(50),
                            modifier = Modifier.testTag("voice_status_pill")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(statusColor)
                                )
                                Text(
                                    text = statusLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = statusColor
                                )
                            }
                        }

                        if (sessionSnapshot.isSessionActive && phase != AssistantPhase.SHUTDOWN) {
                            IconButton(
                                onClick = onEndSession,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("end_session_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.PowerSettingsNew,
                                    contentDescription = "সেশন বন্ধ করুন",
                                    tint = AyraWarning
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))

                // Compact Status Pills (Active AI Provider + Smart Modes)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    CompactModePill(
                        label = "AI: ${aiDiagnostics.lastUsedProvider?.label ?: "API সংযুক্ত নয়"}",
                        color = AyraCyanHighlight,
                        testTag = "home_ai_provider_pill"
                    )
                    if (sessionSnapshot.isSilentMode) {
                        CompactModePill(
                            label = "নীরব মোড",
                            color = AyraWarning,
                            testTag = "home_silent_pill"
                        )
                    }
                    if (ambientWakeState.isActive) {
                        CompactModePill(
                            label = if (ambientWakeState.isAmbientMode) "অ্যাম্বিয়েন্ট" else "Hey AYRA প্রস্তুত",
                            color = AyraSuccess,
                            testTag = "home_wake_pill"
                        )
                    }
                    if (sessionSnapshot.isVoiceConversationActive) {
                        CompactModePill(
                            label = "কথোপকথন সচল",
                            color = AyraCyanHighlight,
                            testTag = "home_voice_loop_pill"
                        )
                    }
                    if (sessionSnapshot.isProactiveWatching) {
                        CompactModePill(
                            label = "প্রোঅ্যাক্টিভ",
                            color = AyraMetallicPurple,
                            testTag = "home_proactive_pill"
                        )
                    }
                }

                Spacer(modifier = Modifier.height(if (isCompactHeight) 6.dp else 10.dp))

                if (phase == AssistantPhase.IDLE || phase == AssistantPhase.SLEEPING || phase == AssistantPhase.SHUTDOWN || phase == AssistantPhase.PAUSED) {
                    Text(
                        text = greetingText,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp)
                            .testTag("voice_home_greeting")
                    )
                }

                if (restorableCheckpoint != null) {
                    Spacer(modifier = Modifier.height(8.dp))
                    AyraGlassCard(
                        cornerRadius = 16.dp,
                        borderColor = AyraWarning.copy(alpha = 0.65f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("crash_recovery_banner")
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Restore,
                                    contentDescription = null,
                                    tint = AyraWarning,
                                    modifier = Modifier.size(18.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "অসমাপ্ত কাজ পাওয়া গেছে",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = AyraWarning,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = "${restorableCheckpoint.title} • ${restorableCheckpoint.currentStepLabel.ifBlank { "${restorableCheckpoint.completedStepCount}/${restorableCheckpoint.totalSteps} ধাপ" }}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Button(
                                    onClick = onResumeCheckpoint,
                                    colors = ButtonDefaults.buttonColors(containerColor = AyraVioletDeep),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .minimumInteractiveComponentSize()
                                        .testTag("resume_checkpoint_button")
                                ) {
                                    Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("চালিয়ে যান")
                                }
                                OutlinedButton(
                                    onClick = onDismissCheckpoint,
                                    border = BorderStroke(1.dp, AyraGlassBorder),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .minimumInteractiveComponentSize()
                                        .testTag("dismiss_checkpoint_button")
                                ) {
                                    Text("বাতিল", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }

                if (!hasMicPermission) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Surface(
                        color = AyraWarning.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, AyraWarning.copy(alpha = 0.6f)),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { micPermLauncher.launch(Manifest.permission.RECORD_AUDIO) }
                            .testTag("voice_mic_permission_warning")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(Icons.Filled.MicOff, contentDescription = null, tint = AyraWarning, modifier = Modifier.size(16.dp))
                            Text(
                                text = "মাইক্রোফোন অনুমতি বন্ধ আছে — চালু করতে ট্যাপ করুন",
                                style = MaterialTheme.typography.labelMedium,
                                color = AyraWarning
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(if (isCompactHeight) 4.dp else 8.dp))

                // Central Animated AI Microphone & Acoustic Wave Hero (no human portrait)
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    AyraAnimatedMicHero(
                        snapshot = sessionSnapshot,
                        isOnline = isOnline,
                        size = avatarSize,
                        lowEndModeOption = settings.lowEndModeOption,
                        onClick = {
                            when (phase) {
                                AssistantPhase.LISTENING -> onStopVoice()
                                AssistantPhase.SPEAKING -> onStartPrimaryVoice()
                                AssistantPhase.PAUSED -> onResumeFromPause()
                                AssistantPhase.SLEEPING, AssistantPhase.SHUTDOWN -> {
                                    onWakeUp()
                                    onStartPrimaryVoice()
                                }
                                else -> onStartPrimaryVoice()
                            }
                        },
                        modifier = Modifier.testTag("hero_ayra_orb")
                    )
                }

                Spacer(modifier = Modifier.height(if (isCompactHeight) 4.dp else 8.dp))

                val livePartial = sessionSnapshot.livePartialTranscript.ifBlank {
                    (voiceState as? VoiceUiState.Listening)?.partialText.orEmpty()
                }
                val liveFinal = sessionSnapshot.liveFinalTranscript

                val liveCaptionHeadline = when {
                    phase == AssistantPhase.LISTENING && livePartial.isNotBlank() ->
                        AssistantSessionStateHolder.HEADER_LISTENING_PARTIAL
                    liveFinal.isNotBlank() && (phase == AssistantPhase.THINKING || phase == AssistantPhase.EXECUTING) ->
                        AssistantSessionStateHolder.HEADER_FINAL_COMMAND
                    phase == AssistantPhase.LISTENING -> "শুনছি"
                    phase == AssistantPhase.TRANSCRIBING -> "অডিও ট্রান্সক্রাইব হচ্ছে..."
                    phase == AssistantPhase.SPEAKING -> "AYRA বলছে..."
                    phase == AssistantPhase.THINKING -> "চিন্তা করছি..."
                    phase == AssistantPhase.EXECUTING -> "কাজ চলছে..."
                    phase == AssistantPhase.WAITING -> "আপনার উত্তরের অপেক্ষায়..."
                    phase == AssistantPhase.USER_INTERRUPTING -> "আপনার নতুন কথা শুনছি..."
                    phase == AssistantPhase.PAUSED -> "সেশন বিরতিতে"
                    else -> null
                }

                val liveBannerText = when {
                    phase == AssistantPhase.LISTENING && livePartial.isNotBlank() ->
                        "\"$livePartial\""
                    phase == AssistantPhase.LISTENING ->
                        "আপনার কথা লাইভ শুনছি..."
                    phase == AssistantPhase.USER_INTERRUPTING ->
                        sessionSnapshot.statusText.ifBlank { "আগের উত্তর থামিয়ে আপনার নতুন নির্দেশ শুনছি..." }
                    phase == AssistantPhase.TRANSCRIBING ->
                        sessionSnapshot.statusText.ifBlank { "তোমার ভয়েস বার্তা লেখা হচ্ছে..." }
                    liveFinal.isNotBlank() && (phase == AssistantPhase.THINKING || phase == AssistantPhase.EXECUTING) ->
                        "\"$liveFinal\""
                    phase == AssistantPhase.SPEAKING ->
                        sessionSnapshot.liveCaptionText.ifBlank { latestAssistantMessage?.text.orEmpty() }
                    phase == AssistantPhase.THINKING ->
                        sessionSnapshot.statusText.ifBlank { "তোমার জন্য উত্তর তৈরি করছি..." }
                    phase == AssistantPhase.EXECUTING ->
                        sessionSnapshot.statusText.ifBlank { "ফোনের কাজ সম্পন্ন করছি..." }
                    phase == AssistantPhase.WAITING ->
                        sessionSnapshot.statusText.ifBlank { "পরবর্তী নির্দেশের জন্য অপেক্ষা করছি।" }
                    phase == AssistantPhase.PAUSED ->
                        "সেশন পজ করা আছে — চালিয়ে যেতে মাইকে ট্যাপ করুন।"
                    phase == AssistantPhase.SUCCESS ->
                        sessionSnapshot.statusText.ifBlank { "কাজটি সম্পন্ন হয়েছে।" }
                    phase == AssistantPhase.SILENT ->
                        "নীরব মোড সক্রিয় — সরাসরি ডাকলে সাড়া দেব।"
                    phase == AssistantPhase.SLEEPING ->
                        "আমি স্লিপ মোডে আছি। জাগাতে \"Hey AYRA\" বলো অথবা মাইকে ট্যাপ করো।"
                    phase == AssistantPhase.SHUTDOWN ->
                        "AYRA সম্পূর্ণ বন্ধ অবস্থায় আছে। আবার চালু করতে মাইকে ট্যাপ করো।"
                    phase == AssistantPhase.ERROR ->
                        sessionSnapshot.errorText ?: "একটু সমস্যা হয়েছে, আবার চেষ্টা করো।"
                    voiceState is VoiceUiState.Unavailable -> voiceState.reason
                    voiceState is VoiceUiState.Error -> voiceState.message
                    latestAssistantMessage != null -> latestAssistantMessage.text
                    else -> "কথা বলতে নিচের Primary বা Backup মাইকে ট্যাপ করো"
                }

                AnimatedContent(
                    targetState = liveCaptionHeadline to liveBannerText,
                    transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(150)) },
                    label = "voice_caption_transition"
                ) { (headline, caption) ->
                    AyraGlassCard(
                        cornerRadius = 20.dp,
                        borderColor = when (phase) {
                            AssistantPhase.LISTENING -> AyraCyanHighlight.copy(alpha = 0.72f)
                            AssistantPhase.USER_INTERRUPTING -> Color(0xFFF43F5E).copy(alpha = 0.78f)
                            AssistantPhase.SPEAKING -> Color(0xFFD946EF).copy(alpha = 0.65f)
                            AssistantPhase.SUCCESS -> AyraSuccess.copy(alpha = 0.7f)
                            AssistantPhase.ERROR -> AyraError.copy(alpha = 0.7f)
                            else -> AyraGlassBorder
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("voice_caption_card")
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            if (headline != null) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.GraphicEq,
                                        contentDescription = null,
                                        tint = statusColor,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = headline,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = statusColor,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                            } else if (phase == AssistantPhase.SUCCESS) {
                                Icon(
                                    imageVector = Icons.Filled.CheckCircle,
                                    contentDescription = null,
                                    tint = AyraSuccess,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                            }
                            Text(
                                text = caption,
                                style = MaterialTheme.typography.bodyLarge,
                                color = if (phase == AssistantPhase.ERROR) AyraError else MaterialTheme.colorScheme.onSurface,
                                textAlign = TextAlign.Center,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                // Dual Live User Transcript Boxes (Primary User STT & Backup User STT)
                val primaryBoxText = sessionSnapshot.livePrimaryUserTranscript.ifBlank {
                    if (!sessionSnapshot.activeBackupMicSelected) livePartial.ifBlank { liveFinal } else ""
                }.ifBlank { "অপেক্ষায়..." }
                val backupBoxText = sessionSnapshot.liveBackupUserTranscript.ifBlank {
                    if (sessionSnapshot.activeBackupMicSelected) livePartial.ifBlank { liveFinal } else ""
                }.ifBlank { "অপেক্ষায়..." }

                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                    val stackedTranscripts = maxWidth < 300.dp
                    if (stackedTranscripts) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            LiveTranscriptCardBox(
                                title = "Primary • আপনার কথা",
                                transcript = primaryBoxText,
                                active = !sessionSnapshot.activeBackupMicSelected && sessionSnapshot.isUserMicActive,
                                accentColor = AyraCyanHighlight,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("primary_transcript_box")
                            )
                            LiveTranscriptCardBox(
                                title = "Backup • আপনার কথা",
                                transcript = backupBoxText,
                                active = sessionSnapshot.activeBackupMicSelected && sessionSnapshot.isUserMicActive,
                                accentColor = AyraMetallicPurple,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("backup_transcript_box")
                            )
                        }
                    } else {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            LiveTranscriptCardBox(
                                title = "Primary • আপনার কথা",
                                transcript = primaryBoxText,
                                active = !sessionSnapshot.activeBackupMicSelected && sessionSnapshot.isUserMicActive,
                                accentColor = AyraCyanHighlight,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("primary_transcript_box")
                            )
                            LiveTranscriptCardBox(
                                title = "Backup • আপনার কথা",
                                transcript = backupBoxText,
                                active = sessionSnapshot.activeBackupMicSelected && sessionSnapshot.isUserMicActive,
                                accentColor = AyraMetallicPurple,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("backup_transcript_box")
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                // Separate AI Response Card showing responding role badge + AI response text
                val aiCardBody = sessionSnapshot.aiResponseText.ifBlank {
                    latestAssistantMessage?.text.orEmpty()
                }.ifBlank { "AI উত্তর এখানে দেখাবে" }
                val roleAccent = if (sessionSnapshot.respondingAiRole == com.example.ai.RespondingAiRole.BACKUP) {
                    AyraMetallicPurple
                } else {
                    AyraCyanHighlight
                }
                AyraGlassCard(
                    cornerRadius = 16.dp,
                    borderColor = roleAccent.copy(alpha = 0.55f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ai_response_card")
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "AI উত্তর",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontWeight = FontWeight.SemiBold
                            )
                            Surface(
                                color = roleAccent.copy(alpha = 0.16f),
                                border = BorderStroke(1.dp, roleAccent.copy(alpha = 0.55f)),
                                shape = RoundedCornerShape(50)
                            ) {
                                Text(
                                    text = sessionSnapshot.respondingAiRole.badgeText,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = roleAccent,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 2.dp)
                                )
                            }
                        }
                        Text(
                            text = aiCardBody,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                if (sessionSnapshot.queuedCommandsCount > 0) {
                    Surface(
                        color = AyraMetallicPurple.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, AyraMetallicPurple.copy(alpha = 0.55f)),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("voice_queued_commands_banner")
                    ) {
                        Text(
                            text = if (sessionSnapshot.queuedCommandPreview.isNotBlank()) {
                                "অপেক্ষমাণ নির্দেশ (${sessionSnapshot.queuedCommandsCount}টি): \"${sessionSnapshot.queuedCommandPreview}\""
                            } else {
                                "অপেক্ষমাণ নির্দেশ: ${sessionSnapshot.queuedCommandsCount}টি — বর্তমান কাজ শেষ হলে চলবে"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = AyraCyanHighlight,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                }

                // Independent Dual Audio Visualizer (MIC 1 User Mic + MIC 2 AI Speaker)
                DualAudioVisualizer(
                    snapshot = sessionSnapshot
                )

                Spacer(modifier = Modifier.height(6.dp))

                // Real-Time Glowing Audio Waveform directly below Dual Mic Panel
                AyraAudioWaveform(
                    snapshot = sessionSnapshot,
                    lowEndModeOption = settings.lowEndModeOption,
                    height = if (isCompactHeight) 32.dp else 40.dp,
                    modifier = Modifier.testTag("voice_home_waveform")
                )

                // Stop Task / Wake Up Action Row (No Pause button on Home screen)
                if (sessionSnapshot.isTaskRunning || phase == AssistantPhase.SLEEPING || phase == AssistantPhase.SHUTDOWN) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (sessionSnapshot.isTaskRunning) {
                            OutlinedButton(
                                onClick = onStopActiveTask,
                                border = BorderStroke(1.dp, AyraError),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .minimumInteractiveComponentSize()
                                    .testTag("stop_active_task_button")
                            ) {
                                Icon(Icons.Filled.Stop, contentDescription = null, tint = AyraError, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("কাজ বন্ধ করুন", color = AyraError)
                            }
                        }
                        if (phase == AssistantPhase.SLEEPING || phase == AssistantPhase.SHUTDOWN) {
                            Button(
                                onClick = onWakeUp,
                                colors = ButtonDefaults.buttonColors(containerColor = AyraVioletDeep),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .minimumInteractiveComponentSize()
                                    .testTag("wake_up_ayra_button")
                            ) {
                                Icon(Icons.Filled.PowerSettingsNew, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(if (phase == AssistantPhase.SHUTDOWN) "আবার চালু করুন" else "জাগাও")
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                // Interactive Confirmation / Disambiguation / Missing Permission Cards when active
                AssistantActionOverlays(
                    pendingDisambiguation = pendingDisambiguation,
                    pendingConfirmation = pendingConfirmation,
                    missingPermissionPrompt = missingPermissionPrompt,
                    browserSearchUrl = browserSearchUrl,
                    onSelectDisambiguatedContact = onSelectDisambiguatedContact,
                    onDismissDisambiguation = onDismissDisambiguation,
                    onConfirmAction = onConfirmAction,
                    onCancelAction = onCancelAction,
                    onDismissPermissionPrompt = onDismissPermissionPrompt,
                    onOpenBrowserUrl = onOpenBrowserUrl,
                    onDismissBrowserOffer = onDismissBrowserOffer,
                    onMicPermissionGranted = onStartPrimaryVoice,
                    onRequestAccessibilityPermission = onRequestAccessibilityPermission,
                    onRequestScreenCapturePermission = onRequestScreenCapturePermission,
                    onRequestOverlayPermission = onRequestOverlayPermission
                )

                Spacer(modifier = Modifier.weight(1f, fill = true))
                Spacer(modifier = Modifier.height(8.dp))

                // Three-Part Bottom Control Row:
                // Left = Primary AI Mic | Center = Speaker Animation Only (non-clickable) | Right = Backup AI Mic
                val isListening = phase == AssistantPhase.LISTENING
                val isSpeaking = phase == AssistantPhase.SPEAKING
                val primaryListening = isListening && !sessionSnapshot.activeBackupMicSelected
                val backupListening = isListening && sessionSnapshot.activeBackupMicSelected

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    // Left: Primary AI Mic Button
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        val primaryDesc = if (primaryListening) "Primary শোনা বন্ধ করুন" else "Primary AI-তে কথা বলুন"
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .shadow(
                                    elevation = 14.dp,
                                    shape = CircleShape,
                                    ambientColor = AyraCyanHighlight,
                                    spotColor = AyraSapphireBlue
                                )
                                .clip(CircleShape)
                                .background(
                                    brush = Brush.linearGradient(
                                        colors = if (primaryListening) {
                                            listOf(AyraCyanHighlight, AyraSapphireBlue)
                                        } else {
                                            listOf(Color(0xFF0EA5E9), AyraSapphireBlue)
                                        }
                                    )
                                )
                                .clickable {
                                    if (primaryListening) {
                                        onStopVoice()
                                    } else {
                                        if (phase == AssistantPhase.PAUSED) {
                                            onResumeFromPause()
                                            return@clickable
                                        }
                                        if (phase == AssistantPhase.SLEEPING || phase == AssistantPhase.SHUTDOWN) {
                                            onWakeUp()
                                        }
                                        onStartPrimaryVoice()
                                    }
                                }
                                .semantics { contentDescription = primaryDesc }
                                .testTag("primary_ai_mic_button"),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (primaryListening) Icons.Filled.Stop else Icons.Filled.Mic,
                                contentDescription = primaryDesc,
                                tint = Color.White,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                        Text(
                            text = if (primaryListening) "শুনছি..." else "Primary AI",
                            style = MaterialTheme.typography.labelSmall,
                            color = AyraCyanHighlight,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    // Center: Pure Visual Speaker Output Animation ONLY (Zero Click Action)
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        val speakerActive = sessionSnapshot.isAiSpeakerActive || isSpeaking
                        val speakEnergy = if (speakerActive) sessionSnapshot.speakingEnergy.coerceIn(0.1f, 1f) else 0f
                        Box(
                            modifier = Modifier
                                .size(78.dp)
                                .testTag("center_speaker_animation"),
                            contentAlignment = Alignment.Center
                        ) {
                            Canvas(modifier = Modifier.size(78.dp)) {
                                val baseR = 26.dp.toPx()
                                val pulseR = baseR + (micPulse * 10.dp.toPx()) + (speakEnergy * 10.dp.toPx())
                                drawCircle(
                                    color = (if (speakerActive) Color(0xFFA855F7) else Color(0xFF475569))
                                        .copy(alpha = if (speakerActive) (1f - micPulse * 0.65f) * 0.72f else 0.28f),
                                    radius = pulseR.coerceAtMost(size.minDimension / 2f),
                                    style = Stroke(width = if (speakerActive) 3.dp.toPx() else 1.8.dp.toPx())
                                )
                                drawCircle(
                                    brush = Brush.radialGradient(
                                        colors = if (speakerActive) {
                                            listOf(Color(0xFFA855F7), Color(0xFF7C3AED), AyraVioletDeep)
                                        } else {
                                            listOf(Color(0xFF334155), Color(0xFF1E293B))
                                        }
                                    ),
                                    radius = baseR
                                )
                            }
                            Icon(
                                imageVector = Icons.Filled.GraphicEq,
                                contentDescription = "AYRA স্পিকার অ্যানিমেশন",
                                tint = if (speakerActive) Color.White else Color(0xFF94A3B8),
                                modifier = Modifier.size(26.dp)
                            )
                        }
                        Text(
                            text = if (speakerActive) "AYRA বলছে" else "Speaker",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (speakerActive) Color(0xFFD946EF) else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    // Right: Backup AI Mic Button
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        val backupDesc = if (backupListening) "Backup শোনা বন্ধ করুন" else "Backup AI-তে কথা বলুন"
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .shadow(
                                    elevation = 14.dp,
                                    shape = CircleShape,
                                    ambientColor = AyraMetallicPurple,
                                    spotColor = AyraVioletDeep
                                )
                                .clip(CircleShape)
                                .background(
                                    brush = Brush.linearGradient(
                                        colors = if (backupListening) {
                                            listOf(Color(0xFFD946EF), AyraVioletDeep)
                                        } else {
                                            listOf(AyraMetallicPurple, AyraVioletDeep)
                                        }
                                    )
                                )
                                .clickable {
                                    if (backupListening) {
                                        onStopVoice()
                                    } else {
                                        if (phase == AssistantPhase.PAUSED) {
                                            onResumeFromPause()
                                            return@clickable
                                        }
                                        if (phase == AssistantPhase.SLEEPING || phase == AssistantPhase.SHUTDOWN) {
                                            onWakeUp()
                                        }
                                        onStartBackupVoice()
                                    }
                                }
                                .semantics { contentDescription = backupDesc }
                                .testTag("backup_ai_mic_button"),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (backupListening) Icons.Filled.Stop else Icons.Filled.Mic,
                                contentDescription = backupDesc,
                                tint = Color.White,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                        Text(
                            text = if (backupListening) "শুনছি..." else "Backup AI",
                            style = MaterialTheme.typography.labelSmall,
                            color = AyraMetallicPurple,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))
            }
        }
    }
}

@Composable
private fun LiveTranscriptCardBox(
    title: String,
    transcript: String,
    active: Boolean,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    AyraGlassCard(
        cornerRadius = 14.dp,
        borderColor = if (active) accentColor.copy(alpha = 0.78f) else AyraGlassBorder,
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelSmall,
                color = if (active) accentColor else MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = transcript,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun CompactModePill(
    label: String,
    color: Color,
    testTag: String
) {
    Surface(
        color = color.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.45f)),
        shape = RoundedCornerShape(50),
        modifier = Modifier.testTag(testTag)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}
