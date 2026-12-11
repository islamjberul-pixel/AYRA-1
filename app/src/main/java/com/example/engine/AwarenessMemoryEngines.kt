package com.example.engine

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import com.example.ai.AIEngine
import com.example.ai.MultiAiProviderManager
import com.example.data.local.ChatMessageEntity
import com.example.data.local.MemoryEntity
import com.example.data.repository.AyraSettings
import com.example.data.repository.MemoryEngine
import com.example.health.SystemHealthMonitor
import com.example.health.SystemHealthReport
import com.example.permissions.PermissionItemState
import com.example.permissions.PermissionManager
import com.example.screen.ScreenContextEngine
import com.example.system.ShizukuDiagnosticsState
import com.example.system.ShizukuModule
import com.example.voice.VoiceEngine
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

data class FeedbackCorrectionEntry(
    val userPrompt: String,
    val preferredAction: String,
    val timestampMs: Long = System.currentTimeMillis()
)

/**
 * 13. FeedbackLearningEngine — tracks user corrections & provider performance resets.
 */
class FeedbackLearningEngine(
    private val providerManager: MultiAiProviderManager? = null
) {
    private val recentCorrections = mutableListOf<FeedbackCorrectionEntry>()

    @Synchronized
    fun recordCorrection(userPrompt: String, preferredAction: String) {
        if (userPrompt.isBlank() || preferredAction.isBlank()) return
        recentCorrections.add(FeedbackCorrectionEntry(userPrompt.trim(), preferredAction.trim()))
        if (recentCorrections.size > 40) {
            recentCorrections.removeAt(0)
        }
    }

    @Synchronized
    fun recentCorrectionCount(): Int = recentCorrections.size

    @Synchronized
    fun clearAll() {
        recentCorrections.clear()
        providerManager?.resetAll()
    }
}

/**
 * 14. ActivePerceptionEngine — unifies foreground screen awareness, voice activity & battery saver flags.
 */
data class PerceptionState(
    val foregroundPackage: String?,
    val isVoiceListening: Boolean,
    val isScreenContextFresh: Boolean,
    val proactiveAllowed: Boolean
)

class ActivePerceptionEngine(
    private val screenContextEngine: ScreenContextEngine
) {
    fun snapshotPerception(
        foregroundPackage: String?,
        isVoiceListening: Boolean,
        settings: AyraSettings
    ): PerceptionState {
        val invalidated = screenContextEngine.invalidateIfChanged(foregroundPackage)
        return PerceptionState(
            foregroundPackage = foregroundPackage,
            isVoiceListening = isVoiceListening,
            isScreenContextFresh = !invalidated && screenContextEngine.currentContextSummary().isNotBlank(),
            proactiveAllowed = settings.proactiveScreenAwarenessEnabled && !settings.silentModeEnabled
        )
    }
}

/**
 * 15. LongTermMemoryEngine — delegates persistent personal memory operations cleanly.
 */
class LongTermMemoryEngine(
    private val memoryEngine: MemoryEngine
) {
    suspend fun rememberFact(content: String, category: String = "general"): MemoryEntity {
        return memoryEngine.saveMemory(content, category)
    }

    suspend fun clearAllMemories() {
        memoryEngine.clearAllMemories()
    }
}

/**
 * 16. SelfDiagnosticsEngine — aggregates health checks & voice/AI readiness.
 */
class SelfDiagnosticsEngine(
    private val systemHealthMonitor: SystemHealthMonitor
) {
    suspend fun runDiagnostics(settings: AyraSettings, probeDns: Boolean = false): SystemHealthReport {
        return systemHealthMonitor.runFullDiagnostics(settings, probeDns = probeDns)
    }

    suspend fun attemptRecovery(settings: AyraSettings): String {
        return systemHealthMonitor.attemptSafeAutoRecovery(settings)
    }
}

/**
 * 17. PermissionRecommendationEngine — identifies missing permissions & optional Shizuku status on demand.
 */
class PermissionRecommendationEngine(
    private val permissionManager: PermissionManager,
    private val shizukuModule: ShizukuModule? = null
) {
    fun findMissingRequiredPermissions(): List<PermissionItemState> {
        return permissionManager.collectAllStatuses().filter { !it.isGranted && it.isRequiredForCore }
    }

    fun probeShizuku(enabledByUser: Boolean): ShizukuDiagnosticsState? {
        return shizukuModule?.probeStatus(enabledByUser)
    }
}

/**
 * 18. AdaptiveDeviceCompatibilityEngine — detects 32-bit, low-RAM (e.g. Nokia C30) & modern Android (Redmi 14C) profiles.
 */
data class DeviceCompatibilityProfile(
    val sdkInt: Int,
    val isLowRamDevice: Boolean,
    val is32BitOnly: Boolean,
    val recommendedAnimationFps: Int,
    val recommendedOcrMaxWidthPx: Int
)

class AdaptiveDeviceCompatibilityEngine(private val context: Context) {
    fun inspectProfile(): DeviceCompatibilityProfile {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val lowRam = am?.isLowRamDevice == true
        val abis = Build.SUPPORTED_ABIS.orEmpty()
        val is32BitOnly = abis.isNotEmpty() && abis.none { "64" in it }
        return DeviceCompatibilityProfile(
            sdkInt = Build.VERSION.SDK_INT,
            isLowRamDevice = lowRam,
            is32BitOnly = is32BitOnly,
            recommendedAnimationFps = if (lowRam) 12 else 60,
            recommendedOcrMaxWidthPx = if (lowRam) 720 else 1080
        )
    }
}

