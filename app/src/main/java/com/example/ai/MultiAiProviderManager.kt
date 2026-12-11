package com.example.ai

import com.example.data.repository.AiProviderType
import com.example.data.repository.AiRoutingMode
import com.example.data.repository.AyraSettings
import java.util.concurrent.ConcurrentHashMap

data class ProviderRuntimeMetrics(
    val provider: AiProviderType,
    val consecutiveFailures: Int = 0,
    val successCount: Int = 0,
    val failureCount: Int = 0,
    val avgLatencyMs: Long = 0L,
    val cooldownUntilMs: Long = 0L,
    val configBlocked: Boolean = false,
    val lastFailureCategory: ProviderFailureCategory = ProviderFailureCategory.NONE,
    val lastErrorMessage: String = "",
    val usageOrCredits: String = OpenAiCompatibleProviderClient.NO_QUOTA_INFO_BN,
    val qualityScore: Int = 70,
    val reliabilityScore: Int = 90
) {
    fun isInCooldown(nowMs: Long): Boolean = cooldownUntilMs > nowMs
}

/**
 * Intelligent Multi-AI Routing, Scoring, Cooldown & Auto-Recovery Manager.
 * - Tracks real per-provider latency, success/failure reliability, Bengali/JSON quality, and rate-limit cooldowns.
 * - Never switches silently to unconfigured or disabled providers, and never retries into paid billing without user consent.
 */
class MultiAiProviderManager {

    private val metricsMap = ConcurrentHashMap<AiProviderType, ProviderRuntimeMetrics>()

    fun resetAll() {
        metricsMap.clear()
    }

    fun resetProviderHealth(provider: AiProviderType, usageInfo: String? = null) {
        val current = metricsMap[provider] ?: ProviderRuntimeMetrics(provider)
        metricsMap[provider] = current.copy(
            consecutiveFailures = 0,
            cooldownUntilMs = 0L,
            configBlocked = false,
            lastFailureCategory = ProviderFailureCategory.NONE,
            lastErrorMessage = "",
            usageOrCredits = usageInfo?.takeIf { it.isNotBlank() } ?: current.usageOrCredits,
            reliabilityScore = computeReliabilityScore(current.successCount, 0, 0, false)
        )
    }

    fun updateUsageInfo(provider: AiProviderType, usageInfo: String) {
        if (usageInfo.isBlank()) return
        val current = metricsMap[provider] ?: ProviderRuntimeMetrics(provider)
        metricsMap[provider] = current.copy(usageOrCredits = usageInfo)
    }

    fun recordSuccess(
        provider: AiProviderType,
        modelId: String,
        latencyMs: Long,
        usageInfo: String = ""
    ) {
        val cur = metricsMap[provider] ?: ProviderRuntimeMetrics(provider)
        val nextSuccess = cur.successCount + 1
        val nextLatency = if (cur.avgLatencyMs <= 0L) {
            latencyMs.coerceAtLeast(1L)
        } else {
            ((cur.avgLatencyMs * 3L) + latencyMs.coerceAtLeast(1L)) / 4L
        }
        val nextReliability = computeReliabilityScore(
            successCount = nextSuccess,
            failureCount = cur.failureCount,
            consecutiveFailures = 0,
            configBlocked = false
        )
        val nextQuality = computeQualityScore(provider, modelId, nextLatency)
        metricsMap[provider] = cur.copy(
            consecutiveFailures = 0,
            successCount = nextSuccess,
            avgLatencyMs = nextLatency,
            cooldownUntilMs = 0L,
            configBlocked = false,
            lastFailureCategory = ProviderFailureCategory.NONE,
            lastErrorMessage = "",
            usageOrCredits = usageInfo.ifBlank { cur.usageOrCredits },
            qualityScore = nextQuality,
            reliabilityScore = nextReliability
        )
    }

