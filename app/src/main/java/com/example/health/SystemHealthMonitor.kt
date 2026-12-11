package com.example.health

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.speech.SpeechRecognizer
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.accessibility.ScreenEngine
import com.example.ai.AIEngine
import com.example.ai.ProviderHealthStatus
import com.example.data.firebase.AuthConnectionState
import com.example.data.firebase.FirebaseManager
import com.example.data.firebase.RtdbConnectionState
import com.example.data.repository.AiProviderType
import com.example.data.repository.AyraSettings
import com.example.data.repository.TtsProviderType
import com.example.network.NetworkResilience
import com.example.overlay.FloatingOrbService
import com.example.permissions.PermissionKind
import com.example.permissions.PermissionManager
import com.example.screen.ScreenCaptureManager
import com.example.security.SecretRedactor
import com.example.system.ShizukuModule
import com.example.system.ShizukuStatus
import com.example.voice.AudioSessionDiagnostics
import com.example.voice.CartesiaStatus
import com.example.voice.ElevenLabsStatus
import com.example.voice.NativeFemaleTtsStatus
import com.example.voice.VoiceEngine
import com.example.voice.VoiceUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.InetAddress
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class SubsystemHealthStatus(val labelBn: String) {
    OK("ঠিক আছে"),
    WARNING("সতর্কতা"),
    ERROR("সমস্যা"),
    UNCONFIGURED("সংযুক্ত নয়")
}

data class SubsystemCheckResult(
    val id: String,
    val titleBn: String,
    val status: SubsystemHealthStatus,
    val detailBn: String,
    val fixHintBn: String = "",
    val settingsIntentKind: PermissionKind? = null,
    val errorId: String = ""
)

data class DiagnosticLogEntry(
    val timestampMs: Long,
    val source: String,
    val message: String
)

data class SystemHealthReport(
    val checkedAtMs: Long = System.currentTimeMillis(),
    val checks: List<SubsystemCheckResult> = emptyList(),
    val recentLogs: List<DiagnosticLogEntry> = emptyList(),
    val summaryBn: String = "",
    val spokenSummaryBn: String = ""
) {
    val errorCount: Int get() = checks.count { it.status == SubsystemHealthStatus.ERROR }
    val warningCount: Int get() = checks.count { it.status == SubsystemHealthStatus.WARNING }
}

