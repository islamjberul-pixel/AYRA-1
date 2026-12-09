package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Hearing
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.ScreenshotMonitor
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.action.CallControlCapabilities
import com.example.ai.AiProviderDiagnostics
import com.example.ai.OptionalAiProtocol
import com.example.ai.OptionalProviderPreset
import com.example.ai.ProviderHealthStatus
import com.example.data.firebase.AuthConnectionState
import com.example.data.firebase.BackendStatus
import com.example.data.firebase.RtdbConnectionState
import com.example.data.repository.AiProviderType
import com.example.data.repository.AiRoutingMode
import com.example.data.repository.AyraSettings
import com.example.data.repository.InterruptPolicy
import com.example.data.repository.LowEndModeOption
import com.example.data.repository.TtsProviderType
import com.example.health.SubsystemHealthStatus
import com.example.health.SystemHealthReport
import com.example.session.VoiceCloneUiState
import com.example.ui.components.AyraGlassCard
import com.example.ui.components.AyraMidnightBackdrop
import com.example.ui.components.DedicatedProviderApiCard
import com.example.ui.theme.AyraCyanHighlight
import com.example.ui.theme.AyraError
import com.example.ui.theme.AyraGlassBorder
import com.example.ui.theme.AyraGraphiteElevated
import com.example.ui.theme.AyraMetallicPurple
import com.example.ui.theme.AyraSapphireBlue
import com.example.ui.theme.AyraSuccess
import com.example.ui.theme.AyraVioletDeep
import com.example.ui.theme.AyraWarning
import com.example.voice.AmbientWakeState
import com.example.voice.AudioDiagnosticSnapshot
import com.example.voice.CartesiaStatus
import com.example.voice.CartesiaVoiceInfo
import com.example.voice.ElevenLabsStatus
import com.example.voice.ElevenLabsSubscriptionInfo
import com.example.voice.ElevenLabsTtsClient
import com.example.voice.ElevenLabsVoiceInfo
import com.example.voice.NativeFemaleTtsStatus
import com.example.voice.VoiceCloneClipState
import com.example.voice.VoiceOption
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsBackendScreen(
    settings: AyraSettings,
    backendStatus: BackendStatus = BackendStatus(),
    cartesiaStatus: CartesiaStatus,
    cartesiaFemaleVoices: List<CartesiaVoiceInfo>,
    cartesiaDetectedModels: List<String> = emptyList(),
    voiceCloneClipState: VoiceCloneClipState,
    voiceCloneUiState: VoiceCloneUiState,
    nativeFemaleStatus: NativeFemaleTtsStatus,
    availableFemaleBackupVoices: List<VoiceOption>,
    isScreenCaptureActive: Boolean,
    screenCaptureStatusText: String,
    aiDiagnostics: AiProviderDiagnostics = AiProviderDiagnostics(),
    geminiKeyMasked: String = "",
    groqKeyMasked: String = "",
    openRouterKeyMasked: String = "",
    aimlApiKeyMasked: String = "",
    openAiKeyMasked: String = "",
    zAiKeyMasked: String = "",
    optionalKeyMasked: String = "",
    cartesiaKeyMasked: String = "",
    elevenLabsStatus: ElevenLabsStatus = ElevenLabsStatus.Unconfigured,
    elevenLabsVoices: List<ElevenLabsVoiceInfo> = emptyList(),
    elevenLabsSubscription: ElevenLabsSubscriptionInfo = ElevenLabsSubscriptionInfo(),
    elevenLabsKeyMasked: String = "",
    audioDiagnostics: AudioDiagnosticSnapshot = AudioDiagnosticSnapshot(),
    ambientWakeState: AmbientWakeState = AmbientWakeState(),
    callCapabilities: CallControlCapabilities = CallControlCapabilities(
        hasCallPhonePermission = false,
        hasAnswerCallsPermission = false,
        hasReadPhoneStatePermission = false,
        supportsAcceptRingingCallApi = true,
        cellularAiAudioInjectionSupported = false,
        cellularAiAudioLimitationReason = ""
    ),
    onUpdatePreferredName: (String) -> Unit,
    onUpdateAutoSpeak: (Boolean) -> Unit,
    onUpdateGreetingEnabled: (Boolean) -> Unit,
    onUpdateFloatingOrb: (Boolean) -> Unit,
    onUpdatePreferredBackupVoice: (String) -> Unit,
    onSelectCartesiaVoice: (CartesiaVoiceInfo) -> Unit,
    onSelectCartesiaTtsModel: (String) -> Unit = {},
    onUpdateVoiceSpeed: (Float) -> Unit,
    onVerifyCartesia: () -> Unit,
    onPreviewFemaleVoice: () -> Unit,
    onPreviewSpecificCartesiaVoice: (String, Boolean) -> Unit,
    onStartCloneRecording: () -> Unit,
    onStopCloneRecording: () -> Unit,
    onToggleCloneClipPreview: () -> Unit,
    onImportCloneAudioUri: (Uri) -> Unit,
    onCreateVoiceClone: (String) -> Unit,
    onCancelCloneFlow: () -> Unit,
    onVerifyPrivateVoiceId: (String) -> Unit,
    onSaveAndUseCustomVoice: (CartesiaVoiceInfo, Boolean) -> Unit,
    onResetToDefaultVoice: () -> Unit,
    onStartScreenCapture: () -> Unit,
    onStopScreenCapture: () -> Unit,
    onUpdateTrustedWhatsAppSend: (Boolean) -> Unit,
    onSetCloudSyncEnabled: (Boolean) -> Unit = {},
    onTestFirebaseBackend: () -> Unit = {},
    onConnectGeminiApi: (String) -> Unit = {},
    onReconnectGeminiApi: () -> Unit = {},
    onDisconnectGeminiApi: () -> Unit = {},
    onRefreshGeminiModels: () -> Unit = {},
    onSelectGeminiModel: (String) -> Unit = {},
    onConnectGroqApi: (String) -> Unit = {},
    onReconnectGroqApi: () -> Unit = {},
    onDisconnectGroqApi: () -> Unit = {},
    onRefreshGroqModels: () -> Unit = {},
    onConnectOptionalAiApi: (
        String,
        OptionalProviderPreset,
        String,
        String,
        OptionalAiProtocol,
        String
    ) -> Unit = { _, _, _, _, _, _ -> },
    onReconnectOptionalAiApi: (
        OptionalProviderPreset,
        String,
        String,
        OptionalAiProtocol,
        String
    ) -> Unit = { _, _, _, _, _ -> },
    onDisconnectOptionalAiApi: () -> Unit = {},
    onRefreshOptionalModels: () -> Unit = {},
    onUpdateOptionalEnabled: (Boolean) -> Unit = {},
    onSelectOptionalModel: (String) -> Unit = {},
    onUpdateOptionalConfigDraft: (
        OptionalProviderPreset,
        String,
        String,
        OptionalAiProtocol
    ) -> Unit = { _, _, _, _ -> },
    onTestOptionalConnection: () -> Unit = {},
    onConnectCartesiaApi: (String) -> Unit = {},
    onReconnectCartesiaApi: () -> Unit = {},
    onDisconnectCartesiaApi: () -> Unit = {},
    onConnectElevenLabsApi: (String) -> Unit = {},
    onReconnectElevenLabsApi: () -> Unit = {},
    onDisconnectElevenLabsApi: () -> Unit = {},
    onSelectElevenLabsVoice: (ElevenLabsVoiceInfo) -> Unit = {},
    onPreviewElevenLabsVoice: (String?) -> Unit = {},
    onUpdateTtsProviderType: (TtsProviderType) -> Unit = {},
    onUpdateOpenRouterModelSlots: (String, String, String) -> Unit = { _, _, _ -> },
    onUpdateOpenRouterPaidSwitchApproved: (Boolean) -> Unit = {},
    onUpdatePrimaryAiProvider: (AiProviderType) -> Unit = {},
    onUpdateFallbackAiProvider: (AiProviderType?) -> Unit = {},
    onUpdateGeminiEnabled: (Boolean) -> Unit = {},
    onUpdateGroqEnabled: (Boolean) -> Unit = {},
    onUpdateGroqModelId: (String) -> Unit = {},
    onTestGeminiConnection: () -> Unit = {},
    onTestGroqConnection: () -> Unit = {},
    onUpdateAiRoutingMode: (AiRoutingMode) -> Unit = {},
    onMoveManualPriority: (AiProviderType, Boolean) -> Unit = { _, _ -> },
    onUpdateDedicatedProviderEnabled: (AiProviderType, Boolean) -> Unit = { _, _ -> },
    onSaveDedicatedProviderKeyOnly: (AiProviderType, String) -> Unit = { _, _ -> },
    onConnectDedicatedProviderApi: (AiProviderType, String) -> Unit = { _, _ -> },
    onTestDedicatedProviderConnection: (AiProviderType) -> Unit = {},
    onRefreshDedicatedProviderModels: (AiProviderType) -> Unit = {},
    onSelectDedicatedProviderModel: (AiProviderType, String) -> Unit = { _, _ -> },
    onDisconnectDedicatedProviderApi: (AiProviderType) -> Unit = {},
    onUpdateSilentMode: (Boolean) -> Unit = {},
    onUpdateProactiveScreenAwareness: (Boolean) -> Unit = {},
    onUpdateAmbientListening: (Boolean) -> Unit = {},
    onUpdateHeyAyraWakeWord: (Boolean) -> Unit = {},
    onUpdateLowEndMode: (LowEndModeOption) -> Unit = {},
    onUpdateInterruptPolicy: (InterruptPolicy) -> Unit = {},
    onEnterSleepMode: () -> Unit = {},
    onPerformFullShutdown: () -> Unit = {},
    onContactDeveloperWhatsApp: () -> Unit,
    systemHealthReport: SystemHealthReport? = null,
    onRunSystemHealthCheck: (Boolean) -> Unit = {},
    onClearSystemDiagnostics: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val uriHandler = LocalUriHandler.current
    var nameDraft by remember(settings.userPreferredName) { mutableStateOf(settings.userPreferredName) }
    var cloneVoiceNameDraft by remember { mutableStateOf("আমার আয়রা ভয়েস") }
    var privateVoiceIdDraft by remember(settings.customVoiceId) { mutableStateOf(settings.customVoiceId) }
    var cartesiaApiKeyInput by remember { mutableStateOf("") }
    var elevenLabsApiKeyInput by remember { mutableStateOf("") }
    var consentChecked by remember { mutableStateOf(false) }

    val audioPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) onImportCloneAudioUri(uri)
    }

    AyraMidnightBackdrop(
        lowEndModeOption = settings.lowEndModeOption,
        modifier = modifier.fillMaxSize()
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 720.dp),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                item {
                    Text(
                        text = "সেটিং",
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                }

                // 0A. System Status Dashboard (OpenRouter, Cartesia, ElevenLabs, Audio Telemetry & Firebase)
                item {
                    val cartesiaTestedMs = (cartesiaStatus as? CartesiaStatus.Connected)?.testedAtMs
                    val elevenTestedMs = (elevenLabsStatus as? ElevenLabsStatus.Connected)?.testedAtMs
                    val latestTestMs = listOfNotNull(
                        aiDiagnostics.lastAiTestAt,
                        backendStatus.lastTestedAt,
                        cartesiaTestedMs,
                        elevenTestedMs
                    ).maxOrNull()

                    val firebaseSummary = when {
                        !backendStatus.isFirebaseAppInitialized -> "কনফিগার নেই"
                        backendStatus.rtdbState is RtdbConnectionState.Connected &&
                            backendStatus.authState is AuthConnectionState.Authenticated -> "সংযুক্ত (Auth + RTDB)"
                        backendStatus.rtdbState is RtdbConnectionState.Error -> "ত্রুটি"
                        backendStatus.authState is AuthConnectionState.ConfigurationRequired -> "Auth সেটআপ প্রয়োজন"
                        backendStatus.cloudSyncEnabled -> "সংযোগ চলছে..."
                        else -> "প্রস্তুত (লোকাল মোড)"
                    }
                    val openRouterSummary = summarizeHealthStatus(
                        aiDiagnostics.providerStatuses[AiProviderType.OPENROUTER]?.health ?: ProviderHealthStatus.Unconfigured,
                        settings.openRouterEnabled
                    )
                    val cartesiaSummary = when (cartesiaStatus) {
                        CartesiaStatus.Unconfigured -> "সংযুক্ত নয়"
                        CartesiaStatus.Connecting -> "পরীক্ষা চলছে..."
                        is CartesiaStatus.Connected -> "সংযুক্ত"
                        is CartesiaStatus.Error -> "ব্যর্থ"
                    }
                    val elevenLabsSummary = when (elevenLabsStatus) {
                        ElevenLabsStatus.Unconfigured -> "সংযুক্ত নয়"
                        ElevenLabsStatus.Connecting -> "পরীক্ষা চলছে..."
                        is ElevenLabsStatus.Connected -> "সংযুক্ত"
                        is ElevenLabsStatus.Error -> "ব্যর্থ"
                    }
                    val sanitizedErrors = listOfNotNull(
                        aiDiagnostics.providerStatuses[AiProviderType.OPENROUTER]?.lastError?.let { "OpenRouter: $it" },
                        (cartesiaStatus as? CartesiaStatus.Error)?.message?.let { "Cartesia: $it" },
                        (elevenLabsStatus as? ElevenLabsStatus.Error)?.message?.let { "ElevenLabs: $it" },
                        backendStatus.lastErrorMessage?.takeIf { backendStatus.cloudSyncEnabled }?.let { "Firebase: $it" },
                        audioDiagnostics.lastErrorMessage.takeIf { it.isNotBlank() }?.let { "Audio: $it" }
                    ).joinToString(" | ")

                    val recoveryTelemetryText = if (audioDiagnostics.recoverySuccesses > 0) {
                        "${audioDiagnostics.recoverySuccesses}/${audioDiagnostics.recoveryAttempts} • গড় ${audioDiagnostics.avgRecoveryLatencyMs}ms (min ${audioDiagnostics.minRecoveryLatencyMs}ms / max ${audioDiagnostics.maxRecoveryLatencyMs}ms)"
                    } else {
                        "প্রয়োজন হয়নি (${audioDiagnostics.recoveryAttempts} চেষ্টা)"
                    }

                    AyraGlassCard(
                        cornerRadius = 20.dp,
                        borderColor = AyraCyanHighlight.copy(alpha = 0.55f),
                        modifier = Modifier.testTag("system_status_dashboard_card")
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.Info, contentDescription = null, tint = AyraCyanHighlight)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "সিস্টেম স্ট্যাটাস ড্যাশবোর্ড",
                                    style = MaterialTheme.typography.titleMedium
                                )
                            }
                            DashboardLine("Firebase", firebaseSummary)
                            DashboardLine("সর্বশেষ সিঙ্ক", formatDashboardTimestamp(backendStatus.lastSuccessfulSyncAt))
                            DashboardLine("মূল AI (OpenRouter)", "$openRouterSummary (${settings.effectiveOpenRouterModelLabel()})")
                            DashboardLine("Backup / Secondary", listOf(settings.openRouterSecondaryModelId, settings.openRouterBackupModelId).filter { it.isNotBlank() }.joinToString(" → ").ifBlank { "স্বয়ংক্রিয় :free চেইন" })
                            DashboardLine("সক্রিয় TTS ইঞ্জিন", settings.ttsProviderType.label)
                            DashboardLine("Cartesia AI", cartesiaSummary)
                            DashboardLine("ElevenLabs", elevenLabsSummary)
                            DashboardLine("ফিমেল ভয়েস", if (settings.ttsProviderType == TtsProviderType.ELEVENLABS) settings.elevenLabsVoiceName.ifBlank { "নির্বাচিত নয়" } else settings.effectiveCartesiaVoiceName().ifBlank { "নির্বাচিত নয়" })
                            DashboardLine("মাইক ইনপুট / রুট", "${audioDiagnostics.inputState.name} • ${audioDiagnostics.activeInputRoute}")
                            DashboardLine("মাইক রিকভারি", recoveryTelemetryText)
                            DashboardLine("ডুপ্লিকেট ব্লক / ড্রপ", "${audioDiagnostics.duplicateSessionAttemptsPrevented} ব্লক • ${audioDiagnostics.droppedTranscriptsCount} ড্রপ")
                            DashboardLine("শেষ পরীক্ষা", formatDashboardTimestamp(latestTestMs))
                            DashboardLine(
                                label = "ত্রুটি তথ্য",
                                value = sanitizedErrors.ifBlank { "কোনো ত্রুটি নেই" },
                                valueColor = if (sanitizedErrors.isNotBlank()) AyraError else AyraSuccess
                            )
                        }
                    }
                }

                // 0A-2. Automatic System Health Monitor & Safe Error Logs
                item {
                    AyraGlassCard(
                        cornerRadius = 20.dp,
                        borderColor = AyraMetallicPurple.copy(alpha = 0.55f),
                        modifier = Modifier.testTag("system_health_monitor_card")
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Filled.VerifiedUser, contentDescription = null, tint = AyraCyanHighlight)
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "সিস্টেম হেলথ ও ডায়াগনস্টিক মনিটর",
                                        style = MaterialTheme.typography.titleMedium
                                    )
                                }
                                if (systemHealthReport != null) {
                                    Text(
                                        text = formatDashboardTimestamp(systemHealthReport.checkedAtMs),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            Text(
                                text = "মাইক্রোফোন রিকভারি, OS প্রাইভেসি/মিউট, স্পিচ রেকগনিশন, OpenRouter, Cartesia, ElevenLabs, Firebase RTDB, DNS, গ্যালারি/ফাইল অ্যাক্সেস ও পারফরম্যান্স একসাথে যাচাই করে (API Key কখনোই লগে দেখানো হয় না)।",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Button(
                                    onClick = { onRunSystemHealthCheck(false) },
                                    colors = ButtonDefaults.buttonColors(containerColor = AyraSapphireBlue),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.testTag("run_system_health_check_button")
                                ) {
                                    Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("সিস্টেম পরীক্ষা")
                                }
                                OutlinedButton(
                                    onClick = { onRunSystemHealthCheck(true) },
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.testTag("auto_fix_system_health_button")
                                ) {
                                    Text("নিরাপদ সমাধান")
                                }
                                OutlinedButton(
                                    onClick = onClearSystemDiagnostics,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.testTag("clear_system_logs_button")
                                ) {
                                    Text("লগ মুছুন")
                                }
                            }

                            if (systemHealthReport != null) {
                                val report = systemHealthReport
                                Text(
                                    text = "পরীক্ষা: ${report.checks.size}টি | সমস্যা: ${report.errorCount} | সতর্কতা: ${report.warningCount}",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = when {
                                        report.errorCount > 0 -> AyraError
                                        report.warningCount > 0 -> AyraWarning
                                        else -> AyraSuccess
                                    }
                                )
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    report.checks.forEach { check ->
                                        val checkColor = when (check.status) {
                                            SubsystemHealthStatus.OK -> AyraSuccess
                                            SubsystemHealthStatus.WARNING -> AyraWarning
                                            SubsystemHealthStatus.ERROR -> AyraError
                                            SubsystemHealthStatus.UNCONFIGURED -> MaterialTheme.colorScheme.onSurfaceVariant
                                        }
                                        DashboardLine(
                                            label = check.titleBn,
                                            value = "${check.status.labelBn} — ${check.detailBn}",
                                            valueColor = checkColor
                                        )
                                    }
                                }
                                if (report.recentLogs.isNotEmpty()) {
                                    HorizontalDivider(color = AyraGlassBorder)
                                    Text(
                                        text = "সাম্প্রতিক নিরাপদ ত্রুটি লগ (${report.recentLogs.size}):",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = AyraWarning
                                    )
                                    report.recentLogs.takeLast(5).forEach { entry ->
                                        Text(
                                            text = "• [${entry.source}] ${entry.message}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // 0B. Firebase Realtime Database & Auth Card
                item {
                    AyraGlassCard(
                        cornerRadius = 20.dp,
                        borderColor = AyraSapphireBlue.copy(alpha = 0.5f),
                        modifier = Modifier.testTag("firebase_settings_card")
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.CloudDone, contentDescription = null, tint = AyraCyanHighlight)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Firebase Realtime Database ও Auth",
                                    style = MaterialTheme.typography.titleMedium
                                )
                            }
                            Text(
                                text = "Project: ${backendStatus.firebaseProjectId.ifBlank { "earn-money-e8092" }}\n" +
                                    "RTDB: ${backendStatus.configuredDatabaseUrl.ifBlank { "https://earn-money-e8092-default-rtdb.firebaseio.com" }}\n" +
                                    "শুধুমাত্র Firebase Authentication ও Realtime Database ব্যবহৃত হচ্ছে (Cloud Firestore বন্ধ)।",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            SettingToggleRow(
                                title = "ক্লাউড সিঙ্ক (Firebase RTDB)",
                                subtitle = "চ্যাট, নোট, রিমাইন্ডার ও স্মৃতি Firebase-এ সিঙ্ক করুন (API Key কখনোই আপলোড হয় না)।",
                                checked = settings.cloudSyncEnabled,
                                onCheckedChange = onSetCloudSyncEnabled,
                                testTag = "cloud_sync_switch"
                            )
                            OutlinedButton(
                                onClick = onTestFirebaseBackend,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("test_firebase_button")
                            ) {
                                Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Firebase সংযোগ পরীক্ষা ও সিঙ্ক")
                            }
                        }
                    }
                }

                // 0C. 3-Provider API Configuration Hub (1. OpenRouter AI, 2. Cartesia AI, 3. ElevenLabs)
                item {
                    val cartesiaConnected = cartesiaStatus is CartesiaStatus.Connected
                    val elevenLabsConnected = elevenLabsStatus is ElevenLabsStatus.Connected

                    AyraGlassCard(
                        cornerRadius = 20.dp,
                        borderColor = AyraMetallicPurple.copy(alpha = 0.55f),
                        modifier = Modifier.testTag("api_connect_card")
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.Key, contentDescription = null, tint = AyraCyanHighlight)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "API কনফিগারেশন (OpenRouter, Cartesia, ElevenLabs)",
                                    style = MaterialTheme.typography.titleMedium
                                )
                            }
                            Text(
                                text = "শুধুমাত্র এই তিনটি অফিসিয়াল প্রোভাইডারের API Key দিন। সব কী কেবল এই ডিভাইসে Android Keystore AES-256-GCM দ্বারা এনক্রিপ্টেড অবস্থায় সংরক্ষিত থাকে।",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            // 1. OpenRouter AI (Main AI Brain & Intelligent Multi-Model Failover)
                            DedicatedProviderApiCard(
                                provider = AiProviderType.OPENROUTER,
                                settings = settings,
                                aiDiagnostics = aiDiagnostics,
                                maskedSavedKey = openRouterKeyMasked,
                                placeholderHint = "sk-or-... (OpenRouter API Key)",
                                onToggleEnabled = { enabled ->
                                    onUpdateDedicatedProviderEnabled(AiProviderType.OPENROUTER, enabled)
                                },
                                onSaveKeyOnly = { key ->
                                    onSaveDedicatedProviderKeyOnly(AiProviderType.OPENROUTER, key)
                                },
                                onConnectOrTest = { typedKey ->
                                    if (typedKey.isNotBlank()) {
                                        onConnectDedicatedProviderApi(AiProviderType.OPENROUTER, typedKey)
                                    } else {
                                        onTestDedicatedProviderConnection(AiProviderType.OPENROUTER)
                                    }
                                },
                                onDetectModels = {
                                    onRefreshDedicatedProviderModels(AiProviderType.OPENROUTER)
                                },
                                onSelectModel = { modelId ->
                                    onSelectDedicatedProviderModel(AiProviderType.OPENROUTER, modelId)
                                },
                                onDisconnect = {
                                    onDisconnectDedicatedProviderApi(AiProviderType.OPENROUTER)
                                }
                            )

                            // OpenRouter Intelligent Multi-Model Slots & Paid Protection
                            Surface(
                                color = AyraGraphiteElevated.copy(alpha = 0.72f),
                                border = BorderStroke(1.dp, AyraCyanHighlight.copy(alpha = 0.35f)),
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("openrouter_model_routing_card")
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Text(
                                        text = "OpenRouter স্মার্ট মডেল ফেইলওভার ও সুরক্ষা",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = AyraCyanHighlight
                                    )
                                    val availablePool = settings.openRouterAvailableModels
                                    val freePool = settings.openRouterFreeModels
                                    DashboardLine("Primary মডেল", settings.openRouterModelId.ifBlank { "অনির্বাচিত" })
                                    DashboardLine("Secondary মডেল", settings.openRouterSecondaryModelId.ifBlank { "স্বয়ংক্রিয়" })
                                    DashboardLine("Backup মডেল", settings.openRouterBackupModelId.ifBlank { "স্বয়ংক্রিয় (:free)" })
                                    DashboardLine("উপলব্ধ Free মডেল", "${freePool.size}টি (মোট ${availablePool.size}টি)")

                                    if (availablePool.size > 1) {
                                        Text(
                                            text = "দ্রুত Secondary মডেল নির্বাচন:",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            availablePool.filter { it != settings.openRouterModelId }.take(6).forEachIndexed { idx, candidate ->
                                                FilterChip(
                                                    selected = settings.openRouterSecondaryModelId == candidate,
                                                    onClick = {
                                                        val nextBackup = settings.openRouterBackupModelId
                                                            .takeIf { it.isNotBlank() && it != candidate }
                                                            ?: freePool.firstOrNull { it != settings.openRouterModelId && it != candidate }.orEmpty()
                                                        onUpdateOpenRouterModelSlots(
                                                            settings.openRouterModelId,
                                                            candidate,
                                                            nextBackup
                                                        )
                                                    },
                                                    label = { Text("2nd: $candidate", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                                    modifier = Modifier.testTag("openrouter_secondary_chip_$idx")
                                                )
                                            }
                                        }

                                        val backupPool = freePool.ifEmpty { availablePool }
                                            .filter { it != settings.openRouterModelId && it != settings.openRouterSecondaryModelId }
                                        if (backupPool.isNotEmpty()) {
                                            Text(
                                                text = "দ্রুত Backup মডেল নির্বাচন (:free নিরাপদ ফলব্যাক):",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                backupPool.take(6).forEachIndexed { idx, candidate ->
                                                    FilterChip(
                                                        selected = settings.openRouterBackupModelId == candidate,
                                                        onClick = {
                                                            onUpdateOpenRouterModelSlots(
                                                                settings.openRouterModelId,
                                                                settings.openRouterSecondaryModelId,
                                                                candidate
                                                            )
                                                        },
                                                        label = { Text("3rd: $candidate", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                                        modifier = Modifier.testTag("openrouter_backup_chip_$idx")
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    SettingToggleRow(
                                        title = "Free মডেল ব্যর্থ হলে Paid মডেলে সুইচ অনুমোদন",
                                        subtitle = if (aiDiagnostics.openRouterHasPositiveBalance) {
                                            "অ্যাকাউন্টে ব্যালেন্স আছে। অনুমোদিত না হলে Paid মডেল ব্যবহার হবে না।"
                                        } else {
                                            "অ্যাকাউন্টে ব্যালেন্স পাওয়া যায়নি বা ০ — Paid মডেলে স্বয়ংক্রিয়ভাবে যাবে না।"
                                        },
                                        checked = settings.openRouterPaidSwitchApproved,
                                        onCheckedChange = onUpdateOpenRouterPaidSwitchApproved,
                                        testTag = "openrouter_paid_switch_toggle"
                                    )
                                }
                            }

                            HorizontalDivider(color = AyraGlassBorder)

                            // Active TTS Engine Switcher (Cartesia vs ElevenLabs)
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = "সক্রিয় ফিমেল ভয়েস ইঞ্জিন (TTS Engine)",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = AyraCyanHighlight
                                )
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TtsProviderType.entries.forEach { ttsType ->
                                        FilterChip(
                                            selected = settings.ttsProviderType == ttsType,
                                            onClick = { onUpdateTtsProviderType(ttsType) },
                                            label = { Text(ttsType.label) },
                                            modifier = Modifier.testTag("tts_engine_chip_${ttsType.name.lowercase()}")
                                        )
                                    }
                                }
                            }

                            HorizontalDivider(color = AyraGlassBorder)

                            // 2. Cartesia AI
                            ApiKeyConnectBlock(
                                title = "2. Cartesia AI (Voice & Cloning)",
                                placeholder = "sk_car_... (Cartesia API Key)",
                                inputValue = cartesiaApiKeyInput,
                                onInputChange = { cartesiaApiKeyInput = it },
                                maskedSavedKey = cartesiaKeyMasked,
                                isConnected = cartesiaConnected,
                                isChecking = cartesiaStatus is CartesiaStatus.Connecting,
                                statusDetail = when (cartesiaStatus) {
                                    is CartesiaStatus.Connected ->
                                        "সংযুক্ত • ${cartesiaStatus.voiceName} (${cartesiaStatus.ttsModelId.ifBlank { "auto" }})"
                                    is CartesiaStatus.Error -> cartesiaStatus.message
                                    CartesiaStatus.Connecting -> "ফিমেল ভয়েস ও TTS মডেল যাচাই চলছে..."
                                    CartesiaStatus.Unconfigured -> "সংযুক্ত নয় (অফলাইন ফিমেল TTS ব্যাকআপ)"
                                },
                                isError = cartesiaStatus is CartesiaStatus.Error,
                                docsUrl = "https://play.cartesia.ai/",
                                onOpenDocs = { url -> runCatching { uriHandler.openUri(url) } },
                                testTagPrefix = "cartesia_api",
                                onConnect = {
                                    val key = cartesiaApiKeyInput.trim()
                                    if (key.isNotBlank()) {
                                        onConnectCartesiaApi(key)
                                        cartesiaApiKeyInput = ""
                                    } else {
                                        onReconnectCartesiaApi()
                                    }
                                },
                                onDisconnect = {
                                    cartesiaApiKeyInput = ""
                                    onDisconnectCartesiaApi()
                                }
                            )

                            HorizontalDivider(color = AyraGlassBorder)

                            // 3. ElevenLabs AI
                            ApiKeyConnectBlock(
                                title = "3. ElevenLabs Voice AI",
                                placeholder = "sk_... (ElevenLabs API Key)",
                                inputValue = elevenLabsApiKeyInput,
                                onInputChange = { elevenLabsApiKeyInput = it },
                                maskedSavedKey = elevenLabsKeyMasked,
                                isConnected = elevenLabsConnected,
                                isChecking = elevenLabsStatus is ElevenLabsStatus.Connecting,
                                statusDetail = when (elevenLabsStatus) {
                                    is ElevenLabsStatus.Connected ->
                                        "সংযুক্ত • ${elevenLabsStatus.voiceName} • ${elevenLabsStatus.usageText}"
                                    is ElevenLabsStatus.Error -> elevenLabsStatus.message
                                    ElevenLabsStatus.Connecting -> "ElevenLabs ভয়েস ও কোটা যাচাই চলছে..."
                                    ElevenLabsStatus.Unconfigured -> "সংযুক্ত নয় (ইচ্ছা করলে ElevenLabs Key যোগ করুন)"
                                },
                                isError = elevenLabsStatus is ElevenLabsStatus.Error,
                                docsUrl = ElevenLabsTtsClient.API_KEY_DOCS_URL,
                                onOpenDocs = { url -> runCatching { uriHandler.openUri(url) } },
                                testTagPrefix = "elevenlabs_api",
                                onConnect = {
                                    val key = elevenLabsApiKeyInput.trim()
                                    if (key.isNotBlank()) {
                                        onConnectElevenLabsApi(key)
                                        elevenLabsApiKeyInput = ""
                                    } else {
                                        onReconnectElevenLabsApi()
                                    }
                                },
                                onDisconnect = {
                                    elevenLabsApiKeyInput = ""
                                    onDisconnectElevenLabsApi()
                                }
                            )

                            if (elevenLabsConnected || elevenLabsVoices.isNotEmpty()) {
                                Surface(
                                    color = AyraGraphiteElevated.copy(alpha = 0.72f),
                                    border = BorderStroke(1.dp, AyraGlassBorder),
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            text = "ElevenLabs ব্যবহার: ${elevenLabsSubscription.summaryBn()}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = AyraCyanHighlight
                                        )
                                        if (elevenLabsVoices.isNotEmpty()) {
                                            Text(
                                                text = "ElevenLabs ফিমেল ভয়েস:",
                                                style = MaterialTheme.typography.labelMedium
                                            )
                                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                elevenLabsVoices.take(8).forEachIndexed { idx, voice ->
                                                    FilterChip(
                                                        selected = settings.elevenLabsVoiceId == voice.voiceId,
                                                        onClick = { onSelectElevenLabsVoice(voice) },
                                                        label = { Text(voice.name) },
                                                        modifier = Modifier.testTag("elevenlabs_voice_chip_$idx")
                                                    )
                                                }
                                            }
                                        }
                                        Button(
                                            onClick = { onPreviewElevenLabsVoice(settings.elevenLabsVoiceId.ifBlank { null }) },
                                            colors = ButtonDefaults.buttonColors(containerColor = AyraVioletDeep),
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("preview_elevenlabs_voice_button")
                                        ) {
                                            Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("ElevenLabs ভয়েস প্রিভিউ")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // 1. Cartesia Sonic AI Female Voice Settings
                item {
                    AyraGlassCard(cornerRadius = 20.dp, borderColor = AyraGlassBorder) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.GraphicEq, contentDescription = null, tint = AyraCyanHighlight)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Cartesia Sonic AI ফিমেল ভয়েস",
                                    style = MaterialTheme.typography.titleMedium
                                )
                            }

                            val (cartesiaBadgeText, cartesiaBadgeColor) = when (cartesiaStatus) {
                                is CartesiaStatus.Connected ->
                                    "সংযুক্ত • সক্রিয় ভয়েস: ${settings.effectiveCartesiaVoiceName().ifBlank { cartesiaStatus.voiceName }}" to AyraSuccess
                                is CartesiaStatus.Connecting ->
                                    "Cartesia AI সংযোগ পরীক্ষা চলছে..." to AyraCyanHighlight
                                is CartesiaStatus.Unconfigured ->
                                    "Cartesia API কী কনফিগার করা নেই (অফলাইন ফিমেল ভয়েস ব্যাকআপ সক্রিয়)" to AyraWarning
                                is CartesiaStatus.Error ->
                                    cartesiaStatus.message to AyraError
                            }

                            Surface(
                                color = cartesiaBadgeColor.copy(alpha = 0.14f),
                                border = BorderStroke(1.dp, cartesiaBadgeColor.copy(alpha = 0.45f)),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("cartesia_status_badge")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    if (cartesiaStatus is CartesiaStatus.Connected) {
                                        Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = AyraSuccess, modifier = Modifier.size(18.dp))
                                    }
                                    Text(
                                        text = cartesiaBadgeText,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = cartesiaBadgeColor
                                    )
                                }
                            }

                            if (settings.isCustomVoiceActive && settings.customVoiceId.isNotBlank()) {
                                Surface(
                                    color = AyraMetallicPurple.copy(alpha = 0.16f),
                                    border = BorderStroke(1.dp, AyraMetallicPurple.copy(alpha = 0.5f)),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "কাস্টম ভয়েস সক্রিয়",
                                                style = MaterialTheme.typography.labelLarge,
                                                color = AyraCyanHighlight
                                            )
                                            Text(
                                                text = settings.customVoiceName.ifBlank { settings.customVoiceId },
                                                style = MaterialTheme.typography.bodySmall
                                            )
                                        }
                                        OutlinedButton(
                                            onClick = onResetToDefaultVoice,
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier.testTag("reset_default_voice_button")
                                        ) {
                                            Icon(Icons.Filled.RestartAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text("Reset to Default Voice")
                                        }
                                    }
                                }
                            }

                            Row(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                OutlinedButton(
                                    onClick = onVerifyCartesia,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("verify_cartesia_button")
                                ) {
                                    Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("সংযোগ পরীক্ষা")
                                }

                                Button(
                                    onClick = onPreviewFemaleVoice,
                                    colors = ButtonDefaults.buttonColors(containerColor = AyraVioletDeep),
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("preview_female_voice_button")
                                ) {
                                    Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("ভয়েস টেস্ট")
                                }
                            }

                            val activeCartesiaModels = cartesiaDetectedModels.ifEmpty { settings.cartesiaAvailableTtsModels }
                            if (activeCartesiaModels.isNotEmpty()) {
                                Text(
                                    text = "সনাক্তকৃত Cartesia TTS মডেল",
                                    style = MaterialTheme.typography.labelLarge
                                )
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    activeCartesiaModels.forEachIndexed { idx, modelId ->
                                        FilterChip(
                                            selected = settings.cartesiaTtsModelId == modelId,
                                            onClick = { onSelectCartesiaTtsModel(modelId) },
                                            label = { Text(modelId) },
                                            modifier = Modifier.testTag("cartesia_tts_model_chip_$idx")
                                        )
                                    }
                                }
                            }

                            if (cartesiaFemaleVoices.isNotEmpty()) {
                                Text(
                                    text = "Cartesia ফিমেল ভয়েস নির্বাচন করুন",
                                    style = MaterialTheme.typography.labelLarge
                                )
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    cartesiaFemaleVoices.take(8).forEachIndexed { idx, voice ->
                                        val selected = !settings.isCustomVoiceActive &&
                                            settings.cartesiaDefaultVoiceId == voice.voiceId
                                        FilterChip(
                                            selected = selected,
                                            onClick = { onSelectCartesiaVoice(voice) },
                                            label = { Text(voice.name) },
                                            modifier = Modifier.testTag("cartesia_voice_chip_$idx")
                                        )
                                    }
                                }
                            }

                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = String.format(Locale.US, "কথার গতি: %.2fx", settings.voiceSpeed),
                                    style = MaterialTheme.typography.labelLarge
                                )
                                Slider(
                                    value = settings.voiceSpeed,
                                    onValueChange = onUpdateVoiceSpeed,
                                    valueRange = 0.75f..1.25f,
                                    steps = 4,
                                    modifier = Modifier.testTag("voice_speed_slider")
                                )
                            }

                            val backupStatusText = when (nativeFemaleStatus) {
                                is NativeFemaleTtsStatus.Checking ->
                                    "অফলাইন ফিমেল বাংলা ভয়েস যাচাই হচ্ছে..."
                                is NativeFemaleTtsStatus.Available ->
                                    "অফলাইন ব্যাকআপ প্রস্তুত: ${nativeFemaleStatus.label}"
                                is NativeFemaleTtsStatus.NoFemaleVoiceFound ->
                                    "সতর্কতা: ডিভাইসে বাংলা ফিমেল TTS ভয়েস পাওয়া যায়নি (পুরুষ কণ্ঠ কখনোই ব্যবহার হবে না)"
                                is NativeFemaleTtsStatus.EngineUnavailable ->
                                    "ডিভাইস TTS ইঞ্জিন চালু নেই"
                            }
                            Surface(
                                color = AyraGraphiteElevated,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = backupStatusText,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (nativeFemaleStatus is NativeFemaleTtsStatus.Available) AyraCyanHighlight else AyraWarning,
                                    modifier = Modifier.padding(10.dp)
                                )
                            }

                            if (availableFemaleBackupVoices.isNotEmpty()) {
                                Text(
                                    text = "অফলাইন ফিমেল ব্যাকআপ ভয়েস",
                                    style = MaterialTheme.typography.labelLarge
                                )
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FilterChip(
                                        selected = settings.preferredVoiceName.isBlank(),
                                        onClick = { onUpdatePreferredBackupVoice("") },
                                        label = { Text("স্বয়ংক্রিয় ফিমেল") },
                                        modifier = Modifier.testTag("voice_chip_default")
                                    )
                                    availableFemaleBackupVoices.take(6).forEachIndexed { idx, voice ->
                                        FilterChip(
                                            selected = settings.preferredVoiceName == voice.name,
                                            onClick = { onUpdatePreferredBackupVoice(voice.name) },
                                            label = { Text(voice.label) },
                                            modifier = Modifier.testTag("voice_chip_$idx")
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // 2. Custom Voice Cloning ("ভয়েস ক্লোন")
                item {
                    AyraGlassCard(
                        cornerRadius = 20.dp,
                        borderColor = AyraMetallicPurple.copy(alpha = 0.5f),
                        modifier = Modifier.testTag("voice_clone_card")
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.RecordVoiceOver, contentDescription = null, tint = AyraCyanHighlight)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "ভয়েস ক্লোন (কাস্টম ভয়েস)",
                                    style = MaterialTheme.typography.titleMedium
                                )
                            }

                            Text(
                                text = "পদ্ধতি ১ — রেকর্ড বা অডিও আপলোড: শান্ত, শব্দহীন পরিবেশে ৫–৩০ সেকেন্ডের পরিষ্কার একজনের কথা দিন।",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            val isRecording = voiceCloneClipState is VoiceCloneClipState.Recording
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Button(
                                    onClick = {
                                        if (isRecording) onStopCloneRecording() else onStartCloneRecording()
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (isRecording) AyraError else AyraVioletDeep
                                    ),
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("clone_record_voice_button")
                                ) {
                                    Icon(
                                        imageVector = if (isRecording) Icons.Filled.Stop else Icons.Filled.Mic,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        if (isRecording) {
                                            "থামান (${(voiceCloneClipState as VoiceCloneClipState.Recording).elapsedSeconds}সে.)"
                                        } else {
                                            "Record Voice"
                                        }
                                    )
                                }

                                OutlinedButton(
                                    onClick = { audioPickerLauncher.launch(arrayOf("audio/*")) },
                                    enabled = !isRecording,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("clone_upload_audio_button")
                                ) {
                                    Icon(Icons.Filled.AudioFile, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Upload Audio")
                                }
                            }

                            when (voiceCloneClipState) {
                                is VoiceCloneClipState.Recording -> {
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(
                                            text = "রেকর্ডিং চলছে: ${voiceCloneClipState.elapsedSeconds} / ৩০ সেকেন্ড (কমপক্ষে ৫ সেকেন্ড বলুন)",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = AyraCyanHighlight
                                        )
                                        LinearProgressIndicator(
                                            progress = { voiceCloneClipState.level.coerceIn(0.05f, 1f) },
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    }
                                }
                                is VoiceCloneClipState.Ready -> {
                                    Surface(
                                        color = AyraGraphiteElevated,
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(10.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = voiceCloneClipState.displayName,
                                                    style = MaterialTheme.typography.bodySmall
                                                )
                                                if (voiceCloneClipState.durationSeconds < 5) {
                                                    Text(
                                                        text = "ক্লোন করার জন্য অন্তত ৫ সেকেন্ড অডিও প্রয়োজন।",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = AyraWarning
                                                    )
                                                }
                                            }
                                            OutlinedButton(
                                                onClick = onToggleCloneClipPreview,
                                                shape = RoundedCornerShape(10.dp),
                                                modifier = Modifier.testTag("clone_audio_preview_button")
                                            ) {
                                                Icon(
                                                    imageVector = if (voiceCloneClipState.isPreviewPlaying) Icons.Filled.Stop else Icons.Filled.PlayArrow,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text(if (voiceCloneClipState.isPreviewPlaying) "থামান" else "Audio Preview")
                                            }
                                        }
                                    }
                                }
                                is VoiceCloneClipState.Error -> {
                                    Text(
                                        text = voiceCloneClipState.message,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = AyraError
                                    )
                                }
                                VoiceCloneClipState.Idle -> Unit
                            }

                            OutlinedTextField(
                                value = cloneVoiceNameDraft,
                                onValueChange = { cloneVoiceNameDraft = it },
                                label = { Text("ক্লোন ভয়েসের নাম") },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("clone_voice_name_input")
                            )

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Checkbox(
                                    checked = consentChecked,
                                    onCheckedChange = { consentChecked = it },
                                    modifier = Modifier.testTag("clone_consent_checkbox")
                                )
                                Text(
                                    text = "আমি নিশ্চিত করছি এটি আমার নিজের ভয়েস বা ক্লোন করার অনুমতি আমার আছে।",
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.weight(1f)
                                )
                            }

                            val canCreateClone = consentChecked &&
                                voiceCloneClipState is VoiceCloneClipState.Ready &&
                                voiceCloneUiState !is VoiceCloneUiState.Processing

                            Row(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Button(
                                    onClick = { onCreateVoiceClone(cloneVoiceNameDraft) },
                                    enabled = canCreateClone,
                                    colors = ButtonDefaults.buttonColors(containerColor = AyraSapphireBlue),
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("create_voice_clone_button")
                                ) {
                                    Text("Create Voice Clone")
                                }

                                OutlinedButton(
                                    onClick = {
                                        consentChecked = false
                                        onCancelCloneFlow()
                                    },
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.testTag("cancel_voice_clone_button")
                                ) {
                                    Text("Cancel")
                                }
                            }

                            HorizontalDivider(color = AyraGlassBorder)

                            // Method B — Private Voice ID
                            Text(
                                text = "পদ্ধতি ২ — Private Voice ID",
                                style = MaterialTheme.typography.labelLarge,
                                color = AyraCyanHighlight
                            )
                            OutlinedTextField(
                                value = privateVoiceIdDraft,
                                onValueChange = { privateVoiceIdDraft = it },
                                label = { Text("Private Voice ID") },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("private_voice_id_input")
                            )
                            OutlinedButton(
                                onClick = { onVerifyPrivateVoiceId(privateVoiceIdDraft) },
                                enabled = privateVoiceIdDraft.isNotBlank() && voiceCloneUiState !is VoiceCloneUiState.Processing,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("verify_private_voice_button")
                            ) {
                                Icon(Icons.Filled.VerifiedUser, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Verify Voice")
                            }

                            // Clone / Verify Result Panel
                            when (voiceCloneUiState) {
                                is VoiceCloneUiState.Processing -> {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                        Text(voiceCloneUiState.message, style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                                is VoiceCloneUiState.Error -> {
                                    Surface(
                                        color = AyraError.copy(alpha = 0.14f),
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = voiceCloneUiState.message,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = AyraError,
                                            modifier = Modifier.padding(10.dp)
                                        )
                                    }
                                }
                                is VoiceCloneUiState.Ready -> {
                                    val readyVoice = voiceCloneUiState.voice
                                    Surface(
                                        color = AyraSuccess.copy(alpha = 0.14f),
                                        border = BorderStroke(1.dp, AyraSuccess.copy(alpha = 0.5f)),
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("voice_clone_ready_box")
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(12.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Text(
                                                text = voiceCloneUiState.statusText,
                                                style = MaterialTheme.typography.labelLarge,
                                                color = AyraSuccess
                                            )
                                            Text(
                                                text = "ID: ${readyVoice.voiceId}",
                                                style = MaterialTheme.typography.bodySmall
                                            )
                                            FlowRow(
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                verticalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                OutlinedButton(
                                                    onClick = { onPreviewSpecificCartesiaVoice(readyVoice.voiceId, true) },
                                                    modifier = Modifier.testTag("preview_cloned_voice_button")
                                                ) {
                                                    Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                                    Spacer(modifier = Modifier.width(4.dp))
                                                    Text("Preview Voice")
                                                }
                                                if (!voiceCloneUiState.fromCloning) {
                                                    OutlinedButton(
                                                        onClick = { onSaveAndUseCustomVoice(readyVoice, false) },
                                                        modifier = Modifier.testTag("save_private_voice_button")
                                                    ) {
                                                        Text("Save Voice")
                                                    }
                                                }
                                                Button(
                                                    onClick = { onSaveAndUseCustomVoice(readyVoice, true) },
                                                    colors = ButtonDefaults.buttonColors(containerColor = AyraVioletDeep),
                                                    modifier = Modifier.testTag("use_custom_voice_button")
                                                ) {
                                                    Text("Use This Voice")
                                                }
                                            }
                                        }
                                    }
                                }
                                VoiceCloneUiState.Idle -> {
                                    if (settings.customVoiceId.isNotBlank() && !settings.isCustomVoiceActive) {
                                        OutlinedButton(
                                            onClick = {
                                                onSaveAndUseCustomVoice(
                                                    CartesiaVoiceInfo(
                                                        voiceId = settings.customVoiceId,
                                                        name = settings.customVoiceName.ifBlank { "Custom Voice" },
                                                        gender = "",
                                                        language = "bn"
                                                    ),
                                                    true
                                                )
                                            },
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text("সংরক্ষিত কাস্টম ভয়েস চালু করুন (${settings.customVoiceName.ifBlank { settings.customVoiceId }})")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // 3. Screen Reading & On-device OCR Status
                item {
                    AyraGlassCard(cornerRadius = 20.dp, borderColor = AyraGlassBorder) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.ScreenshotMonitor, contentDescription = null, tint = AyraCyanHighlight)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "স্ক্রিন বোঝা ও অন-ডিভাইস OCR",
                                    style = MaterialTheme.typography.titleMedium
                                )
                            }
                            Text(
                                text = "অবস্থা: ${if (isScreenCaptureActive) "চালু ($screenCaptureStatusText)" else "বন্ধ"}। পাসওয়ার্ড, OTP ও ব্যাংকিং স্ক্রিন কখনোই পড়া হয় না।",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Button(
                                onClick = {
                                    if (isScreenCaptureActive) onStopScreenCapture() else onStartScreenCapture()
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (isScreenCaptureActive) AyraError else AyraSapphireBlue
                                ),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("settings_screen_capture_button")
                            ) {
                                Text(if (isScreenCaptureActive) "স্ক্রিন ক্যাপচার বন্ধ করুন" else "স্ক্রিন ক্যাপচার চালু করুন")
                            }
                        }
                    }
                }

                // 4. Permanent Language Status (বাংলা স্থায়ী ভাষা)
                item {
                    AyraGlassCard(cornerRadius = 20.dp, borderColor = AyraGlassBorder) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.Language, contentDescription = null, tint = AyraCyanHighlight)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "উত্তরের ভাষা",
                                    style = MaterialTheme.typography.titleMedium
                                )
                            }
                            Surface(
                                color = AyraCyanHighlight.copy(alpha = 0.14f),
                                border = BorderStroke(1.dp, AyraCyanHighlight.copy(alpha = 0.45f)),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text(
                                    text = "বাংলা (স্থায়ী ডিফল্ট)",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = AyraCyanHighlight,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                )
                            }
                            Text(
                                text = "আপনি বাংলা, বাংলিশ বা ইংরেজি যেকোনো ভাষায় কথা বলতে পারবেন — তবে AYRA AI সবসময় বাংলায় কথা বলবে এবং বাংলায় উত্তর দেবে।",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                // 5. User Name
                item {
                    AyraGlassCard(cornerRadius = 20.dp, borderColor = AyraGlassBorder) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.Person, contentDescription = null, tint = AyraMetallicPurple)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "আপনার নাম",
                                    style = MaterialTheme.typography.titleMedium
                                )
                            }
                            OutlinedTextField(
                                value = nameDraft,
                                onValueChange = { nameDraft = it },
                                label = { Text("AYRA আপনাকে কী নামে ডাকবে?") },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("preferred_name_input")
                            )
                            Button(
                                onClick = { onUpdatePreferredName(nameDraft) },
                                colors = ButtonDefaults.buttonColors(containerColor = AyraVioletDeep),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.testTag("save_preferred_name_button")
                            ) {
                                Text("নাম সংরক্ষণ করুন")
                            }
                        }
                    }
                }

                // 6. Voice, Greeting & Session Floating Orb
                item {
                    AyraGlassCard(cornerRadius = 20.dp, borderColor = AyraGlassBorder) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.RecordVoiceOver, contentDescription = null, tint = AyraMetallicPurple)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "ভয়েস ও সেশন",
                                    style = MaterialTheme.typography.titleMedium
                                )
                            }

                            SettingToggleRow(
                                title = "ভয়েসে উত্তর শুনুন",
                                subtitle = "AYRA-এর উত্তরগুলো স্বয়ংক্রিয়ভাবে ফিমেল ভয়েসে পড়ে শোনাবে।",
                                checked = settings.autoSpeakResponses,
                                onCheckedChange = onUpdateAutoSpeak,
                                testTag = "auto_speak_switch"
                            )

                            SettingToggleRow(
                                title = "সেশনের শুরুতে শুভেচ্ছা",
                                subtitle = "অ্যাপ, শর্টকাট বা অর্ভ থেকে সেশন শুরু হলে নাম ধরে স্বাগত জানাবে।",
                                checked = settings.greetingEnabled,
                                onCheckedChange = onUpdateGreetingEnabled,
                                testTag = "greeting_enabled_switch"
                            )

                            SettingToggleRow(
                                title = "কথা বলুন নোটিফিকেশন ও ফ্লোটিং অর্ভ",
                                subtitle = "নোটিফিকেশন থেকে সরাসরি কথা বলুন এবং সক্রিয় সেশনে ভাসমান অর্ভ দেখান।",
                                checked = settings.floatingOrbEnabled,
                                onCheckedChange = onUpdateFloatingOrb,
                                testTag = "toggle_floating_orb"
                            )

                            SettingToggleRow(
                                title = "হোয়াটসঅ্যাপ দ্রুত পাঠানো",
                                subtitle = "ঐচ্ছিক: অ্যাক্সেসিবিলিটি চালু থাকলে কন্টাক্ট যাচাই করে মেসেজ পাঠাবে।",
                                checked = settings.trustedWhatsAppSend,
                                onCheckedChange = onUpdateTrustedWhatsAppSend,
                                testTag = "trusted_whatsapp_switch"
                            )
                        }
                    }
                }

                // (Legacy Multi-AI 6+Optional cards removed per Part 11: Settings UI strictly presents OpenRouter AI, Cartesia AI, and ElevenLabs)

                // 8. Smart Modes, Wake Word & Graceful Shutdown
                item {
                    AyraGlassCard(
                        cornerRadius = 20.dp,
                        borderColor = AyraMetallicPurple.copy(alpha = 0.45f),
                        modifier = Modifier.testTag("smart_modes_settings_card")
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.Hearing, contentDescription = null, tint = AyraMetallicPurple)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "স্মার্ট মোড, ওয়েক ওয়ার্ড ও নিয়ন্ত্রণ",
                                    style = MaterialTheme.typography.titleMedium
                                )
                            }

                            SettingToggleRow(
                                title = "নীরব মোড (Silent Mode)",
                                subtitle = "সক্রিয় থাকলে AYRA নিজে থেকে অপ্রয়োজনীয় কথা বলবে না; সরাসরি ডাকলে সাড়া দেবে।",
                                checked = settings.silentModeEnabled,
                                onCheckedChange = onUpdateSilentMode,
                                testTag = "silent_mode_switch"
                            )

                            SettingToggleRow(
                                title = "প্রোঅ্যাক্টিভ স্ক্রিন ও নোটিফিকেশন সচেতনতা",
                                subtitle = "সতর্ক: অন্য অ্যাপে ১২ সেকেন্ড স্থির থাকলে বা গুরুত্বপূর্ণ নোটিফিকেশনে সাহায্যের প্রস্তাব দেয় (OTP/ব্যাংক ছাড়া)।",
                                checked = settings.proactiveScreenAwarenessEnabled,
                                onCheckedChange = onUpdateProactiveScreenAwareness,
                                testTag = "proactive_mode_switch"
                            )

                            SettingToggleRow(
                                title = "নিরবচ্ছিন্ন অ্যাম্বিয়েন্ট লিসেনিং",
                                subtitle = "ফোরগ্রাউন্ড সার্ভিস চলাকালে হালকা VAD দিয়ে কথার শুরু বোঝার চেষ্টা করে।",
                                checked = settings.ambientListeningEnabled,
                                onCheckedChange = onUpdateAmbientListening,
                                testTag = "ambient_listening_switch"
                            )

                            SettingToggleRow(
                                title = "\"Hey AYRA\" ওয়েক ওয়ার্ড",
                                subtitle = "অ্যাপ বা ফ্লোটিং অর্ভ খোলা থাকলে \"Hey AYRA\" / \"হেই আয়রা\" ডাকে সাড়া দেয়।",
                                checked = settings.heyAyraWakeWordEnabled,
                                onCheckedChange = onUpdateHeyAyraWakeWord,
                                testTag = "hey_ayra_wake_switch"
                            )

                            HorizontalDivider(color = AyraGlassBorder)

                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = "কথার মাঝখানে থামানো (Interruption Policy)",
                                    style = MaterialTheme.typography.labelLarge
                                )
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    InterruptPolicy.entries.forEach { policy ->
                                        FilterChip(
                                            selected = settings.interruptPolicy == policy,
                                            onClick = { onUpdateInterruptPolicy(policy) },
                                            label = { Text(policy.label) },
                                            modifier = Modifier.testTag("interrupt_policy_${policy.name.lowercase()}")
                                        )
                                    }
                                }
                            }

                            Surface(
                                color = AyraGraphiteElevated,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = "অবস্থা: ${ambientWakeState.statusLabel}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (ambientWakeState.isActive) AyraSuccess else AyraCyanHighlight
                                    )
                                    Text(
                                        text = ambientWakeState.limitationDisclosure,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            Row(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                OutlinedButton(
                                    onClick = onEnterSleepMode,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("settings_sleep_button")
                                ) {
                                    Text("স্লিপ মোড")
                                }

                                Button(
                                    onClick = onPerformFullShutdown,
                                    colors = ButtonDefaults.buttonColors(containerColor = AyraError),
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("settings_full_shutdown_button")
                                ) {
                                    Icon(Icons.Filled.PowerSettingsNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("সম্পূর্ণ বন্ধ")
                                }
                            }
                        }
                    }
                }

                // 9. Call Capabilities & Nokia C30 Low-End Mode
                item {
                    AyraGlassCard(cornerRadius = 20.dp, borderColor = AyraGlassBorder) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.Call, contentDescription = null, tint = AyraCyanHighlight)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "কল নিয়ন্ত্রণ ও Nokia C30 লো-এন্ড মোড",
                                    style = MaterialTheme.typography.titleMedium
                                )
                            }

                            Text(
                                text = "• সরাসরি কল: ${if (callCapabilities.hasCallPhonePermission) "অনুমোদিত" else "অনুমতি নেই"}\n" +
                                    "• ইনকামিং কল রিসিভ API: ${if (callCapabilities.supportsAcceptRingingCallApi) { if (callCapabilities.hasAnswerCallsPermission) "প্রস্তুত" else "ANSWER_PHONE_CALLS অনুমতি প্রয়োজন" } else "এই অ্যান্ড্রয়েড সংস্করণে সমর্থিত নয়"}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            if (callCapabilities.cellularAiAudioLimitationReason.isNotBlank()) {
                                Text(
                                    text = callCapabilities.cellularAiAudioLimitationReason,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = AyraWarning
                                )
                            }

                            HorizontalDivider(color = AyraGlassBorder)

                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.Memory, contentDescription = null, tint = AyraMetallicPurple, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "ডিভাইস পারফরম্যান্স মোড (Nokia C30 / Android 11)",
                                    style = MaterialTheme.typography.labelLarge
                                )
                            }
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                LowEndModeOption.entries.forEach { mode ->
                                    FilterChip(
                                        selected = settings.lowEndModeOption == mode,
                                        onClick = { onUpdateLowEndMode(mode) },
                                        label = { Text(mode.label) },
                                        modifier = Modifier.testTag("low_end_mode_${mode.name.lowercase()}")
                                    )
                                }
                            }
                        }
                    }
                }

                // 10. About AYRA AI & Developer Contact
                item {
                    AyraGlassCard(cornerRadius = 20.dp, borderColor = AyraGlassBorder) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.Info, contentDescription = null, tint = AyraCyanHighlight)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "AYRA AI ও ডেভেলপার পরিচিতি",
                                    style = MaterialTheme.typography.titleMedium
                                )
                            }
                            Text(
                                text = "AYRA AI আপনার ব্যক্তিগত বাংলা ভয়েস অ্যাসিস্ট্যান্ট। এটি তৈরি করেছেন শাহী (বাংলাদেশ) — বাংলা, বাংলিশ ও ইংরেজি বুঝতে এবং আপনার ফোনের দৈনন্দিন কাজে সাহায্য করতে তৈরি।",
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Text(
                                text = "গোপনীয়তা: AYRA AI কখনো গোপনে অডিও রেকর্ড করে না এবং কেবল আপনার অনুমতি ও অনুরোধেই কাজ করে।",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Button(
                                onClick = onContactDeveloperWhatsApp,
                                colors = ButtonDefaults.buttonColors(containerColor = AyraSapphireBlue),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("contact_developer_whatsapp_button")
                            ) {
                                Icon(Icons.Filled.Chat, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("ডেভেলপারের সাথে WhatsApp (01796103936)")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DashboardLine(
    label: String,
    value: String,
    valueColor: Color = MaterialTheme.colorScheme.onSurface
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(end = 12.dp)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            color = valueColor
        )
    }
}

@Composable
private fun ApiKeyConnectBlock(
    title: String,
    placeholder: String,
    inputValue: String,
    onInputChange: (String) -> Unit,
    maskedSavedKey: String,
    isConnected: Boolean,
    isChecking: Boolean,
    statusDetail: String,
    isError: Boolean,
    docsUrl: String? = null,
    onOpenDocs: (String) -> Unit = {},
    testTagPrefix: String,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit
) {
    var keyVisible by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = title, style = MaterialTheme.typography.labelLarge)
            if (maskedSavedKey.isNotBlank()) {
                Text(
                    text = "সংরক্ষিত: $maskedSavedKey",
                    style = MaterialTheme.typography.labelSmall,
                    color = AyraCyanHighlight
                )
            }
        }

        Text(
            text = statusDetail,
            style = MaterialTheme.typography.bodySmall,
            color = when {
                isError -> AyraError
                isConnected -> AyraSuccess
                isChecking -> AyraCyanHighlight
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            }
        )

        OutlinedTextField(
            value = inputValue,
            onValueChange = onInputChange,
            label = { Text(placeholder) },
            singleLine = true,
            visualTransformation = if (keyVisible) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                IconButton(onClick = { keyVisible = !keyVisible }) {
                    Icon(
                        imageVector = if (keyVisible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                        contentDescription = if (keyVisible) "API Key লুকান" else "API Key দেখুন"
                    )
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .testTag("${testTagPrefix}_input")
        )

        if (!docsUrl.isNullOrBlank()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .clickable(role = Role.Button) { onOpenDocs(docsUrl) }
                    .padding(vertical = 2.dp)
                    .testTag("${testTagPrefix}_get_key_link"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Key,
                    contentDescription = null,
                    tint = AyraCyanHighlight,
                    modifier = Modifier.size(15.dp)
                )
                Text(
                    text = "Get API Key: $docsUrl",
                    style = MaterialTheme.typography.labelMedium.copy(
                        textDecoration = TextDecoration.Underline
                    ),
                    color = AyraCyanHighlight,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                    contentDescription = "$title API Key পেজ খুলুন",
                    tint = AyraCyanHighlight,
                    modifier = Modifier.size(15.dp)
                )
            }
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            val canConnectOrReconnect = !isChecking && (inputValue.isNotBlank() || maskedSavedKey.isNotBlank())
            Button(
                onClick = onConnect,
                enabled = canConnectOrReconnect,
                colors = ButtonDefaults.buttonColors(containerColor = AyraSapphireBlue),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .weight(1f)
                    .testTag("${testTagPrefix}_connect_button")
            ) {
                if (isChecking) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(modifier = Modifier.width(6.dp))
                }
                Text(
                    when {
                        isChecking -> "যাচাই হচ্ছে..."
                        inputValue.isNotBlank() -> "Save & Connect"
                        isConnected -> "Test Connection"
                        else -> "Connect"
                    }
                )
            }

            if (maskedSavedKey.isNotBlank() || isConnected) {
                OutlinedButton(
                    onClick = onDisconnect,
                    enabled = !isChecking,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.testTag("${testTagPrefix}_disconnect_button")
                ) {
                    Icon(Icons.Filled.LinkOff, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Disconnect")
                }
            }
        }
    }
}

private fun summarizeHealthStatus(status: ProviderHealthStatus, enabled: Boolean): String {
    if (!enabled) return "নিষ্ক্রিয়"
    return when (status) {
        ProviderHealthStatus.Unconfigured -> "সংযুক্ত নয়"
        ProviderHealthStatus.Checking -> "পরীক্ষা চলছে..."
        ProviderHealthStatus.Ready -> "প্রস্তুত (যাচাই করুন)"
        is ProviderHealthStatus.Connected -> "সংযুক্ত"
        is ProviderHealthStatus.Failed -> "ব্যর্থ"
    }
}

private fun formatDashboardTimestamp(timeMs: Long?): String {
    if (timeMs == null || timeMs <= 0L) return "এখনো পরীক্ষা হয়নি"
    return runCatching {
        SimpleDateFormat("dd MMM, hh:mm:ss a", Locale("bn", "BD")).format(Date(timeMs))
    }.getOrDefault("পরীক্ষিত")
}

@Composable
private fun SettingToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(modifier = Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}