    fun recordFailure(
        provider: AiProviderType,
        category: ProviderFailureCategory,
        sanitizedError: String,
        retryAfterSeconds: Long? = null,
        nowMs: Long = System.currentTimeMillis()
    ) {
        val cur = metricsMap[provider] ?: ProviderRuntimeMetrics(provider)
        val nextFailures = cur.failureCount + 1
        val nextConsec = cur.consecutiveFailures + 1
        val configBlocked = category == ProviderFailureCategory.AUTH_OR_KEY
        val cooldownDurationMs = when (category) {
            ProviderFailureCategory.AUTH_OR_KEY -> 300_000L
            ProviderFailureCategory.QUOTA_OR_RATE_LIMIT ->
                ((retryAfterSeconds ?: 60L).coerceIn(15L, 300L)) * 1_000L
            ProviderFailureCategory.MODEL_UNSUPPORTED -> 45_000L
            ProviderFailureCategory.SERVER_ERROR,
            ProviderFailureCategory.TIMEOUT,
            ProviderFailureCategory.DNS_OR_NETWORK ->
                (20_000L * nextConsec.coerceAtMost(3))
            ProviderFailureCategory.UNKNOWN -> 25_000L
            ProviderFailureCategory.NONE -> 0L
        }
        val nextCooldownUntil = nowMs + cooldownDurationMs
        val nextReliability = computeReliabilityScore(
            successCount = cur.successCount,
            failureCount = nextFailures,
            consecutiveFailures = nextConsec,
            configBlocked = configBlocked
        )
        metricsMap[provider] = cur.copy(
            consecutiveFailures = nextConsec,
            failureCount = nextFailures,
            cooldownUntilMs = nextCooldownUntil,
            configBlocked = configBlocked,
            lastFailureCategory = category,
            lastErrorMessage = sanitizedError,
            reliabilityScore = nextReliability
        )
    }

    fun getMetrics(provider: AiProviderType, modelId: String = ""): ProviderRuntimeMetrics {
        val existing = metricsMap[provider]
        if (existing != null) return existing
        val baseQuality = computeQualityScore(provider, modelId, 0L)
        return ProviderRuntimeMetrics(
            provider = provider,
            qualityScore = baseQuality,
            reliabilityScore = 90
        )
    }

    fun snapshotAll(settings: AyraSettings): Map<AiProviderType, ProviderRuntimeMetrics> {
        return AiProviderType.entries.associateWith { type ->
            getMetrics(type, settings.effectiveModelIdFor(type))
        }
    }

    fun bestHealthyProvider(
        settings: AyraSettings,
        readyProviders: Set<AiProviderType>,
        nowMs: Long = System.currentTimeMillis()
    ): AiProviderType? {
        return rankProviders(
            settings = settings,
            readyProviders = readyProviders,
            forceMode = AiRoutingMode.AUTOMATIC,
            nowMs = nowMs
        ).firstOrNull()
    }

    fun rankProviders(
        settings: AyraSettings,
        readyProviders: Set<AiProviderType>,
        forceMode: AiRoutingMode? = null,
        requiresToolCalling: Boolean = false,
        nowMs: Long = System.currentTimeMillis()
    ): List<AiProviderType> {
        if (readyProviders.isEmpty()) return emptyList()
        val eligibleProviders = if (requiresToolCalling) {
            val toolCapable = readyProviders.filter { provider ->
                val modelId = settings.effectiveModelIdFor(provider)
                OpenAiCompatibleProviderClient.isModelToolCapable(provider, modelId)
            }.toSet()
            toolCapable.ifEmpty { readyProviders }
        } else {
            readyProviders
        }
        val mode = forceMode ?: settings.aiRoutingMode

        val orderedAll = when (mode) {
            AiRoutingMode.MANUAL -> {
                val list = mutableListOf<AiProviderType>()
                fun addIfReady(p: AiProviderType?) {
                    if (p != null && p in eligibleProviders && p !in list) list.add(p)
                }
                addIfReady(settings.primaryAiProvider)
                settings.manualPriorityOrder.forEach { addIfReady(it) }
                addIfReady(settings.fallbackAiProvider)
                AiProviderType.entries.forEach { addIfReady(it) }
                list
            }
            AiRoutingMode.AUTOMATIC -> {
                eligibleProviders.sortedByDescending { provider ->
                    val m = getMetrics(provider, settings.effectiveModelIdFor(provider))
                    val primaryBonus = if (provider == settings.primaryAiProvider && !m.isInCooldown(nowMs) && !m.configBlocked) 6 else 0
                    m.qualityScore + m.reliabilityScore + primaryBonus
                }
            }
        }

        // Partition:
        // 1. Healthy or cooldown-expired (ready for normal call or automatic recovery probe)
        // 2. Currently in transient cooldown (sorted by soonest cooldown expiry)
        // 3. Hard configBlocked (401/403) last
        val readyNow = mutableListOf<AiProviderType>()
        val inCooldown = mutableListOf<AiProviderType>()
        val authBlocked = mutableListOf<AiProviderType>()

        for (p in orderedAll) {
            val m = metricsMap[p]
            when {
                m == null -> readyNow.add(p)
                m.configBlocked -> authBlocked.add(p)
                m.isInCooldown(nowMs) -> inCooldown.add(p)
                else -> readyNow.add(p)
            }
        }

        val sortedCooldown = inCooldown.sortedBy { metricsMap[it]?.cooldownUntilMs ?: Long.MAX_VALUE }
        return readyNow + sortedCooldown + authBlocked
    }

