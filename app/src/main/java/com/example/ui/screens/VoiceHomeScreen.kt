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
        AssistantPhase.STARTING -> "শুরু হচ্ছে..." to AyraCyanHighlight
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

                // Compact Status Pills (Active API Group + AI Department + Provider + Smart Modes)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    CompactModePill(
                        label = "গ্রুপ ${settings.activeApiGroupId}",
                        color = AyraSapphireBlue,
                        testTag = "home_api_group_pill"
                    )
                    CompactModePill(
                        label = sessionSnapshot.activeDepartmentLabel.ifBlank { aiDiagnostics.activeDepartment.titleBn },
                        color = AyraMetallicPurple,
                        testTag = "home_ai_department_pill"
                    )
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
                    phase == AssistantPhase.STARTING -> "ভয়েস সেশন শুরু হচ্ছে..."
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
                    phase == AssistantPhase.STARTING ->
                        sessionSnapshot.statusText.ifBlank { "মাইক্রোফোন ও অডিও প্রস্তুত হচ্ছে..." }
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
                        "সেশন পজ করা আছে — চালিয়ে যেতে Power ON বাটনে ট্যাপ করুন।"
                    phase == AssistantPhase.SUCCESS ->
                        sessionSnapshot.statusText.ifBlank { "কাজটি সম্পন্ন হয়েছে।" }
                    phase == AssistantPhase.SILENT ->
                        "নীরব মোড সক্রিয় — সরাসরি ডাকলে সাড়া দেব।"
                    phase == AssistantPhase.SLEEPING ->
                        "আমি স্লিপ মোডে আছি। জাগাতে \"Hey AYRA\" বলো অথবা নিচের চালু বাটনে ট্যাপ করো।"
                    phase == AssistantPhase.SHUTDOWN ->
                        "AYRA সম্পূর্ণ বন্ধ অবস্থায় আছে। আবার চালু করতে Power ON চাপো।"
                    phase == AssistantPhase.ERROR ->
                        sessionSnapshot.errorText ?: "একটু সমস্যা হয়েছে, আবার চেষ্টা করো।"
                    voiceState is VoiceUiState.Unavailable -> voiceState.reason
                    voiceState is VoiceUiState.Error -> voiceState.message
                    latestAssistantMessage != null -> latestAssistantMessage.text
                    else -> "কথা বলতে নিচের Power ON বাটনে ট্যাপ করো"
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

                // Unified Live User Transcript Box (never shows 'অপেক্ষায়...' while actively listening or speaking)
                val activeTranscript = livePartial
                    .ifBlank { liveFinal }
                    .ifBlank { sessionSnapshot.livePrimaryUserTranscript }
                val isActivelyInVoiceTurn = phase in setOf(
                    AssistantPhase.STARTING,
                    AssistantPhase.LISTENING,
                    AssistantPhase.TRANSCRIBING,
                    AssistantPhase.USER_INTERRUPTING,
                    AssistantPhase.THINKING,
                    AssistantPhase.SPEAKING,
                    AssistantPhase.EXECUTING,
                    AssistantPhase.RECOVERING
                )
                val unifiedUserTranscriptText = when {
                    activeTranscript.isNotBlank() -> activeTranscript
                    phase == AssistantPhase.STARTING -> "মাইক্রোফোন ও অডিও প্রস্তুত হচ্ছে..."
                    phase == AssistantPhase.LISTENING || phase == AssistantPhase.USER_INTERRUPTING ->
                        "আপনার কথা লাইভ শুনছি..."
                    phase == AssistantPhase.TRANSCRIBING -> "ভয়েস ট্রান্সক্রাইব হচ্ছে..."
                    phase == AssistantPhase.SPEAKING -> "AYRA কথা বলছে — থামাতে কথা বলুন বা ট্যাপ করুন"
                    isActivelyInVoiceTurn -> sessionSnapshot.statusText.ifBlank { "সক্রিয় ভয়েস সেশন..." }
                    else -> "কথা বলতে Power ON চাপুন"
                }
                LiveTranscriptCardBox(
                    title = "আপনার কথা • লাইভ ট্রান্সক্রিপ্ট",
                    transcript = unifiedUserTranscriptText,
                    active = sessionSnapshot.isUserMicActive || phase == AssistantPhase.STARTING,
                    accentColor = AyraCyanHighlight,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("primary_transcript_box")
                )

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

                // Single Call-Like Voice Session Control Bar (Power ON / Power OFF + Pause/Interrupt)
                val isSpeaking = phase == AssistantPhase.SPEAKING
                val isVoiceSessionLive = sessionSnapshot.isVoiceConversationActive || phase in setOf(
                    AssistantPhase.STARTING,
                    AssistantPhase.LISTENING,
                    AssistantPhase.TRANSCRIBING,
                    AssistantPhase.THINKING,
                    AssistantPhase.SPEAKING,
                    AssistantPhase.EXECUTING,
                    AssistantPhase.USER_INTERRUPTING,
                    AssistantPhase.RECOVERING
                )

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (isVoiceSessionLive) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedButton(
                                onClick = onPauseSession,
                                border = BorderStroke(1.dp, AyraWarning.copy(alpha = 0.7f)),
                                shape = RoundedCornerShape(18.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(52.dp)
                                    .minimumInteractiveComponentSize()
                                    .testTag("pause_resume_voice_session_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Pause,
                                    contentDescription = "সেশন বিরতি",
                                    tint = AyraWarning,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("বিরতি", color = AyraWarning, fontWeight = FontWeight.SemiBold)
                            }

                            if (isSpeaking) {
                                OutlinedButton(
                                    onClick = onInterruptSpeaking,
                                    border = BorderStroke(1.dp, Color(0xFFD946EF).copy(alpha = 0.75f)),
                                    shape = RoundedCornerShape(18.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(52.dp)
                                        .minimumInteractiveComponentSize()
                                        .testTag("interrupt_speaking_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.VolumeOff,
                                        contentDescription = "কথা থামান",
                                        tint = Color(0xFFD946EF),
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("থামান", color = Color(0xFFD946EF), fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }

                        Button(
                            onClick = {
                                onStopVoice()
                                onEndSession()
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = AyraError,
                                contentColor = Color.White
                            ),
                            shape = RoundedCornerShape(22.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(56.dp)
                                .minimumInteractiveComponentSize()
                                .shadow(
                                    elevation = 12.dp,
                                    shape = RoundedCornerShape(22.dp),
                                    ambientColor = AyraError,
                                    spotColor = AyraError
                                )
                                .semantics { contentDescription = "ভয়েস সেশন বন্ধ করুন (Power OFF)" }
                                .testTag("power_off_voice_session_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.PowerSettingsNew,
                                contentDescription = null,
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "ভয়েস বন্ধ করুন (Power OFF)",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    } else {
                        Button(
                            onClick = {
                                when (phase) {
                                    AssistantPhase.PAUSED -> onResumeFromPause()
                                    AssistantPhase.SLEEPING, AssistantPhase.SHUTDOWN -> {
                                        onWakeUp()
                                        onStartPrimaryVoice()
                                    }
                                    else -> onStartPrimaryVoice()
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = AyraSapphireBlue,
                                contentColor = Color.White
                            ),
                            shape = RoundedCornerShape(22.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(58.dp)
                                .minimumInteractiveComponentSize()
                                .shadow(
                                    elevation = 14.dp,
                                    shape = RoundedCornerShape(22.dp),
                                    ambientColor = AyraCyanHighlight,
                                    spotColor = AyraSapphireBlue
                                )
                                .semantics { contentDescription = "ভয়েস সেশন চালু করুন (Power ON)" }
                                .testTag("power_on_voice_session_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.PowerSettingsNew,
                                contentDescription = null,
                                tint = AyraCyanHighlight,
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Icon(
                                imageVector = Icons.Filled.Mic,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = if (phase == AssistantPhase.PAUSED) {
                                    "আবার চালু করুন (Resume)"
                                } else {
                                    "ভয়েস চালু করুন (Power ON)"
                                },
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }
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