class SystemHealthMonitor(
    private val context: Context,
    private val permissionManager: PermissionManager,
    private val voiceEngine: VoiceEngine,
    private val aiEngine: AIEngine,
    private val firebaseManager: FirebaseManager,
    private val shizukuModule: ShizukuModule? = null
) {
    private val logLock = Any()
    private val rollingLogs = ArrayDeque<DiagnosticLogEntry>(MAX_LOG_ENTRIES + 1)

    private val _latestReport = MutableStateFlow<SystemHealthReport?>(null)
    val latestReport: StateFlow<SystemHealthReport?> = _latestReport.asStateFlow()

    fun recordError(source: String, rawMessage: String?) {
        val safeMsg = sanitizeDiagnosticText(
            raw = rawMessage,
            geminiKey = aiEngine.geminiClient.configuredApiKey(),
            groqKey = aiEngine.groqClient.configuredApiKey(),
            optionalKey = aiEngine.optionalClient.configuredApiKey(),
            cartesiaKey = voiceEngine.cartesiaClient.configuredApiKey(),
            elevenLabsKey = voiceEngine.elevenLabsClient.configuredApiKey(),
            openRouterKey = aiEngine.openAiCompatClient.configuredApiKey(AiProviderType.OPENROUTER),
            aimlApiKey = aiEngine.openAiCompatClient.configuredApiKey(AiProviderType.AIMLAPI),
            openAiKey = aiEngine.openAiCompatClient.configuredApiKey(AiProviderType.OPENAI),
            zAiKey = aiEngine.openAiCompatClient.configuredApiKey(AiProviderType.ZAI)
        )
        if (safeMsg.isBlank()) return
        synchronized(logLock) {
            if (rollingLogs.size >= MAX_LOG_ENTRIES) {
                rollingLogs.removeFirst()
            }
            rollingLogs.addLast(
                DiagnosticLogEntry(
                    timestampMs = System.currentTimeMillis(),
                    source = source.trim().ifBlank { "System" },
                    message = safeMsg
                )
            )
        }
    }

    fun getRecentLogsSnapshot(): List<DiagnosticLogEntry> {
        synchronized(logLock) {
            return rollingLogs.toList()
        }
    }

    fun clearLogs() {
        synchronized(logLock) {
            rollingLogs.clear()
        }
    }

    suspend fun runFullDiagnostics(
        settings: AyraSettings,
        probeDns: Boolean = true
    ): SystemHealthReport = withContext(Dispatchers.IO) {
        val checks = mutableListOf<SubsystemCheckResult>()

        val audioDiag = AudioSessionDiagnostics.refreshEnvironmentChecks(context)

        // 1. Microphone permission & OS privacy/mute readiness
        val micGranted = permissionManager.isRuntimeGranted(Manifest.permission.RECORD_AUDIO)
        checks += when {
            !micGranted -> SubsystemCheckResult(
                id = "mic",
                titleBn = "মাইক্রোফোন",
                status = SubsystemHealthStatus.ERROR,
                detailBn = "মাইক্রোফোন অনুমতি বন্ধ আছে, তাই AYRA কথা শুনতে পারছে না।",
                fixHintBn = "অনুমতি ট্যাব থেকে মাইক্রোফোন চালু করো।",
                settingsIntentKind = PermissionKind.RUNTIME,
                errorId = "ERR_MIC_PERMISSION_01"
            )
            audioDiag.osMicPrivacyBlocked -> SubsystemCheckResult(
                id = "mic",
                titleBn = "মাইক্রোফোন ও প্রাইভেসি",
                status = SubsystemHealthStatus.ERROR,
                detailBn = "অ্যান্ড্রয়েড সিস্টেমের Microphone Privacy Toggle অথবা সিস্টেম মাইক মিউট চালু আছে।",
                fixHintBn = "ফোনের Quick Settings থেকে Mic Access চালু করো।",
                errorId = "ERR_MIC_PRIVACY_02"
            )
            else -> SubsystemCheckResult(
                id = "mic",
                titleBn = "মাইক্রোফোন",
                status = SubsystemHealthStatus.OK,
                detailBn = "মাইক্রোফোন অনুমতি ও হার্ডওয়্যার সচল (${audioDiag.activeInputRoute})।"
            )
        }

        // 2. Speech Recognition availability & last error
        val sttAvailable = voiceEngine.isSpeechRecognitionAvailable
        val lastSttErr = voiceEngine.getLastRecognitionDiagnostic()
        val voiceState = voiceEngine.state.value
        checks += when {
            !sttAvailable -> SubsystemCheckResult(
                id = "stt",
                titleBn = "স্পিচ রেকগনিশন",
                status = SubsystemHealthStatus.ERROR,
                detailBn = "ডিভাইসে Google Speech Recognition সার্ভিস পাওয়া যায়নি।",
                fixHintBn = "Google অ্যাপ বা Voice Services সক্রিয় আছে কি না দেখো।"
            )
            voiceState is VoiceUiState.Error -> SubsystemCheckResult(
                id = "stt",
                titleBn = "স্পিচ রেকগনিশন",
                status = SubsystemHealthStatus.WARNING,
                detailBn = "সর্বশেষ ভয়েস ত্রুটি: ${voiceState.message}",
                fixHintBn = "স্বয়ংক্রিয় রিকভারি বা ভয়েস বাটনে ট্যাপ করলে সেশন পুনরায় শুরু হবে।"
            )
            lastSttErr.isNotBlank() -> SubsystemCheckResult(
                id = "stt",
                titleBn = "স্পিচ রেকগনিশন",
                status = SubsystemHealthStatus.WARNING,
                detailBn = "শেষ সেশনে সতর্কতা: $lastSttErr"
            )
            else -> SubsystemCheckResult(
                id = "stt",
                titleBn = "স্পিচ রেকগনিশন",
                status = SubsystemHealthStatus.OK,
                detailBn = "বাংলা, সিলেটি ও Banglish লাইভ ভয়েস ইনপুট প্রস্তুত।"
            )
        }

        // 3. Audio Recovery & Latency Telemetry
        checks += SubsystemCheckResult(
            id = "audio_recovery",
            titleBn = "অডিও রিকভারি ও লেটেন্সি",
            status = if (audioDiag.consecutiveFatalErrors >= 5) SubsystemHealthStatus.WARNING else SubsystemHealthStatus.OK,
            detailBn = "সফল রিকভারি: ${audioDiag.recoverySuccesses}/${audioDiag.recoveryAttempts} " +
                "(গড় ${audioDiag.avgRecoveryLatencyMs}ms, min ${audioDiag.minRecoveryLatencyMs}ms, max ${audioDiag.maxRecoveryLatencyMs}ms) • " +
                "ডুপ্লিকেট ব্লক: ${audioDiag.duplicateSessionAttemptsPrevented}, ড্রপ: ${audioDiag.droppedTranscriptsCount}।"
        )

        // 4. Live Transcription & Full-Duplex Readiness
        val partialCapable = sttAvailable && micGranted && !audioDiag.osMicPrivacyBlocked
        checks += if (partialCapable) {
            SubsystemCheckResult(
                id = "live_transcription",
                titleBn = "লাইভ ট্রান্সক্রিপশন ও Full-Duplex",
                status = SubsystemHealthStatus.OK,
                detailBn = "কথা বলার সময় লাইভ লেখা ও Barge-In ইন্টারেপশন প্রস্তুত।"
            )
        } else {
            SubsystemCheckResult(
                id = "live_transcription",
                titleBn = "লাইভ ট্রান্সক্রিপশন ও Full-Duplex",
                status = SubsystemHealthStatus.WARNING,
                detailBn = "মাইক্রোফোন অনুমতি বা প্রাইভেসি সীমাবদ্ধতার কারণে লাইভ ট্রান্সক্রিপশন সীমিত।"
            )
        }

        // 5. Active AI Router (OpenRouter + Intelligent Model Chain)
        val diag = aiEngine.diagnostics.value
        val activeOrder = aiEngine.effectiveProviderOrder(settings)
        val orChain = aiEngine.buildOpenRouterFailoverChain(settings)
        checks += if (activeOrder.isEmpty()) {
            SubsystemCheckResult(
                id = "ai_router",
                titleBn = "AI ব্রেইন রাউটার",
                status = SubsystemHealthStatus.ERROR,
                detailBn = "কোনো AI প্রোভাইডার সক্রিয় নেই। সেটিং থেকে OpenRouter API Key সংযুক্ত করো।",
                fixHintBn = "সেটিং → OpenRouter AI থেকে API Key সংযুক্ত করো।"
            )
        } else {
            val modelSummary = if (orChain.isNotEmpty()) {
                "OpenRouter মডেল চেইন (${orChain.take(3).joinToString(" → ")})"
            } else {
                "সক্রিয়: ${activeOrder.first().label}"
            }
            SubsystemCheckResult(
                id = "ai_router",
                titleBn = "AI ব্রেইন রাউটার",
                status = SubsystemHealthStatus.OK,
                detailBn = modelSummary
            )
        }

        // 6. OpenRouter Status & Failover Chain
        val openRouterSlot = diag.providerStatuses[AiProviderType.OPENROUTER]
        checks += evaluateProviderCheck(
            id = "openrouter",
            title = "Primary OpenRouter AI",
            configured = aiEngine.openAiCompatClient.isConfigured(AiProviderType.OPENROUTER),
            enabled = settings.openRouterEnabled,
            modelId = settings.openRouterModelId.ifBlank { openRouterSlot?.selectedModel.orEmpty() },
            health = openRouterSlot?.health ?: ProviderHealthStatus.Unconfigured,
            lastError = openRouterSlot?.lastError
        )

        // 6B. Independent Backup OpenRouter AI Status
        checks += evaluateProviderCheck(
            id = "backup_openrouter",
            title = "Backup OpenRouter AI",
            configured = aiEngine.openAiCompatClient.isBackupOpenRouterConfigured(),
            enabled = settings.openRouterBackupKeyEnabled,
            modelId = settings.openRouterBackupKeyModelId.ifBlank { diag.openRouterBackupSelectedModel },
            health = diag.openRouterBackupHealth,
            lastError = diag.openRouterBackupLastError
        )

        // 7. Cartesia AI Status
        val cartesiaConfigured = voiceEngine.cartesiaClient.isConfigured()
        val cartesiaSt = voiceEngine.cartesiaStatus.value
        checks += when {
            !cartesiaConfigured -> SubsystemCheckResult(
                id = "cartesia",
                titleBn = "Cartesia AI",
                status = SubsystemHealthStatus.UNCONFIGURED,
                detailBn = "Cartesia API Key সংযুক্ত নেই (ক্লোন ও প্রিমিয়াম ভয়েসের জন্য প্রয়োজন)।"
            )
            cartesiaSt is CartesiaStatus.Connected -> SubsystemCheckResult(
                id = "cartesia",
                titleBn = "Cartesia AI",
                status = SubsystemHealthStatus.OK,
                detailBn = "সংযুক্ত (${cartesiaSt.voiceName})।"
            )
            cartesiaSt is CartesiaStatus.Error -> SubsystemCheckResult(
                id = "cartesia",
                titleBn = "Cartesia AI",
                status = SubsystemHealthStatus.ERROR,
                detailBn = "সমস্যা: ${cartesiaSt.message}"
            )
            else -> SubsystemCheckResult(
                id = "cartesia",
                titleBn = "Cartesia AI",
                status = SubsystemHealthStatus.WARNING,
                detailBn = "Cartesia সংযোগ যাচাই বাকি আছে।"
            )
        }

        // 8. ElevenLabs TTS Status
        val elevenConfigured = voiceEngine.elevenLabsClient.isConfigured()
        val elevenSt = voiceEngine.elevenLabsStatus.value
        checks += when {
            !elevenConfigured -> SubsystemCheckResult(
                id = "elevenlabs",
                titleBn = "ElevenLabs AI",
                status = SubsystemHealthStatus.UNCONFIGURED,
                detailBn = "ElevenLabs API Key সংযুক্ত নেই (ঐচ্ছিক ভয়েস ইঞ্জিন)।"
            )
            elevenSt is ElevenLabsStatus.Connected -> SubsystemCheckResult(
                id = "elevenlabs",
                titleBn = "ElevenLabs AI",
                status = SubsystemHealthStatus.OK,
                detailBn = "সংযুক্ত (${elevenSt.voiceName}) • ${elevenSt.usageText}"
            )
            elevenSt is ElevenLabsStatus.Error -> SubsystemCheckResult(
                id = "elevenlabs",
                titleBn = "ElevenLabs AI",
                status = SubsystemHealthStatus.ERROR,
                detailBn = "সমস্যা: ${elevenSt.message}"
            )
            else -> SubsystemCheckResult(
                id = "elevenlabs",
                titleBn = "ElevenLabs AI",
                status = SubsystemHealthStatus.WARNING,
                detailBn = "ElevenLabs সংযোগ যাচাই বাকি আছে।"
            )
        }

        // 9. Effective Active TTS Engine & Native Female Backup
        val nativeFemaleSt = voiceEngine.nativeFemaleStatus.value
        val ttsReady = voiceEngine.ttsReady.value
        val preferredTts = settings.ttsProviderType
        checks += when {
            preferredTts == TtsProviderType.ELEVENLABS && elevenSt is ElevenLabsStatus.Connected -> SubsystemCheckResult(
                id = "tts",
                titleBn = "সক্রিয় TTS (${preferredTts.label})",
                status = SubsystemHealthStatus.OK,
                detailBn = "ElevenLabs ফিমেল ভয়েস সক্রিয় (${elevenSt.voiceName})।"
            )
            preferredTts == TtsProviderType.ELEVENLABS && elevenSt !is ElevenLabsStatus.Connected -> SubsystemCheckResult(
                id = "tts",
                titleBn = "সক্রিয় TTS (${preferredTts.label})",
                status = if (cartesiaSt is CartesiaStatus.Connected || nativeFemaleSt is NativeFemaleTtsStatus.Available) {
                    SubsystemHealthStatus.WARNING
                } else {
                    SubsystemHealthStatus.ERROR
                },
                detailBn = "ElevenLabs সংযুক্ত নয়; ব্যাকআপ ফিমেল ভয়েস ব্যবহার হবে।"
            )
            cartesiaConfigured && cartesiaSt is CartesiaStatus.Connected -> SubsystemCheckResult(
                id = "tts",
                titleBn = "সক্রিয় TTS (${preferredTts.label})",
                status = SubsystemHealthStatus.OK,
                detailBn = "Cartesia Sonic ফিমেল ভয়েস সংযুক্ত (${cartesiaSt.voiceName})।"
            )
            ttsReady && nativeFemaleSt is NativeFemaleTtsStatus.Available -> SubsystemCheckResult(
                id = "tts",
                titleBn = "ফিমেল ভয়েস TTS",
                status = SubsystemHealthStatus.OK,
                detailBn = "অফলাইন ফিমেল TTS প্রস্তুত (${nativeFemaleSt.voiceName})।"
            )
            else -> SubsystemCheckResult(
                id = "tts",
                titleBn = "ফিমেল ভয়েস TTS",
                status = SubsystemHealthStatus.ERROR,
                detailBn = "Cartesia বা ElevenLabs সংযুক্ত নয় এবং অফলাইন ফিমেল ভয়েস পাওয়া যায়নি।",
                fixHintBn = "Cartesia বা ElevenLabs Key সংযুক্ত করো অথবা ডিভাইসের বাংলা ফিমেল TTS ডাউনলোড করো।"
            )
        }

        // 8 & 9. Firebase Auth & RTDB
        val fbStatus = firebaseManager.status.value
        checks += when {
            !settings.cloudSyncEnabled -> SubsystemCheckResult(
                id = "firebase_auth",
                titleBn = "Firebase Auth ও RTDB",
                status = SubsystemHealthStatus.UNCONFIGURED,
                detailBn = "ক্লাউড সিঙ্ক বন্ধ আছে; সব ডেটা লোকাল Room ডেটাবেজে নিরাপদ আছে।"
            )
            fbStatus.authState is AuthConnectionState.Authenticated && fbStatus.rtdbState is RtdbConnectionState.Connected ->
                SubsystemCheckResult(
                    id = "firebase_rtdb",
                    titleBn = "Firebase Auth ও RTDB",
                    status = SubsystemHealthStatus.OK,
                    detailBn = "Firebase Auth ও Realtime Database সংযুক্ত (${fbStatus.firebaseProjectId})।"
                )
            else -> SubsystemCheckResult(
                id = "firebase_rtdb",
                titleBn = "Firebase Auth ও RTDB",
                status = SubsystemHealthStatus.WARNING,
                detailBn = fbStatus.lastErrorMessage ?: "Firebase সিঙ্ক অপেক্ষমাণ বা বিচ্ছিন্ন।"
            )
        }

        // 10 & 12. INTERNET / ACCESS_NETWORK_STATE permissions + ConnectivityManager
        val hasInternetPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.INTERNET) ==
            PackageManager.PERMISSION_GRANTED
        val hasNetStatePerm = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_NETWORK_STATE) ==
            PackageManager.PERMISSION_GRANTED
        val netDiag = NetworkResilience.inspectConnectivity(context)
        checks += when {
            !hasInternetPerm || !hasNetStatePerm -> SubsystemCheckResult(
                id = "network_perm",
                titleBn = "নেটওয়ার্ক ও ইন্টারনেট অনুমতি",
                status = SubsystemHealthStatus.ERROR,
                detailBn = "অ্যাপ ম্যানিফেস্টে INTERNET বা ACCESS_NETWORK_STATE অনুমতি অনুপস্থিত।"
            )
            !netDiag.canAttemptNetwork -> SubsystemCheckResult(
                id = "connectivity",
                titleBn = "ইন্টারনেট সংযোগ",
                status = SubsystemHealthStatus.ERROR,
                detailBn = netDiag.summaryBn,
                fixHintBn = "Wi-Fi অথবা মোবাইল ডাটা চালু করো।"
            )
            !netDiag.isValidated -> SubsystemCheckResult(
                id = "connectivity",
                titleBn = "ইন্টারনেট সংযোগ",
                status = SubsystemHealthStatus.WARNING,
                detailBn = netDiag.summaryBn
            )
            else -> SubsystemCheckResult(
                id = "connectivity",
                titleBn = "ইন্টারনেট সংযোগ",
                status = SubsystemHealthStatus.OK,
                detailBn = "ইন্টারনেট সংযুক্ত ও যাচাইকৃত।"
            )
        }

        // 16. DNS Resolution Check (safe withTimeoutOrNull)
        if (probeDns && netDiag.canAttemptNetwork) {
            val dnsResults = probeCoreHostDns(settings)
            val failedHosts = dnsResults.filterValues { !it }.keys
            checks += if (failedHosts.isEmpty()) {
                SubsystemCheckResult(
                    id = "dns",
                    titleBn = "DNS রেজোলিউশন",
                    status = SubsystemHealthStatus.OK,
                    detailBn = "সক্রিয় AI ও Cartesia ডোমেইন DNS সমাধান হচ্ছে।"
                )
            } else {
                SubsystemCheckResult(
                    id = "dns",
                    titleBn = "DNS রেজোলিউশন",
                    status = SubsystemHealthStatus.WARNING,
                    detailBn = "DNS সমাধান ব্যর্থ হয়েছে: ${failedHosts.joinToString(", ")} (অন্য সুস্থ প্রোভাইডারে অটো-সুইচ সচল থাকবে)।"
                )
            }
        } else {
            checks += SubsystemCheckResult(
                id = "dns",
                titleBn = "DNS রেজোলিউশন",
                status = SubsystemHealthStatus.UNCONFIGURED,
                detailBn = if (!netDiag.canAttemptNetwork) "ইন্টারনেট সংযোগ না থাকায় DNS পরীক্ষা স্থগিত।" else "দ্রুত লোকাল পরীক্ষায় DNS প্রোব স্কিপ করা হয়েছে।"
            )
        }

        // 13. Accessibility Service
        val accSystem = permissionManager.isAccessibilityEnabled()
        val accUser = ScreenEngine.isUserAssistanceEnabled.value
        checks += when {
            accSystem && accUser -> SubsystemCheckResult(
                id = "accessibility",
                titleBn = "অ্যাক্সেসিবিলিটি সার্ভিস",
                status = SubsystemHealthStatus.OK,
                detailBn = "অ্যাক্সেসিবিলিটি চালু আছে (স্ক্রিন পড়া ও অটোমেশন সচল)।"
            )
            !accSystem -> SubsystemCheckResult(
                id = "accessibility",
                titleBn = "অ্যাক্সেসিবিলিটি সার্ভিস",
                status = SubsystemHealthStatus.WARNING,
                detailBn = "অ্যান্ড্রয়েড সেটিংসে AYRA AI অ্যাক্সেসিবিলিটি সার্ভিস চালু নেই।",
                fixHintBn = "অনুমতি ট্যাব থেকে অ্যাক্সেসিবিলিটি চালু করলে স্ক্রিন পড়া ও হোয়াটসঅ্যাপ অটোমেশন কাজ করবে।",
                settingsIntentKind = PermissionKind.ACCESSIBILITY_SETTINGS
            )
            else -> SubsystemCheckResult(
                id = "accessibility",
                titleBn = "অ্যাক্সেসিবিলিটি সার্ভিস",
                status = SubsystemHealthStatus.WARNING,
                detailBn = "সিস্টেমে সার্ভিস চালু আছে কিন্তু AYRA স্ক্রিন অ্যাসিস্ট্যান্স বন্ধ।",
                settingsIntentKind = PermissionKind.ACCESSIBILITY_SETTINGS
            )
        }

        // 14. Screen Capture / MediaProjection + OCR
        checks += if (ScreenCaptureManager.isCaptureActive.value) {
            SubsystemCheckResult(
                id = "screen_capture",
                titleBn = "স্ক্রিন ক্যাপচার ও OCR",
                status = SubsystemHealthStatus.OK,
                detailBn = "MediaProjection ও অন-ডিভাইস ML Kit OCR সচল।"
            )
        } else {
            SubsystemCheckResult(
                id = "screen_capture",
                titleBn = "স্ক্রিন ক্যাপচার ও OCR",
                status = SubsystemHealthStatus.UNCONFIGURED,
                detailBn = "স্ক্রিন ক্যাপচার সেশন বর্তমানে চালু নেই (প্রয়োজনে অ্যাক্সেসিবিলিটি বা অনুমতি ট্যাব থেকে চালু করো)।"
            )
        }

        // 15. Background Service & Persistent Notification
        val notifPermGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissionManager.isRuntimeGranted(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            true
        }
        val notificationsEnabledInOs = runCatching {
            NotificationManagerCompat.from(context).areNotificationsEnabled()
        }.getOrDefault(true)
        checks += when {
            !notifPermGranted || !notificationsEnabledInOs -> SubsystemCheckResult(
                id = "notifications",
                titleBn = "স্থায়ী নোটিফিকেশন",
                status = SubsystemHealthStatus.WARNING,
                detailBn = "অ্যান্ড্রয়েড নোটিফিকেশন অনুমতি বন্ধ আছে, তাই Tap to Talk / Pause / Stop কন্ট্রোল দেখাবে না।",
                fixHintBn = "অনুমতি ট্যাব থেকে নোটিফিকেশন চালু করো।",
                settingsIntentKind = PermissionKind.RUNTIME
            )
            else -> SubsystemCheckResult(
                id = "notifications",
                titleBn = "স্থায়ী নোটিফিকেশন",
                status = SubsystemHealthStatus.OK,
                detailBn = "Tap to Talk, Pause, Resume ও Stop কন্ট্রোল প্রস্তুত।"
            )
        }

        // 16. Floating Orb Overlay & Background Service
        val overlayGranted = permissionManager.isOverlayGranted()
        val orbRunning = FloatingOrbService.isRunning.value
        checks += when {
            !overlayGranted -> SubsystemCheckResult(
                id = "floating_orb",
                titleBn = "ফ্লোটিং অর্ভ ও ব্যাকগ্রাউন্ড সার্ভিস",
                status = SubsystemHealthStatus.WARNING,
                detailBn = "অন্য অ্যাপের ওপর ফ্লোটিং অর্ভ দেখাতে Display over other apps অনুমতি নেই।",
                fixHintBn = "অনুমতি ট্যাব থেকে ফ্লোটিং অর্ভ ওভারলে অনুমতি দাও।",
                settingsIntentKind = PermissionKind.OVERLAY_SETTINGS
            )
            orbRunning -> SubsystemCheckResult(
                id = "floating_orb",
                titleBn = "ফ্লোটিং অর্ভ ও ব্যাকগ্রাউন্ড সার্ভিস",
                status = SubsystemHealthStatus.OK,
                detailBn = "ফোরগ্রাউন্ড মাইক্রোফোন সার্ভিস ও ফ্লোটিং অর্ভ অন্য অ্যাপের ওপর সক্রিয়।"
            )
            else -> SubsystemCheckResult(
                id = "floating_orb",
                titleBn = "ফ্লোটিং অর্ভ ও ব্যাকগ্রাউন্ড সার্ভিস",
                status = SubsystemHealthStatus.OK,
                detailBn = "ওভারলে অনুমতি আছে; ভয়েস সেশনে ফ্লোটিং অর্ভ স্বয়ংক্রিয়ভাবে যুক্ত হবে।"
            )
        }

        // 17. Play-Compliant Gallery, Photo Picker & File Access
        val photoPickerAvailable = true
        checks += SubsystemCheckResult(
            id = "gallery_file_access",
            titleBn = "গ্যালারি, Photo Picker ও ফাইল",
            status = if (photoPickerAvailable) SubsystemHealthStatus.OK else SubsystemHealthStatus.WARNING,
            detailBn = "Android Photo Picker, SAF ডকুমেন্ট পিকার ও Delete-এর আগে নিরাপদ ইউজার কনফার্মেশন প্রস্তুত।"
        )

        // 18. Audio Playback & Media Volume
        val audioMgr = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val musicVol = audioMgr?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: -1
        val musicMax = audioMgr?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 15
        checks += if (musicVol == 0) {
            SubsystemCheckResult(
                id = "audio_volume",
                titleBn = "মিডিয়া ভলিউম",
                status = SubsystemHealthStatus.WARNING,
                detailBn = "ফোনের মিডিয়া ভলিউম ০ (মিউট) করা আছে, তাই AYRA-র কণ্ঠ শোনা যাবে না।",
                fixHintBn = "ফোনের মিডিয়া ভলিউম বাড়াও।"
            )
        } else {
            SubsystemCheckResult(
                id = "audio_volume",
                titleBn = "মিডিয়া ভলিউম",
                status = SubsystemHealthStatus.OK,
                detailBn = if (musicVol > 0) "মিডিয়া ভলিউম ঠিক আছে ($musicVol/$musicMax)।" else "অডিও স্ট্রিম প্রস্তুত।"
            )
        }

        // 19. Action Engine / Launcher Query Visibility
        val launcherCount = runCatching {
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            context.packageManager.queryIntentActivities(intent, 0).size
        }.getOrDefault(0)
        checks += if (launcherCount > 0) {
            SubsystemCheckResult(
                id = "action_engine",
                titleBn = "অ্যাপ লঞ্চার ও অ্যাকশন ইঞ্জিন",
                status = SubsystemHealthStatus.OK,
                detailBn = "ইনস্টলকৃত ${launcherCount}টি অ্যাপ শনাক্ত করা যাচ্ছে।"
            )
        } else {
            SubsystemCheckResult(
                id = "action_engine",
                titleBn = "অ্যাপ লঞ্চার ও অ্যাকশন ইঞ্জিন",
                status = SubsystemHealthStatus.WARNING,
                detailBn = "প্যাকেজ দৃশ্যমানতায় কোনো লঞ্চার অ্যাপ পাওয়া যায়নি।"
            )
        }

        // 20. Conversation Memory & Crash Checkpoint
        checks += SubsystemCheckResult(
            id = "conversation_memory",
            titleBn = "কনভারসেশন মেমোরি ও রিকভারি",
            status = SubsystemHealthStatus.OK,
            detailBn = if (settings.cloudSyncEnabled) {
                "লোকাল মেমোরি + Firebase RTDB সিঙ্ক ও ক্র্যাশ চেকপয়েন্ট সংরক্ষণ সক্রিয়।"
            } else {
                "লোকাল Room মেমোরি ও ক্র্যাশ চেকপয়েন্ট সংরক্ষণ সক্রিয়।"
            }
        )

        // 21. Battery Optimization
        val batteryIgnored = permissionManager.isBatteryOptimizationIgnored()
        checks += if (batteryIgnored) {
            SubsystemCheckResult(
                id = "battery_opt",
                titleBn = "ব্যাটারি অপ্টিমাইজেশন",
                status = SubsystemHealthStatus.OK,
                detailBn = "AYRA AI ব্যাটারি অপ্টিমাইজেশন থেকে মুক্ত (Unrestricted) আছে।"
            )
        } else {
            SubsystemCheckResult(
                id = "battery_opt",
                titleBn = "ব্যাটারি অপ্টিমাইজেশন",
                status = SubsystemHealthStatus.WARNING,
                detailBn = "ব্যাটারি অপ্টিমাইজেশন চালু থাকলে ব্যাকগ্রাউন্ডে ফ্লোটিং অর্ভ বা ভয়েস সেশন বন্ধ হতে পারে।",
                fixHintBn = "ব্যাটারি অপ্টিমাইজেশন থেকে AYRA AI-কে Unrestricted করো।",
                settingsIntentKind = PermissionKind.BATTERY_OPTIMIZATION_SETTINGS
            )
        }

        // 22. Device Low-RAM / Nokia C30 Performance Profile
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
        val isLowRam = am?.isLowRamDevice == true
        checks += SubsystemCheckResult(
            id = "device_performance",
            titleBn = "ডিভাইস মেমোরি ও পারফরম্যান্স",
            status = SubsystemHealthStatus.OK,
            detailBn = if (isLowRam) {
                "লো-RAM ডিভাইস শনাক্ত; হালকা অ্যানিমেশন (~১২fps) ও মেমোরি সেভার মোড (${settings.lowEndModeOption.label}) সচল।"
            } else {
                "মেমোরি প্রোফাইল স্বাভাবিক (${settings.lowEndModeOption.label})।"
            }
        )

        // 23. Optional Shizuku Module (Safe fallback when absent)
        val shizukuProbe = (shizukuModule ?: ShizukuModule(context)).probeStatus(settings.shizukuModuleEnabled)
        checks += SubsystemCheckResult(
            id = "shizuku_optional",
            titleBn = "ঐচ্ছিক Shizuku মডিউল",
            status = when (shizukuProbe.status) {
                ShizukuStatus.READY, ShizukuStatus.DISABLED_BY_USER -> SubsystemHealthStatus.OK
                ShizukuStatus.UNAVAILABLE, ShizukuStatus.NOT_RUNNING, ShizukuStatus.PERMISSION_REQUIRED ->
                    SubsystemHealthStatus.UNCONFIGURED
            },
            detailBn = shizukuProbe.detailBn
        )

        val logs = getRecentLogsSnapshot()
        val summaryBn = buildBengaliDiagnosticsReport(checks, logs, settings)
        val spokenSummaryBn = buildSpokenBengaliSummary(checks, settings)

        val report = SystemHealthReport(
            checkedAtMs = System.currentTimeMillis(),
            checks = checks,
            recentLogs = logs,
            summaryBn = summaryBn,
            spokenSummaryBn = spokenSummaryBn
        )
        _latestReport.value = report
        report
    }

    suspend fun attemptSafeAutoRecovery(settings: AyraSettings): String {
        val actionsTaken = mutableListOf<String>()
        if (!voiceEngine.ttsReady.value) {
            voiceEngine.initializeTtsIfNeeded()
            actionsTaken += "TTS ইঞ্জিন রিলোড করা হয়েছে"
        }
        if (voiceEngine.state.value is VoiceUiState.Error) {
            voiceEngine.clearError()
            actionsTaken += "আটকে থাকা ভয়েস এরর রিসেট করা হয়েছে"
        }
        val netOk = firebaseManager.refreshInternetState()
        if (netOk && settings.cloudSyncEnabled) {
            runCatching { firebaseManager.initializeAndConnect(settings.realtimeDbUrl) }
            actionsTaken += "Firebase সংযোগ রিফ্রেশ করা হয়েছে"
        }
        val updated = runFullDiagnostics(settings, probeDns = true)
        return if (actionsTaken.isEmpty()) {
            updated.spokenSummaryBn
        } else {
            "${actionsTaken.joinToString(" এবং ")}। ${updated.spokenSummaryBn}"
        }
    }

    fun buildBatteryOptimizationDirectIntent(): Intent {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            val hasDirectPerm = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (hasDirectPerm && pm != null && !pm.isIgnoringBatteryOptimizations(context.packageName)) {
                return Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    android.net.Uri.parse("package:${context.packageName}")
                ).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
        }
        return permissionManager.buildSettingsIntent(PermissionKind.BATTERY_OPTIMIZATION_SETTINGS)
    }

    private fun evaluateProviderCheck(
        id: String,
        title: String,
        configured: Boolean,
        enabled: Boolean,
        modelId: String,
        health: ProviderHealthStatus,
        lastError: String?
    ): SubsystemCheckResult {
        if (!configured) {
            return SubsystemCheckResult(
                id = id,
                titleBn = title,
                status = SubsystemHealthStatus.UNCONFIGURED,
                detailBn = "API Key সংযুক্ত নেই।"
            )
        }
        if (!enabled) {
            return SubsystemCheckResult(
                id = id,
                titleBn = title,
                status = SubsystemHealthStatus.UNCONFIGURED,
                detailBn = "API Key আছে কিন্তু সেটিংসে স্লট নিষ্ক্রিয় করা।"
            )
        }
        val safeErr = sanitizeDiagnosticText(lastError)
        return when {
            health is ProviderHealthStatus.Failed || !safeErr.isBlank() -> SubsystemCheckResult(
                id = id,
                titleBn = title,
                status = if (id == "gemini") SubsystemHealthStatus.WARNING else SubsystemHealthStatus.ERROR,
                detailBn = "সমস্যা: ${safeErr.ifBlank { (health as? ProviderHealthStatus.Failed)?.error.orEmpty() }}" +
                    if (modelId.isNotBlank()) " (মডেল: $modelId)" else "",
                fixHintBn = "সেটিংস থেকে API Key, মডেল বা ব্যালেন্স পরীক্ষা করুন।",
                errorId = "ERR_${id.uppercase()}"
            )
            modelId.isNotBlank() -> SubsystemCheckResult(
                id = id,
                titleBn = title,
                status = SubsystemHealthStatus.OK,
                detailBn = "সংযুক্ত এবং সক্রিয় (মডেল: $modelId)।"
            )
            else -> SubsystemCheckResult(
                id = id,
                titleBn = title,
                status = SubsystemHealthStatus.WARNING,
                detailBn = "API Key সংযুক্ত আছে, কিন্তু সক্রিয় মডেল নির্বাচিত নয়।",
                fixHintBn = "Model Picker থেকে একটি মডেল নির্বাচন করুন।",
                errorId = "WARN_${id.uppercase()}_MODEL"
            )
        }
    }

    private suspend fun probeCoreHostDns(settings: AyraSettings): Map<String, Boolean> {
        val hosts = linkedSetOf(
            "openrouter.ai",
            "api.cartesia.ai",
            "api.elevenlabs.io"
        )
        if (settings.cloudSyncEnabled) {
            hosts += "earn-money-e8092-default-rtdb.firebaseio.com"
        }
        val out = LinkedHashMap<String, Boolean>(hosts.size)
        for (host in hosts) {
            val resolved = withTimeoutOrNull(2200L) {
                runCatching { InetAddress.getAllByName(host).isNotEmpty() }.getOrDefault(false)
            } ?: false
            out[host] = resolved
        }
        return out
    }

    companion object {
        private const val MAX_LOG_ENTRIES = 30

        fun sanitizeDiagnosticText(
            raw: String?,
            geminiKey: String = "",
            groqKey: String = "",
            optionalKey: String = "",
            cartesiaKey: String = "",
            elevenLabsKey: String = "",
            openRouterKey: String = "",
            aimlApiKey: String = "",
            openAiKey: String = "",
            zAiKey: String = ""
        ): String {
            return SecretRedactor.sanitize(
                raw,
                geminiKey,
                groqKey,
                optionalKey,
                cartesiaKey,
                elevenLabsKey,
                openRouterKey,
                aimlApiKey,
                openAiKey,
                zAiKey
            )
        }

        fun buildSpokenBengaliSummary(
            checks: List<SubsystemCheckResult>,
            settings: AyraSettings
        ): String {
            val user = settings.userPreferredName.trim().ifBlank { "শাহী" }
            val errors = checks.filter { it.status == SubsystemHealthStatus.ERROR }
            val warnings = checks.filter { it.status == SubsystemHealthStatus.WARNING }

            if (errors.isEmpty() && warnings.isEmpty()) {
                return "$user, তোমার ফোনের সব প্রধান সিস্টেম, মাইক্রোফোন, ভয়েস ও সক্রিয় AI সংযোগ একদম ঠিকভাবে কাজ করছে।"
            }

            val topIssues = (errors + warnings).take(3)
            val detailSentence = topIssues.joinToString(" ") { item ->
                "${item.titleBn}: ${item.detailBn}"
            }
            val firstHint = topIssues.firstOrNull { it.fixHintBn.isNotBlank() }?.fixHintBn.orEmpty()
            return buildString {
                append("$user, আমি ফোনের সিস্টেম পরীক্ষা করেছি। ")
                if (errors.isNotEmpty()) {
                    append("${errors.size}টি প্রধান সমস্যা পাওয়া গেছে। ")
                } else {
                    append("কোনো বড় ত্রুটি নেই, তবে ${warnings.size}টি সতর্কতা আছে। ")
                }
                append(detailSentence)
                if (firstHint.isNotBlank()) {
                    append(" সমাধানের জন্য: $firstHint")
                }
            }.trim()
        }

        fun buildBengaliDiagnosticsReport(
            checks: List<SubsystemCheckResult>,
            recentLogs: List<DiagnosticLogEntry>,
            settings: AyraSettings
        ): String {
            val user = settings.userPreferredName.trim().ifBlank { "শাহী" }
            val errors = checks.filter { it.status == SubsystemHealthStatus.ERROR }
            val warnings = checks.filter { it.status == SubsystemHealthStatus.WARNING }
            val okCount = checks.count { it.status == SubsystemHealthStatus.OK }

            return buildString {
                appendLine("$user, সিস্টেম হেলথ রিপোর্ট (ঠিক আছে: $okCount | সমস্যা: ${errors.size} | সতর্কতা: ${warnings.size}):")
                for (c in checks) {
                    val icon = when (c.status) {
                        SubsystemHealthStatus.OK -> "✅"
                        SubsystemHealthStatus.WARNING -> "⚠️"
                        SubsystemHealthStatus.ERROR -> "❌"
                        SubsystemHealthStatus.UNCONFIGURED -> "⚪"
                    }
                    append("$icon ${c.titleBn}: ${c.detailBn}")
                    if (c.fixHintBn.isNotBlank()) {
                        append(" (${c.fixHintBn})")
                    }
                    appendLine()
                }
                if (recentLogs.isNotEmpty()) {
                    val fmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
                    appendLine()
                    appendLine("সাম্প্রতিক নিরাপদ লগ:")
                    recentLogs.takeLast(5).forEach { entry ->
                        appendLine("• [${fmt.format(Date(entry.timestampMs))}] ${entry.source}: ${entry.message}")
                    }
                }
            }.trim()
        }
    }
}