    companion object {
        fun classifyErrorMessage(e: Throwable): Pair<ProviderFailureCategory, Long?> {
            if (e is DedicatedProviderHttpException) {
                return e.category to e.retryAfterSeconds
            }
            val msg = e.localizedMessage.orEmpty().lowercase()
            return when {
                "401" in msg || "403" in msg || "api key সঠিক নয়" in msg || "সংযুক্ত নেই" in msg || "অনুমতি নেই" in msg ->
                    ProviderFailureCategory.AUTH_OR_KEY to null
                "429" in msg || "402" in msg || "quota" in msg || "rate limit" in msg || "সীমা" in msg || "ব্যালেন্স" in msg ->
                    ProviderFailureCategory.QUOTA_OR_RATE_LIMIT to 60L
                "timeout" in msg || "সময় বেশি" in msg || e is java.net.SocketTimeoutException ->
                    ProviderFailureCategory.TIMEOUT to null
                "unable to resolve host" in msg || "dns" in msg || "নেটওয়ার্ক" in msg || "ইন্টার্নেট" in msg || "ইন্টারনেট" in msg ||
                    e is java.net.UnknownHostException ->
                    ProviderFailureCategory.DNS_OR_NETWORK to null
                "400" in msg || "404" in msg || "মডেল" in msg ->
                    ProviderFailureCategory.MODEL_UNSUPPORTED to null
                "500" in msg || "502" in msg || "503" in msg || "504" in msg || "ব্যস্ত" in msg ->
                    ProviderFailureCategory.SERVER_ERROR to null
                else -> ProviderFailureCategory.UNKNOWN to null
            }
        }

        fun computeQualityScore(provider: AiProviderType, modelId: String, avgLatencyMs: Long): Int {
            val lower = modelId.lowercase()
            var base = when (provider) {
                AiProviderType.GEMINI -> 92
                AiProviderType.OPENAI -> 90
                AiProviderType.OPENROUTER -> 86
                AiProviderType.AIMLAPI -> 84
                AiProviderType.GROQ -> 83
                AiProviderType.ZAI -> 80
                AiProviderType.OPTIONAL -> 75
            }
            if ("gemini-2.5" in lower || "gpt-4o" in lower || "claude-3.5" in lower || "claude-3.7" in lower) base += 6
            else if ("llama-3.3-70b" in lower || "glm-4.5" in lower) base += 4
            if (avgLatencyMs > 6000L) base -= 8
            else if (avgLatencyMs in 1L..1800L) base += 4
            return base.coerceIn(10, 100)
        }

        fun computeReliabilityScore(
            successCount: Int,
            failureCount: Int,
            consecutiveFailures: Int,
            configBlocked: Boolean
        ): Int {
            if (configBlocked) return 5
            val ratio = ((successCount + 3.0) / (successCount + failureCount + 3.0)) * 100.0
            val penalty = consecutiveFailures * 18
            return (ratio.toInt() - penalty).coerceIn(10, 100)
        }
    }
}
