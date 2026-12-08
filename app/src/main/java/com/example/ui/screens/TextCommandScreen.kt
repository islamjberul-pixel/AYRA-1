package com.example.ui.screens

import android.Manifest
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.action.ActionOutcome
import com.example.action.ContactMatch
import com.example.action.PendingSensitiveAction
import com.example.data.local.ActionTimelineEntity
import com.example.data.local.ChatMessageEntity
import com.example.session.AssistantPhase
import com.example.session.AssistantSessionSnapshot
import com.example.session.MissingPermissionPrompt
import com.example.session.PendingAttachment
import com.example.ui.components.AssistantActionOverlays
import com.example.ui.components.AyraMidnightBackdrop
import com.example.ui.components.AyraOrb
import com.example.ui.theme.AyraCyanHighlight
import com.example.ui.theme.AyraError
import com.example.ui.theme.AyraGlassBorder
import com.example.ui.theme.AyraGlassSurface
import com.example.ui.theme.AyraGraphite
import com.example.ui.theme.AyraGraphiteBright
import com.example.ui.theme.AyraGraphiteElevated
import com.example.ui.theme.AyraMetallicPurple
import com.example.ui.theme.AyraOutline
import com.example.ui.theme.AyraSapphireBlue
import com.example.ui.theme.AyraSuccess
import com.example.ui.theme.AyraVioletDeep
import com.example.ui.theme.AyraWarning
import com.example.voice.VoiceMessageDraftState
import com.example.voice.VoiceRecorderHelper

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TextCommandScreen(
    messages: List<ChatMessageEntity>,
    totalMessageCount: Int,
    streamingText: String?,
    sessionSnapshot: AssistantSessionSnapshot,
    isOnline: Boolean,
    pendingConfirmation: PendingSensitiveAction?,
    pendingDisambiguation: ActionOutcome.NeedsDisambiguation?,
    missingPermissionPrompt: MissingPermissionPrompt?,
    pendingAttachment: PendingAttachment?,
    browserSearchUrl: String?,
    hasMicPermission: Boolean = false,
    voiceMessageDraftState: VoiceMessageDraftState = VoiceMessageDraftState.Idle,
    actionTimelineEvents: List<ActionTimelineEntity> = emptyList(),
    onSendMessage: (String) -> Unit,
    onClearConversation: () -> Unit,
    onLoadMore: () -> Unit,
    onConfirmAction: () -> Unit,
    onCancelAction: () -> Unit,
    onSelectDisambiguatedContact: (ContactMatch) -> Unit,
    onDismissDisambiguation: () -> Unit,
    onDismissPermissionPrompt: () -> Unit,
    onAttachImage: (Uri) -> Unit,
    onAttachDocument: (Uri) -> Unit,
    onClearAttachment: () -> Unit,
    onOpenBrowserUrl: (String) -> Unit,
    onDismissBrowserOffer: () -> Unit,
    onRequestAccessibilityPermission: () -> Unit,
    onRequestScreenCapturePermission: () -> Unit,
    onRequestOverlayPermission: () -> Unit = {},
    onStartVoiceMessage: () -> Unit = {},
    onPauseVoiceMessage: () -> Unit = {},
    onResumeVoiceMessage: () -> Unit = {},
    onStopVoiceMessage: () -> Unit = {},
    onToggleVoiceMessagePreview: () -> Unit = {},
    onCancelVoiceMessage: () -> Unit = {},
    onSendVoiceMessage: () -> Unit = {},
    onRefreshPermissions: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    var inputText by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()
    val phase = sessionSnapshot.phase
    val isImeVisible = WindowInsets.isImeVisible

    val micPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        onRefreshPermissions()
        if (granted) onStartVoiceMessage()
    }

    val imagePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) onAttachImage(uri)
    }

    val documentPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) onAttachDocument(uri)
    }

    LaunchedEffect(messages.size, streamingText, isImeVisible) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.size - 1)
        }
    }

    AyraMidnightBackdrop(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .imePadding(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 720.dp)
            ) {
                // Header
                Surface(
                    color = AyraGlassSurface,
                    border = BorderStroke(1.dp, AyraGlassBorder)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AyraOrb(
                            snapshot = sessionSnapshot,
                            isOnline = isOnline,
                            size = 42.dp
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "লিখে বলুন • AYRA AI",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "লিখে যেকোনো প্রশ্ন বা ফোনের কাজের নির্দেশ দিন",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(
                            onClick = onClearConversation,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("clear_chat_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.DeleteSweep,
                                contentDescription = "ইতিহাস মুছুন",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                // Conversation List
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    if (messages.isEmpty() && streamingText == null) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Text(
                                text = "কথা লিখে পাঠান",
                                style = MaterialTheme.typography.headlineMedium,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "বাংলা, বাংলিশ বা ইংরেজিতে লিখুন — AYRA সবসময় বাংলায় উত্তর দেবে এবং আপনার ফোনের কাজ করবে।",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(18.dp))
                            val starters = listOf(
                                "শাহিনকে হোয়াটসঅ্যাপে মেসেজ দাও: কেমন আছো?",
                                "ইউটিউব ওপেন করো, বাংলা গান লিখে সার্চ করো",
                                "১৫ মিনিট পর পানি খাওয়ার রিমাইন্ডার দাও",
                                "তোমার ডেভেলপার কে?"
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                starters.forEach { prompt ->
                                    AssistChip(
                                        onClick = { onSendMessage(prompt) },
                                        label = { Text(prompt, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.Filled.AutoAwesome,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        },
                                        colors = AssistChipDefaults.assistChipColors(
                                            containerColor = AyraGraphiteElevated,
                                            labelColor = MaterialTheme.colorScheme.onSurface
                                        )
                                    )
                                }
                            }
                        }
                    } else {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (totalMessageCount > messages.size) {
                                item(key = "load_more") {
                                    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                        TextButton(onClick = onLoadMore) {
                                            Text("আগের বার্তা দেখুন (${totalMessageCount - messages.size})")
                                        }
                                    }
                                }
                            }

                            items(messages, key = { it.id }) { msg ->
                                TextChatBubble(
                                    message = msg,
                                    timelineEvents = actionTimelineEvents
                                )
                            }

                            if (!streamingText.isNullOrBlank()) {
                                item(key = "streaming_bubble") {
                                    TextChatBubble(
                                        message = ChatMessageEntity(
                                            id = "streaming",
                                            role = "assistant",
                                            text = streamingText
                                        ),
                                        timelineEvents = emptyList()
                                    )
                                }
                            }
                        }
                    }
                }

                if (sessionSnapshot.queuedCommandsCount > 0) {
                    Surface(
                        color = AyraMetallicPurple.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, AyraMetallicPurple.copy(alpha = 0.5f)),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 4.dp)
                            .testTag("text_queued_commands_banner")
                    ) {
                        Text(
                            text = "অপেক্ষমাণ নির্দেশ (${sessionSnapshot.queuedCommandsCount}টি): ${sessionSnapshot.queuedCommandPreview}",
                            style = MaterialTheme.typography.labelMedium,
                            color = AyraCyanHighlight,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }

                // Shared Disambiguation / Confirmation / Permission / Browser Overlays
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
                    onRequestAccessibilityPermission = onRequestAccessibilityPermission,
                    onRequestScreenCapturePermission = onRequestScreenCapturePermission,
                    onRequestOverlayPermission = onRequestOverlayPermission,
                    modifier = Modifier.padding(horizontal = 12.dp)
                )

                // Pending attachment preview
                AnimatedVisibility(visible = pendingAttachment != null) {
                    pendingAttachment?.let { att ->
                        Surface(
                            color = AyraGraphiteElevated,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 4.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = if (att.isImage) Icons.Filled.Image else Icons.Filled.AttachFile,
                                    contentDescription = null,
                                    tint = AyraMetallicPurple
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = att.displayName,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(onClick = onClearAttachment) {
                                    Icon(Icons.Filled.Close, contentDescription = "সরান")
                                }
                            }
                        }
                    }
                }

                if (voiceMessageDraftState is VoiceMessageDraftState.Error) {
                    Surface(
                        color = AyraError.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, AyraError.copy(alpha = 0.55f)),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 4.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = voiceMessageDraftState.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = AyraError,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = onCancelVoiceMessage,
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(Icons.Filled.Close, contentDescription = "বন্ধ করুন", tint = AyraError)
                            }
                        }
                    }
                }

                // Bottom Text / WhatsApp-style Voice Message Composer
                Surface(
                    color = AyraGraphite,
                    border = BorderStroke(1.dp, AyraOutline)
                ) {
                    when (voiceMessageDraftState) {
                        is VoiceMessageDraftState.Recording,
                        is VoiceMessageDraftState.Paused,
                        is VoiceMessageDraftState.Ready -> {
                            VoiceMessageComposerBar(
                                draftState = voiceMessageDraftState,
                                isBusySending = phase == AssistantPhase.TRANSCRIBING,
                                onPause = onPauseVoiceMessage,
                                onResume = onResumeVoiceMessage,
                                onStop = onStopVoiceMessage,
                                onTogglePreview = onToggleVoiceMessagePreview,
                                onCancel = onCancelVoiceMessage,
                                onSend = onSendVoiceMessage
                            )
                        }

                        else -> {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IconButton(
                                    onClick = {
                                        imagePickerLauncher.launch(
                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                        )
                                    },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("attach_image_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Image,
                                        contentDescription = "ছবি সংযুক্ত করুন",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }

                                IconButton(
                                    onClick = {
                                        documentPickerLauncher.launch(arrayOf("text/*", "application/json"))
                                    },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("attach_document_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.AttachFile,
                                        contentDescription = "ডকুমেন্ট সংযুক্ত করুন",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }

                                OutlinedTextField(
                                    value = inputText,
                                    onValueChange = { inputText = it },
                                    placeholder = {
                                        Text(
                                            text = "এখানে লিখে বলুন...",
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    },
                                    singleLine = false,
                                    maxLines = 4,
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                    keyboardActions = KeyboardActions(
                                        onSend = {
                                            if (inputText.isNotBlank() || pendingAttachment != null) {
                                                val msg = inputText
                                                inputText = ""
                                                onSendMessage(msg)
                                            }
                                        }
                                    ),
                                    shape = RoundedCornerShape(22.dp),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = AyraMetallicPurple,
                                        unfocusedBorderColor = AyraOutline,
                                        focusedContainerColor = AyraGraphiteElevated,
                                        unfocusedContainerColor = AyraGraphiteElevated
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("chat_input_field")
                                )

                                Spacer(modifier = Modifier.width(8.dp))

                                val canSend = inputText.isNotBlank() || pendingAttachment != null
                                if (canSend) {
                                    IconButton(
                                        onClick = {
                                            val msg = inputText
                                            inputText = ""
                                            onSendMessage(msg)
                                        },
                                        modifier = Modifier
                                            .size(50.dp)
                                            .clip(CircleShape)
                                            .background(
                                                brush = Brush.linearGradient(
                                                    colors = listOf(AyraVioletDeep, AyraSapphireBlue)
                                                )
                                            )
                                            .testTag("send_message_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Filled.Send,
                                            contentDescription = "পাঠান",
                                            tint = Color.White
                                        )
                                    }
                                } else {
                                    IconButton(
                                        onClick = {
                                            if (hasMicPermission) {
                                                onStartVoiceMessage()
                                            } else {
                                                micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                            }
                                        },
                                        modifier = Modifier
                                            .size(50.dp)
                                            .clip(CircleShape)
                                            .background(
                                                brush = Brush.linearGradient(
                                                    colors = listOf(AyraVioletDeep, AyraMetallicPurple)
                                                )
                                            )
                                            .testTag("voice_msg_record_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Mic,
                                            contentDescription = "ভয়েস মেসেজ রেকর্ড করুন",
                                            tint = Color.White
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VoiceMessageComposerBar(
    draftState: VoiceMessageDraftState,
    isBusySending: Boolean,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
    onTogglePreview: () -> Unit,
    onCancel: () -> Unit,
    onSend: () -> Unit
) {
    val durationMs = when (draftState) {
        is VoiceMessageDraftState.Recording -> draftState.elapsedMs
        is VoiceMessageDraftState.Paused -> draftState.elapsedMs
        is VoiceMessageDraftState.Ready -> draftState.durationMs
        else -> 0L
    }
    val bars = when (draftState) {
        is VoiceMessageDraftState.Recording -> draftState.amplitudeBars
        is VoiceMessageDraftState.Paused -> draftState.amplitudeBars
        is VoiceMessageDraftState.Ready -> draftState.waveformBars
        else -> emptyList()
    }
    val previewProgress = (draftState as? VoiceMessageDraftState.Ready)?.previewProgress ?: 0f

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 10.dp)
            .testTag("voice_msg_composer_bar"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        IconButton(
            onClick = onCancel,
            enabled = !isBusySending,
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .testTag("voice_msg_cancel_button")
        ) {
            Icon(
                imageVector = Icons.Filled.Delete,
                contentDescription = "ভয়েস মেসেজ বাতিল",
                tint = AyraError
            )
        }

        Surface(
            color = AyraGraphiteElevated,
            border = BorderStroke(1.dp, AyraGlassBorder),
            shape = RoundedCornerShape(22.dp),
            modifier = Modifier.weight(1f)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (draftState is VoiceMessageDraftState.Recording) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(AyraError)
                    )
                } else if (draftState is VoiceMessageDraftState.Ready) {
                    IconButton(
                        onClick = onTogglePreview,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("voice_msg_preview_toggle_button")
                    ) {
                        Icon(
                            imageVector = if (draftState.isPreviewPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = if (draftState.isPreviewPlaying) "প্রিভিউ পজ" else "প্রিভিউ শুনুন",
                            tint = AyraCyanHighlight
                        )
                    }
                }

                Text(
                    text = VoiceRecorderHelper.formatDurationMmSs(durationMs),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (draftState is VoiceMessageDraftState.Recording) AyraError else AyraCyanHighlight,
                    fontWeight = FontWeight.SemiBold
                )

                Canvas(
                    modifier = Modifier
                        .weight(1f)
                        .height(26.dp)
                ) {
                    val safeBars = if (bars.isEmpty()) List(20) { 0.2f } else bars.takeLast(24)
                    val count = safeBars.size.coerceAtLeast(1)
                    val slotWidth = size.width / count.toFloat()
                    val barWidth = (slotWidth * 0.56f).coerceAtLeast(2.dp.toPx())
                    val activeCutoff = (previewProgress * count).toInt()
                    safeBars.forEachIndexed { idx, amp ->
                        val h = (amp.coerceIn(0.12f, 1.0f) * size.height * 0.9f).coerceAtLeast(3.dp.toPx())
                        val top = (size.height - h) / 2f
                        val x = idx * slotWidth + (slotWidth - barWidth) / 2f
                        val barColor = when {
                            draftState is VoiceMessageDraftState.Ready && idx <= activeCutoff && draftState.isPreviewPlaying ->
                                AyraCyanHighlight
                            draftState is VoiceMessageDraftState.Recording -> AyraMetallicPurple
                            else -> AyraSapphireBlue.copy(alpha = 0.78f)
                        }
                        drawRoundRect(
                            color = barColor,
                            topLeft = Offset(x, top),
                            size = Size(barWidth, h),
                            cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
                        )
                    }
                }

                when (draftState) {
                    is VoiceMessageDraftState.Recording -> {
                        IconButton(
                            onClick = onPause,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("voice_msg_pause_button")
                        ) {
                            Icon(Icons.Filled.Pause, contentDescription = "রেকর্ডিং পজ", tint = AyraWarning)
                        }
                        IconButton(
                            onClick = onStop,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("voice_msg_stop_button")
                        ) {
                            Icon(Icons.Filled.Stop, contentDescription = "রেকর্ডিং শেষ", tint = AyraCyanHighlight)
                        }
                    }

                    is VoiceMessageDraftState.Paused -> {
                        IconButton(
                            onClick = onResume,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("voice_msg_resume_button")
                        ) {
                            Icon(Icons.Filled.Mic, contentDescription = "আবার রেকর্ড", tint = AyraSuccess)
                        }
                    }

                    else -> Unit
                }
            }
        }

        IconButton(
            onClick = onSend,
            enabled = !isBusySending,
            modifier = Modifier
                .size(50.dp)
                .clip(CircleShape)
                .background(
                    brush = Brush.linearGradient(
                        colors = listOf(AyraVioletDeep, AyraSapphireBlue)
                    )
                )
                .testTag("voice_msg_send_button")
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.Send,
                contentDescription = "ভয়েস মেসেজ পাঠান",
                tint = Color.White
            )
        }
    }
}

@Composable
private fun TextChatBubble(
    message: ChatMessageEntity,
    timelineEvents: List<ActionTimelineEntity>
) {
    val isUser = message.role == "user"
    val steps = remember(message.timelineTaskId, timelineEvents) {
        if (message.timelineTaskId.isBlank()) {
            emptyList()
        } else {
            timelineEvents.filter { it.taskId == message.timelineTaskId }
        }
    }
    var stepsExpanded by rememberSaveable(message.id) { mutableStateOf(false) }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
    ) {
        Surface(
            color = when {
                message.isError -> AyraError.copy(alpha = 0.14f)
                isUser -> AyraMetallicPurple.copy(alpha = 0.22f)
                else -> AyraGlassSurface
            },
            border = BorderStroke(
                1.dp,
                when {
                    message.isError -> AyraError.copy(alpha = 0.6f)
                    isUser -> AyraMetallicPurple.copy(alpha = 0.45f)
                    else -> AyraGlassBorder
                }
            ),
            shape = RoundedCornerShape(
                topStart = 18.dp,
                topEnd = 18.dp,
                bottomStart = if (isUser) 18.dp else 4.dp,
                bottomEnd = if (isUser) 4.dp else 18.dp
            ),
            modifier = Modifier.widthIn(max = 340.dp)
        ) {
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = if (isUser) "আপনি" else "AYRA AI",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isUser) AyraCyanHighlight else AyraMetallicPurple
                    )
                    if (message.transcriptSource == "voice_message") {
                        Surface(
                            color = AyraCyanHighlight.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = if (message.voiceDurationMs > 0L) {
                                    "ভয়েস মেসেজ • ${VoiceRecorderHelper.formatDurationMmSs(message.voiceDurationMs)}"
                                } else {
                                    "ভয়েস মেসেজ"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = AyraCyanHighlight,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    if (!message.actionSummary.isNullOrBlank()) {
                        Surface(
                            color = AyraGraphiteBright,
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = message.actionSummary,
                                style = MaterialTheme.typography.labelSmall,
                                color = AyraSapphireBlue,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                if (!message.attachmentUri.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    AsyncImage(
                        model = message.attachmentUri,
                        contentDescription = "সংযুক্ত ছবি",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(140.dp)
                            .clip(RoundedCornerShape(10.dp))
                    )
                }

                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = message.text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (message.isError) AyraError else MaterialTheme.colorScheme.onSurface
                )

                if (steps.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Surface(
                        color = AyraGraphiteElevated.copy(alpha = 0.72f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { stepsExpanded = !stepsExpanded }
                            .testTag("timeline_toggle_${message.id}")
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "কাজের ধাপ (${steps.size})",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = AyraCyanHighlight,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Icon(
                                    imageVector = if (stepsExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                    contentDescription = if (stepsExpanded) "ধাপ লুকান" else "ধাপ দেখুন",
                                    tint = AyraCyanHighlight,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            AnimatedVisibility(visible = stepsExpanded) {
                                Column(
                                    modifier = Modifier.padding(top = 6.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    steps.forEachIndexed { idx, step ->
                                        val statusColor = when (step.status) {
                                            "SUCCESS" -> AyraSuccess
                                            "FAILED", "CANCELLED" -> AyraError
                                            "WAITING_USER" -> AyraWarning
                                            else -> AyraCyanHighlight
                                        }
                                        Column {
                                            Text(
                                                text = "${idx + 1}. ${step.stepLabel} [${step.status}]",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = statusColor
                                            )
                                            val detail = step.errorMessage.ifBlank { step.actualResult }
                                            if (detail.isNotBlank()) {
                                                Text(
                                                    text = detail,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