/**
 * 19. ParallelContextAnalyzer — gathers screen context, memory count, and history concurrently within a bounded timeout.
 */
data class ParallelContextBundle(
    val screenSummary: String,
    val recentMessages: List<ChatMessageEntity>,
    val activeGroupId: Int
)

class ParallelContextAnalyzer(
    private val screenContextEngine: ScreenContextEngine,
    private val cache: SmartContextCache
) {
    suspend fun gather(
        cacheKey: String,
        history: List<ChatMessageEntity>,
        settings: AyraSettings,
        timeoutMs: Long = 350L
    ): ParallelContextBundle = coroutineScope {
        val cachedDeferred = async { cache.get(cacheKey).orEmpty() }
        val liveScreenDeferred = async { screenContextEngine.currentContextSummary() }
        val bundle = withTimeoutOrNull(timeoutMs) {
            val screenText = liveScreenDeferred.await().ifBlank { cachedDeferred.await() }
            ParallelContextBundle(
                screenSummary = screenText,
                recentMessages = history.takeLast(8),
                activeGroupId = settings.activeApiGroupId
            )
        }
        bundle ?: ParallelContextBundle(
            screenSummary = "",
            recentMessages = history.takeLast(6),
            activeGroupId = settings.activeApiGroupId
        )
    }
}

/**
 * 20. SmartContextCache — bounded TTL in-memory cache for fast follow-up answers.
 */
class SmartContextCache(
    private val maxEntries: Int = 24,
    private val ttlMs: Long = 45_000L
) {
    private data class CacheItem(val value: String, val storedAtMs: Long)
    private val entries = LinkedHashMap<String, CacheItem>()

    @Synchronized
    fun put(key: String, value: String, nowMs: Long = System.currentTimeMillis()) {
        if (key.isBlank() || value.isBlank()) return
        entries.remove(key)
        entries[key] = CacheItem(value, nowMs)
        while (entries.size > maxEntries) {
            val oldestKey = entries.entries.firstOrNull()?.key ?: break
            entries.remove(oldestKey)
        }
    }

    @Synchronized
    fun get(key: String, nowMs: Long = System.currentTimeMillis()): String? {
        val item = entries[key] ?: return null
        if (nowMs - item.storedAtMs > ttlMs) {
            entries.remove(key)
            return null
        }
        return item.value
    }

    @Synchronized
    fun clear() {
        entries.clear()
    }

    @Synchronized
    fun size(): Int = entries.size
}

/**
 * 21. ModularEngineRegistry — holds references to the 21 modular engines across the app for clean diagnostics and testability.
 */
data class ModularEngineRegistry(
    val webResearchEngine: WebResearchEngine,
    val knowledgeEngine: KnowledgeEngine,
    val multiAgentEngine: MultiAgentEngine,
    val hybridLocalCloudBrain: HybridLocalCloudBrain,
    val multimodalUnderstandingEngine: MultimodalUnderstandingEngine,
    val predictivePlanningEngine: PredictivePlanningEngine,
    val smartRecoveryEngine: SmartRecoveryEngine,
    val taskQueueEngine: TaskQueueEngine,
    val safetyEngine: SafetyEngine,
    val confidenceDecisionEngine: ConfidenceDecisionEngine,
    val actionHistoryAuditEngine: ActionHistoryAuditEngine,
    val fastIntentRouter: FastIntentRouter,
    val feedbackLearningEngine: FeedbackLearningEngine,
    val activePerceptionEngine: ActivePerceptionEngine,
    val longTermMemoryEngine: LongTermMemoryEngine,
    val selfDiagnosticsEngine: SelfDiagnosticsEngine,
    val permissionRecommendationEngine: PermissionRecommendationEngine,
    val adaptiveDeviceCompatibilityEngine: AdaptiveDeviceCompatibilityEngine,
    val parallelContextAnalyzer: ParallelContextAnalyzer,
    val smartContextCache: SmartContextCache,
    val screenContextEngine: ScreenContextEngine,
    val shizukuModule: ShizukuModule,
    val aiEngine: AIEngine,
    val voiceEngine: VoiceEngine
) {
    fun engineNames(): List<String> = listOf(
        "WebResearchEngine",
        "KnowledgeEngine",
        "MultiAgentEngine",
        "SmartRecoveryEngine",
        "TaskQueueEngine",
        "FeedbackLearningEngine",
        "SafetyEngine",
        "ConfidenceDecisionEngine",
        "ActivePerceptionEngine",
        "LongTermMemoryEngine",
        "SelfDiagnosticsEngine",
        "PredictivePlanningEngine",
        "MultimodalUnderstandingEngine",
        "ActionHistoryAuditEngine",
        "PermissionRecommendationEngine",
        "AdaptiveDeviceCompatibilityEngine",
        "FastIntentRouter",
        "HybridLocalCloudBrain",
        "ParallelContextAnalyzer",
        "SmartContextCache",
        "ScreenContextEngine"
    )
}
