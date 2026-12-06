package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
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
import com.example.data.repository.AyraSettings
import com.example.data.repository.LowEndModeOption
import com.example.health.SubsystemHealthStatus
import com.example.health.SystemHealthReport
import com.example.session.VoiceCloneUiState
import com.example.ui.components.AyraGlassCard
import com.example.ui.components.AyraMidnightBackdrop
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
import com.example.voice.CartesiaStatus
import com.example.voice.CartesiaVoiceInfo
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
    optionalKeyMasked: String = "",
    cartesiaKeyMasked: String = "",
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
    onUpdatePrimaryAiProvider: (AiProviderType) -> Unit = {},
    onUpdateFallbackAiProvider: (AiProviderType?) -> Unit = {},
    onUpdateGroqEnabled: (Boolean) -> Unit = {},
    onUpdateGroqModelId: (String) -> Unit = {},
    onTestGeminiConnection: () -> Unit = {},
    onTestGroqConnection: () -> Unit = {},
    onUpdateSilentMode: (Boolean) -> Unit = {},
    onUpdateProactiveScreenAwareness: (Boolean) -> Unit = {},
    onUpdateAmbientListening: (Boolean) -> Unit = {},
    onUpdateHeyAyraWakeWord: (Boolean) -> Unit = {},
    onUpdateLowEndMode: (LowEndModeOption) -> Unit = {},
    onEnterSleepMode: () -> Unit = {},
    onPerformFullShutdown: () -> Unit = {},
    onContactDeveloperWhatsApp: () -> Unit,
    systemHealthReport: SystemHealthReport? = null,
    onRunSystemHealthCheck: (Boolean) -> Unit = {},
    onClearSystemDiagnostics: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    var nameDraft by remember(settings.userPreferredName) { mutableStateOf(settings.userPreferredName) }
    var cloneVoiceNameDraft by remember { mutableStateOf("আমার আয়রা ভয়েস") }
    var privateVoiceIdDraft by remember(settings.customVoiceId) { mutableStateOf(settings.customVoiceId) }
    var geminiApiKeyInput by remember { mutableStateOf("") }
    var groqApiKeyInput by remember { mutableStateOf("") }
    var optionalApiKeyInput by remember { mutableStateOf("") }
    var optionalPresetDraft by remember(settings.optionalProviderPreset) {
        mutableStateOf(settings.optionalProviderPreset)
    }
    var optionalProviderNameDraft by remember(settings.optionalProviderName, settings.optionalProviderPreset) {
        mutableStateOf(settings.effectiveOptionalProviderLabel())
    }
    var optionalBaseUrlDraft by remember(settings.optionalBaseUrl, settings.optionalProviderPreset) {
        mutableStateOf(settings.effectiveOptionalBaseUrl())
    }
    var optionalProtocolDraft by remember(settings.optionalProtocol) {
        mutableStateOf(settings.optionalProtocol)
    }
    var optionalManualModelDraft by remember(settings.optionalModelId) {
        mutableStateOf(settings.optionalModelId)
    }
    var optionalKeyVisible by remember { mutableStateOf(false) }
    var cartesiaApiKeyInput by remember { mutableStateOf("") }
    var groqModelDraft by remember(settings.groqModelId) { mutableStateOf(settings.groqModelId) }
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

                // 0A. System Status Dashboard (12-item API-first Live Overview)
                item {
                    val cartesiaTestedMs = (cartesiaStatus as? CartesiaStatus.Connected)?.testedAtMs
                    val latestTestMs = listOfNotNull(
                        aiDiagnostics.lastAiTestAt,
                        backendStatus.lastTestedAt,
                        cartesiaTestedMs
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
                    val geminiSummary = when (val g = aiDiagnostics.geminiHealth) {
                        ProviderHealthStatus.Unconfigured -> "সংযুক্ত নয়"
                        ProviderHealthStatus.Checking -> "পরীক্ষা চলছে..."
                        ProviderHealthStatus.Ready -> "প্রস্তুত (যাচাই করুন)"
                        is ProviderHealthStatus.Connected -> "সংযুক্ত"
                        is ProviderHealthStatus.Failed -> "ব্যর্থ"
                    }
                    val groqSummary = when (aiDiagnostics.groqHealth) {
                        ProviderHealthStatus.Unconfigured -> "সংযুক্ত নয়"
                        ProviderHealthStatus.Checking -> "পরীক্ষা চলছে..."
                        ProviderHealthStatus.Ready -> "প্রস্তুত (যাচাই করুন)"
                        is ProviderHealthStatus.Connected -> "সংযুক্ত"
                        is ProviderHealthStatus.Failed -> "ব্যর্থ"
                    }
                    val optionalSummary = when (aiDiagnostics.optionalHealth) {
                        ProviderHealthStatus.Unconfigured -> "সংযুক্ত নয়"
                        ProviderHealthStatus.Checking -> "পরীক্ষা চলছে..."
                        ProviderHealthStatus.Ready -> "প্রস্তুত (যাচাই করুন)"
                        is ProviderHealthStatus.Connected -> "সংযুক্ত (${settings.effectiveOptionalProviderLabel()})"
                        is ProviderHealthStatus.Failed -> "ব্যর্থ"
                    }
                    val cartesiaSummary = when (cartesiaStatus) {
                        CartesiaStatus.Unconfigured -> "সংযুক্ত নয়"
                        CartesiaStatus.Connecting -> "পরীক্ষা চলছে..."
                        is CartesiaStatus.Connected -> "সংযুক্ত"
                        is CartesiaStatus.Error -> "ব্যর্থ"
                    }
                    val sanitizedErrors = listOfNotNull(
                        aiDiagnostics.geminiLastError?.let { "Gemini: $it" },
                        aiDiagnostics.groqLastError?.let { "Groq: $it" },
                        aiDiagnostics.optionalLastError?.let { "Optional AI: $it" },
                        (cartesiaStatus as? CartesiaStatus.Error)?.message?.let { "Cartesia: $it" },
                        backendStatus.lastErrorMessage?.takeIf { backendStatus.cloudSyncEnabled }?.let { "Firebase: $it" }
                    ).joinToString(" | ")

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
                            DashboardLine("Dedicated Gemini", geminiSummary)
                            DashboardLine("Gemini মডেল", settings.effectiveGeminiModelLabel())
                            DashboardLine("Dedicated Groq", groqSummary)
                            DashboardLine("Groq মডেল", settings.effectiveGroqModelLabel())
                            DashboardLine("Optional AI", optionalSummary)
                            DashboardLine(
                                "Optional মডেল",
                                "${settings.effectiveOptionalModelLabel()} (${settings.optionalProtocol.label})"
                            )
                            DashboardLine("Primary AI", settings.primaryAiProvider.label)
                            DashboardLine("Fallback AI", settings.fallbackAiProvider?.label ?: "বন্ধ")
                            DashboardLine("Cartesia", cartesiaSummary)
                            DashboardLine("ফিমেল ভয়েস", settings.effectiveCartesiaVoiceName().ifBlank { "নির্বাচিত নয়" })
                            DashboardLine("TTS মডেল", settings.cartesiaTtsModelId.ifBlank { "নির্বাচিত নয়" })
                            DashboardLine("শেষ পরীক্ষা", formatDashboardTimestamp(latestTestMs))
                            DashboardLine(
                                label = "ত্রুটি তথ্য",
                                value = sanitizedErrors.ifBlank { "কোনো ত্রুটি নেই" },
                                valueColor = if (sanitizedErrors.isNotBlank()) AyraError else AyraSuccess
                            )
                        }
                    }
                }

                // 0A-2. Automatic 18-Point System Health Monitor & Safe Error Logs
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
                                text = "মাইক্রোফোন, STT, AI রাউটার, Cartesia/ফিমেল TTS, Firebase, DNS, অ্যাক্সেসিবিলিটি ও ব্যাটারি স্ট্যাটাস একসাথে পরীক্ষা করে (API Key কখনোই লগে দেখানো হয় না)।",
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

                // 0C. API Connect Hub (User-supplied Keys via Android Keystore AES-GCM)
                item {
                    val geminiConnected = aiDiagnostics.geminiHealth is ProviderHealthStatus.Connected
                    val groqConnected = aiDiagnostics.groqHealth is ProviderHealthStatus.Connected
                    val optionalConnected = aiDiagnostics.optionalHealth is ProviderHealthStatus.Connected
                    val optionalChecking = aiDiagnostics.optionalHealth is ProviderHealthStatus.Checking
                    val cartesiaConnected = cartesiaStatus is CartesiaStatus.Connected

                    AyraGlassCard(
                        cornerRadius = 20.dp,
                        borderColor = AyraMetallicPurple.copy(alpha = 0.55f),
                        modifier = Modifier.testTag("api_connect_card")
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.Key, contentDescription = null, tint = AyraCyanHighlight)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "API Connect (সুরক্ষিত লোকাল কী স্টোর)",
                                    style = MaterialTheme.typography.titleMedium
                                )
                            }
                            Text(
                                text = "আপনার নিজস্ব API Key দিন। সব কী কেবল এই ডিভাইসে Android Keystore AES-256-GCM দ্বারা এনক্রিপ্টেড অবস্থায় সংরক্ষিত থাকে।",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            ApiKeyConnectBlock(
                                title = "Google Gemini API (Dedicated)",
                                placeholder = "AIza... (Gemini API Key)",
                                inputValue = geminiApiKeyInput,
                                onInputChange = { geminiApiKeyInput = it },
                                maskedSavedKey = geminiKeyMasked,
                                isConnected = geminiConnected,
                                isChecking = aiDiagnostics.geminiHealth is ProviderHealthStatus.Checking,
                                statusDetail = when (val st = aiDiagnostics.geminiHealth) {
                                    is ProviderHealthStatus.Connected -> st.detail
                                    is ProviderHealthStatus.Failed -> st.error
                                    ProviderHealthStatus.Checking -> "মডেল যাচাই চলছে..."
                                    ProviderHealthStatus.Ready -> "কী সংরক্ষিত — পরীক্ষা করুন"
                                    ProviderHealthStatus.Unconfigured -> "সংযুক্ত নয়"
                                },
                                isError = aiDiagnostics.geminiHealth is ProviderHealthStatus.Failed,
                                testTagPrefix = "gemini_api",
                                onConnect = {
                                    val key = geminiApiKeyInput.trim()
                                    if (key.isNotBlank()) {
                                        onConnectGeminiApi(key)
                                        geminiApiKeyInput = ""
                                    } else {
                                        onReconnectGeminiApi()
                                    }
                                },
                                onDisconnect = {
                                    geminiApiKeyInput = ""
                                    onDisconnectGeminiApi()
                                }
                            )

                            HorizontalDivider(color = AyraGlassBorder)

                            ApiKeyConnectBlock(
                                title = "Groq Cloud API (Dedicated Official)",
                                placeholder = "gsk_... (Groq API Key)",
                                inputValue = groqApiKeyInput,
                                onInputChange = { groqApiKeyInput = it },
                                maskedSavedKey = groqKeyMasked,
                                isConnected = groqConnected,
                                isChecking = aiDiagnostics.groqHealth is ProviderHealthStatus.Checking,
                                statusDetail = when (val st = aiDiagnostics.groqHealth) {
                                    is ProviderHealthStatus.Connected -> st.detail
                                    is ProviderHealthStatus.Failed -> st.error
                                    ProviderHealthStatus.Checking -> "মডেল যাচাই চলছে..."
                                    ProviderHealthStatus.Ready -> "কী সংরক্ষিত — পরীক্ষা করুন"
                                    ProviderHealthStatus.Unconfigured -> "সংযুক্ত নয় (https://api.groq.com/openai/v1)"
                                },
                                isError = aiDiagnostics.groqHealth is ProviderHealthStatus.Failed,
                                testTagPrefix = "groq_api",
                                onConnect = {
                                    val key = groqApiKeyInput.trim()
                                    if (key.isNotBlank()) {
                                        onConnectGroqApi(key)
                                        groqApiKeyInput = ""
                                    } else {
                                        onReconnectGroqApi()
                                    }
                                },
                                onDisconnect = {
                                    groqApiKeyInput = ""
                                    onDisconnectGroqApi()
                                }
                            )

                            HorizontalDivider(color = AyraGlassBorder)

                            // Universal Optional AI (3rd Independent Provider Slot)
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Universal Optional AI (৩য় AI স্লট)",
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                    if (optionalKeyMasked.isNotBlank()) {
                                        Text(
                                            text = "সংরক্ষিত: $optionalKeyMasked",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = AyraCyanHighlight
                                        )
                                    }
                                }

                                val optionalStatusDetail = when (val st = aiDiagnostics.optionalHealth) {
                                    is ProviderHealthStatus.Connected -> st.detail
                                    is ProviderHealthStatus.Failed -> st.error
                                    ProviderHealthStatus.Checking -> "মডেল ও এন্ডপয়েন্ট যাচাই চলছে..."
                                    ProviderHealthStatus.Ready -> "কী সংরক্ষিত — পরীক্ষা করুন"
                                    ProviderHealthStatus.Unconfigured -> "ঐচ্ছিক — OpenAI, xAI Grok, OpenRouter, আরেকটি Gemini/Groq বা যেকোনো HTTPS Endpoint"
                                }
                                Text(
                                    text = optionalStatusDetail,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = when {
                                        aiDiagnostics.optionalHealth is ProviderHealthStatus.Failed -> AyraError
                                        optionalConnected -> AyraSuccess
                                        optionalChecking -> AyraCyanHighlight
                                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )

                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    OptionalProviderPreset.entries.forEach { preset ->
                                        FilterChip(
                                            selected = optionalPresetDraft == preset,
                                            onClick = {
                                                optionalPresetDraft = preset
                                                optionalProviderNameDraft = preset.label
                                                optionalProtocolDraft = preset.defaultProtocol
                                                if (!preset.requiresCustomUrl) {
                                                    optionalBaseUrlDraft = preset.defaultBaseUrl
                                                }
                                                onUpdateOptionalConfigDraft(
                                                    preset,
                                                    preset.label,
                                                    if (preset.requiresCustomUrl) optionalBaseUrlDraft else preset.defaultBaseUrl,
                                                    preset.defaultProtocol
                                                )
                                            },
                                            label = { Text(preset.label) },
                                            modifier = Modifier.testTag("optional_preset_${preset.name.lowercase()}")
                                        )
                                    }
                                }

                                OutlinedTextField(
                                    value = optionalProviderNameDraft,
                                    onValueChange = { optionalProviderNameDraft = it },
                                    label = { Text("Provider Name (যেমন: OpenAI / My Server)") },
                                    singleLine = true,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("optional_provider_name_input")
                                )

                                OutlinedTextField(
                                    value = optionalBaseUrlDraft,
                                    onValueChange = { optionalBaseUrlDraft = it },
                                    label = { Text("HTTPS Base URL") },
                                    singleLine = true,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("optional_base_url_input")
                                )

                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    OptionalAiProtocol.entries.forEach { proto ->
                                        FilterChip(
                                            selected = optionalProtocolDraft == proto,
                                            onClick = { optionalProtocolDraft = proto },
                                            label = { Text(proto.label) },
                                            modifier = Modifier.testTag("optional_protocol_${proto.name.lowercase()}")
                                        )
                                    }
                                }

                                OutlinedTextField(
                                    value = optionalApiKeyInput,
                                    onValueChange = { optionalApiKeyInput = it },
                                    label = { Text("Optional AI API Key") },
                                    singleLine = true,
                                    visualTransformation = if (optionalKeyVisible) {
                                        VisualTransformation.None
                                    } else {
                                        PasswordVisualTransformation()
                                    },
                                    trailingIcon = {
                                        IconButton(onClick = { optionalKeyVisible = !optionalKeyVisible }) {
                                            Icon(
                                                imageVector = if (optionalKeyVisible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                                contentDescription = if (optionalKeyVisible) "API Key লুকান" else "API Key দেখুন"
                                            )
                                        }
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("optional_api_input")
                                )

                                OutlinedTextField(
                                    value = optionalManualModelDraft,
                                    onValueChange = { optionalManualModelDraft = it },
                                    label = { Text("Manual Model ID (যদি endpoint /models না দেয়)") },
                                    singleLine = true,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("optional_manual_model_input")
                                )

                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    val canConnectOptional = !optionalChecking &&
                                        (optionalApiKeyInput.isNotBlank() || optionalKeyMasked.isNotBlank()) &&
                                        optionalBaseUrlDraft.isNotBlank()
                                    Button(
                                        onClick = {
                                            val key = optionalApiKeyInput.trim()
                                            if (key.isNotBlank()) {
                                                onConnectOptionalAiApi(
                                                    key,
                                                    optionalPresetDraft,
                                                    optionalProviderNameDraft,
                                                    optionalBaseUrlDraft,
                                                    optionalProtocolDraft,
                                                    optionalManualModelDraft
                                                )
                                                optionalApiKeyInput = ""
                                            } else {
                                                onReconnectOptionalAiApi(
                                                    optionalPresetDraft,
                                                    optionalProviderNameDraft,
                                                    optionalBaseUrlDraft,
                                                    optionalProtocolDraft,
                                                    optionalManualModelDraft
                                                )
                                            }
                                        },
                                        enabled = canConnectOptional,
                                        colors = ButtonDefaults.buttonColors(containerColor = AyraSapphireBlue),
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("optional_api_connect_button")
                                    ) {
                                        if (optionalChecking) {
                                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                            Spacer(modifier = Modifier.width(6.dp))
                                        }
                                        Text(
                                            when {
                                                optionalChecking -> "যাচাই হচ্ছে..."
                                                optionalApiKeyInput.isNotBlank() -> "Connect"
                                                optionalConnected -> "Reconnect"
                                                else -> "Connect"
                                            }
                                        )
                                    }

                                    if (optionalKeyMasked.isNotBlank() || optionalConnected) {
                                        OutlinedButton(
                                            onClick = {
                                                optionalApiKeyInput = ""
                                                onDisconnectOptionalAiApi()
                                            },
                                            enabled = !optionalChecking,
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier.testTag("optional_api_disconnect_button")
                                        ) {
                                            Icon(Icons.Filled.LinkOff, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text("Disconnect")
                                        }
                                    }
                                }
                            }

                            HorizontalDivider(color = AyraGlassBorder)

                            ApiKeyConnectBlock(
                                title = "Cartesia Voice API",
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

                // 7. 3-Slot Unified AI Engine (Dedicated Gemini + Dedicated Groq + Universal Optional AI)
                item {
                    AyraGlassCard(
                        cornerRadius = 20.dp,
                        borderColor = AyraCyanHighlight.copy(alpha = 0.45f),
                        modifier = Modifier.testTag("ai_provider_settings_card")
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.SmartToy, contentDescription = null, tint = AyraCyanHighlight)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "AI প্রোভাইডার (Gemini + Groq + Optional AI)",
                                    style = MaterialTheme.typography.titleMedium
                                )
                            }

                            Text(
                                text = "প্রাথমিক AI প্রোভাইডার",
                                style = MaterialTheme.typography.labelLarge
                            )
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                AiProviderType.entries.forEach { provider ->
                                    FilterChip(
                                        selected = settings.primaryAiProvider == provider,
                                        onClick = { onUpdatePrimaryAiProvider(provider) },
                                        label = { Text(provider.label) },
                                        modifier = Modifier.testTag("primary_provider_${provider.name.lowercase()}")
                                    )
                                }
                            }

                            Text(
                                text = "ব্যাকআপ (Failover) প্রোভাইডার",
                                style = MaterialTheme.typography.labelLarge
                            )
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(
                                    selected = settings.fallbackAiProvider == null,
                                    onClick = { onUpdateFallbackAiProvider(null) },
                                    label = { Text("বন্ধ") },
                                    modifier = Modifier.testTag("fallback_provider_none")
                                )
                                AiProviderType.entries.forEach { provider ->
                                    FilterChip(
                                        selected = settings.fallbackAiProvider == provider,
                                        onClick = { onUpdateFallbackAiProvider(provider) },
                                        label = { Text(provider.label) },
                                        modifier = Modifier.testTag("fallback_provider_${provider.name.lowercase()}")
                                    )
                                }
                            }

                            val geminiDetectedList = aiDiagnostics.detectedGeminiModels
                            val geminiFallbackIds = settings.geminiAvailableModels
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Google Gemini মডেল",
                                    style = MaterialTheme.typography.labelLarge
                                )
                                IconButton(
                                    onClick = onRefreshGeminiModels,
                                    modifier = Modifier.testTag("refresh_gemini_models_button")
                                ) {
                                    Icon(Icons.Filled.Refresh, contentDescription = "Gemini মডেল রিফ্রেশ করুন")
                                }
                            }
                            if (geminiDetectedList.isEmpty() && geminiFallbackIds.isEmpty()) {
                                Text(
                                    text = "কোনো Gemini মডেল এখনো সনাক্ত হয়নি। উপরের API Connect কার্ড থেকে Gemini API Key দিয়ে Connect চাপুন।",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (geminiDetectedList.isNotEmpty()) {
                                        geminiDetectedList.take(8).forEachIndexed { idx, model ->
                                            FilterChip(
                                                selected = settings.geminiModelId == model.id,
                                                onClick = { onSelectGeminiModel(model.id) },
                                                label = { Text(model.displayName) },
                                                modifier = Modifier.testTag("gemini_model_chip_$idx")
                                            )
                                        }
                                    } else {
                                        geminiFallbackIds.take(8).forEachIndexed { idx, modelId ->
                                            FilterChip(
                                                selected = settings.geminiModelId == modelId,
                                                onClick = { onSelectGeminiModel(modelId) },
                                                label = { Text(modelId) },
                                                modifier = Modifier.testTag("gemini_model_chip_$idx")
                                            )
                                        }
                                    }
                                }
                                val selectedInfo = geminiDetectedList.firstOrNull { it.id == settings.geminiModelId }
                                if (selectedInfo != null) {
                                    val caps = buildList {
                                        if (selectedInfo.supportsTextGeneration) add("Text")
                                        if (selectedInfo.supportsStreaming) add("Stream")
                                        if (selectedInfo.supportsJsonMode) add("JSON")
                                        if (selectedInfo.supportsVision) add("Vision")
                                    }.joinToString(" • ")
                                    Text(
                                        text = "নির্বাচিত: ${selectedInfo.id} ($caps)",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = AyraCyanHighlight
                                    )
                                }
                            }

                            val geminiText = when (val st = aiDiagnostics.geminiHealth) {
                                ProviderHealthStatus.Ready -> "Gemini: কী সংরক্ষিত — পরীক্ষা করুন"
                                ProviderHealthStatus.Checking -> "Gemini: পরীক্ষা চলছে..."
                                ProviderHealthStatus.Unconfigured -> "Gemini: API Key সংযুক্ত নেই"
                                is ProviderHealthStatus.Connected -> st.detail
                                is ProviderHealthStatus.Failed -> "Gemini ত্রুটি: ${st.error}"
                            }
                            Text(
                                text = geminiText,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (aiDiagnostics.geminiHealth is ProviderHealthStatus.Failed) AyraError else AyraCyanHighlight
                            )

                            OutlinedButton(
                                onClick = onTestGeminiConnection,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("test_gemini_connection_button")
                            ) {
                                Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Gemini সংযোগ পরীক্ষা")
                            }

                            HorizontalDivider(color = AyraGlassBorder)

                            SettingToggleRow(
                                title = "Groq Cloud চালু রাখুন",
                                subtitle = "API Connect-এ Groq API Key (gsk_...) যুক্ত থাকলে প্রাথমিক বা স্বয়ংক্রিয় ব্যাকআপ হিসেবে কাজ করবে।",
                                checked = settings.groqEnabled,
                                onCheckedChange = onUpdateGroqEnabled,
                                testTag = "grok_enabled_switch"
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Groq মডেল তালিকা",
                                    style = MaterialTheme.typography.labelLarge
                                )
                                IconButton(
                                    onClick = onRefreshGroqModels,
                                    modifier = Modifier.testTag("refresh_groq_models_button")
                                ) {
                                    Icon(Icons.Filled.Refresh, contentDescription = "Groq মডেল রিফ্রেশ করুন")
                                }
                            }

                            val groqDetected = aiDiagnostics.detectedGroqModels.ifEmpty { settings.groqAvailableModels }
                            if (groqDetected.isNotEmpty()) {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    groqDetected.take(8).forEachIndexed { idx, modelId ->
                                        FilterChip(
                                            selected = settings.groqModelId == modelId,
                                            onClick = {
                                                groqModelDraft = modelId
                                                onUpdateGroqModelId(modelId)
                                            },
                                            label = { Text(modelId) },
                                            modifier = Modifier.testTag("groq_model_chip_$idx")
                                        )
                                    }
                                }
                            } else {
                                Text(
                                    text = "Groq Connect করলে উপলব্ধ মডেলগুলো এখানে স্বয়ংক্রিয়ভাবে দেখাবে।",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                OutlinedTextField(
                                    value = groqModelDraft,
                                    onValueChange = { groqModelDraft = it },
                                    label = { Text("Groq Model ID (স্বয়ংক্রিয়/কাস্টম)") },
                                    singleLine = true,
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("groq_model_input")
                                )
                                Button(
                                    onClick = { onUpdateGroqModelId(groqModelDraft.trim()) },
                                    enabled = groqModelDraft.isNotBlank(),
                                    colors = ButtonDefaults.buttonColors(containerColor = AyraVioletDeep),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.testTag("save_groq_model_button")
                                ) {
                                    Text("সেট")
                                }
                            }

                            val groqStatusMsg = when (val st = aiDiagnostics.groqHealth) {
                                ProviderHealthStatus.Ready -> "Groq: কী সংরক্ষিত — পরীক্ষা করুন"
                                ProviderHealthStatus.Checking -> "Groq: সংযোগ পরীক্ষা চলছে..."
                                ProviderHealthStatus.Unconfigured -> "Groq: API Key সংযুক্ত নেই"
                                is ProviderHealthStatus.Connected -> st.detail
                                is ProviderHealthStatus.Failed -> "Groq ত্রুটি: ${st.error}"
                            }
                            Text(
                                text = groqStatusMsg,
                                style = MaterialTheme.typography.bodySmall,
                                color = when (aiDiagnostics.groqHealth) {
                                    is ProviderHealthStatus.Connected -> AyraSuccess
                                    is ProviderHealthStatus.Failed -> AyraError
                                    ProviderHealthStatus.Unconfigured -> AyraWarning
                                    else -> AyraCyanHighlight
                                }
                            )

                            OutlinedButton(
                                onClick = onTestGroqConnection,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("test_groq_connection_button")
                            ) {
                                Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Groq সংযোগ পরীক্ষা")
                            }

                            HorizontalDivider(color = AyraGlassBorder)

                            SettingToggleRow(
                                title = "Optional AI (${settings.effectiveOptionalProviderLabel()}) চালু রাখুন",
                                subtitle = "৩য় স্বাধীন AI স্লট — প্রাথমিক বা Failover হিসেবে ব্যবহার হবে।",
                                checked = settings.optionalEnabled,
                                onCheckedChange = onUpdateOptionalEnabled,
                                testTag = "optional_enabled_switch"
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Optional AI মডেল (${if (settings.optionalModelsApiSupported) "Auto / Selectable" else "Manual Model ID"})",
                                    style = MaterialTheme.typography.labelLarge
                                )
                                IconButton(
                                    onClick = onRefreshOptionalModels,
                                    modifier = Modifier.testTag("refresh_optional_models_button")
                                ) {
                                    Icon(Icons.Filled.Refresh, contentDescription = "Optional AI মডেল রিফ্রেশ করুন")
                                }
                            }

                            val optDetected = aiDiagnostics.detectedOptionalModels
                            val optFallbackIds = settings.optionalAvailableModels
                            if (optDetected.isNotEmpty() || optFallbackIds.isNotEmpty()) {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (optDetected.isNotEmpty()) {
                                        optDetected.take(8).forEachIndexed { idx, info ->
                                            FilterChip(
                                                selected = settings.optionalModelId == info.id,
                                                onClick = {
                                                    optionalManualModelDraft = info.id
                                                    onSelectOptionalModel(info.id)
                                                },
                                                label = { Text(info.displayName) },
                                                modifier = Modifier.testTag("optional_model_chip_$idx")
                                            )
                                        }
                                    } else {
                                        optFallbackIds.take(8).forEachIndexed { idx, modelId ->
                                            FilterChip(
                                                selected = settings.optionalModelId == modelId,
                                                onClick = {
                                                    optionalManualModelDraft = modelId
                                                    onSelectOptionalModel(modelId)
                                                },
                                                label = { Text(modelId) },
                                                modifier = Modifier.testTag("optional_model_chip_$idx")
                                            )
                                        }
                                    }
                                }
                                val selOptInfo = optDetected.firstOrNull { it.id == settings.optionalModelId }
                                if (selOptInfo != null) {
                                    val optCaps = buildList {
                                        if (selOptInfo.supportsTextGeneration) add("Text")
                                        if (selOptInfo.supportsStreaming) add("Stream")
                                        if (selOptInfo.supportsJsonMode) add("JSON")
                                        if (selOptInfo.supportsVision) add("Vision")
                                    }.joinToString(" • ")
                                    Text(
                                        text = "নির্বাচিত: ${selOptInfo.id} ($optCaps)",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = AyraCyanHighlight
                                    )
                                }
                            } else {
                                Text(
                                    text = "উপরের Universal Optional AI সেকশন থেকে Connect করলে মডেল তালিকা দেখাবে বা Manual Model ID ব্যবহার করা যাবে।",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                OutlinedTextField(
                                    value = optionalManualModelDraft,
                                    onValueChange = { optionalManualModelDraft = it },
                                    label = { Text("Optional Model ID (কাস্টম/ম্যানুয়াল)") },
                                    singleLine = true,
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("optional_model_override_input")
                                )
                                Button(
                                    onClick = { onSelectOptionalModel(optionalManualModelDraft.trim()) },
                                    enabled = optionalManualModelDraft.isNotBlank(),
                                    colors = ButtonDefaults.buttonColors(containerColor = AyraVioletDeep),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.testTag("save_optional_model_button")
                                ) {
                                    Text("সেট")
                                }
                            }

                            OutlinedButton(
                                onClick = onTestOptionalConnection,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("test_optional_connection_button")
                            ) {
                                Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Optional AI সংযোগ পরীক্ষা")
                            }

                            if (!aiDiagnostics.failoverNotice.isNullOrBlank()) {
                                Surface(
                                    color = AyraWarning.copy(alpha = 0.14f),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = aiDiagnostics.failoverNotice,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = AyraWarning,
                                        modifier = Modifier.padding(10.dp)
                                    )
                                }
                            }
                        }
                    }
                }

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
                        inputValue.isNotBlank() -> "Connect"
                        isConnected -> "Reconnect"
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
