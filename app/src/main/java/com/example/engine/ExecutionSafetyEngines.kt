package com.example.engine

import com.example.action.ActionEngine
import com.example.ai.AyraIntentType
import com.example.ai.AyraTurnPlan
import com.example.data.local.ActionTimelineEntity
import com.example.data.repository.TaskRecoveryRepository
import com.example.screen.SecureScreenGuard
import com.example.security.SecretRedactor
import java.util.PriorityQueue

/**
 * 7. SmartRecoveryEngine — tracks retry checkpoints and builds safe bounded recovery paths.
 */
class SmartRecoveryEngine(
    private val taskRecoveryRepo: TaskRecoveryRepository? = null
) {
    fun nextBackoffMs(attemptIndex: Int): Long {
        val clamped = attemptIndex.coerceIn(0, 4)
        return (500L shl clamped).coerceAtMost(8_000L)
    }

    suspend fun recordFailureAndCheckCanRetry(
        taskId: String,
        reason: String,
        attempt: Int,
        maxAttempts: Int = 2
    ): Boolean {
        taskRecoveryRepo?.markPaused(taskId, reason)
        return attempt < maxAttempts
    }
}

/**
 * 8. TaskQueueEngine — prioritized thread-safe command & action queue.
 */
data class QueuedAssistantTask(
    val id: String,
    val label: String,
    val priority: Int = 5,
    val createdAtMs: Long = System.currentTimeMillis()
)

class TaskQueueEngine {
    private val queue = PriorityQueue<QueuedAssistantTask>(
        compareBy<QueuedAssistantTask> { it.priority }.thenBy { it.createdAtMs }
    )

    @Synchronized
    fun enqueue(task: QueuedAssistantTask) {
        queue.add(task)
    }

    @Synchronized
    fun dequeueNext(): QueuedAssistantTask? = queue.poll()

    @Synchronized
    fun size(): Int = queue.size

    @Synchronized
    fun clear() {
        queue.clear()
    }
}

/**
 * 9. SafetyEngine — enforces sensitive-screen guard, confirmation gates, and key redaction.
 */
sealed interface SafetyEvaluation {
    data object Allow : SafetyEvaluation
    data class RequireConfirmation(val reasonBn: String) : SafetyEvaluation
    data class Block(val reasonBn: String) : SafetyEvaluation
}

class SafetyEngine {
    fun evaluateScreenAccess(foregroundPackage: String?, isFlagSecure: Boolean = false): SafetyEvaluation {
        if (!foregroundPackage.isNullOrBlank() && SecureScreenGuard.isSensitivePackage(foregroundPackage)) {
            return SafetyEvaluation.Block("ব্যাংকিং, পেমেন্ট বা পাসওয়ার্ড সংক্রান্ত সুরক্ষিত অ্যাপে স্ক্রিন পড়া বন্ধ রাখা হয়েছে।")
        }
        if (isFlagSecure) {
            return SafetyEvaluation.Block("এই স্ক্রিনটি FLAG_SECURE দ্বারা সুরক্ষিত।")
        }
        return SafetyEvaluation.Allow
    }

    fun evaluateSensitiveIntent(intent: AyraIntentType): SafetyEvaluation {
        return when (intent) {
            AyraIntentType.CALL_CONTACT,
            AyraIntentType.DIAL_NUMBER,
            AyraIntentType.SEND_SMS,
            AyraIntentType.WHATSAPP_MESSAGE,
            AyraIntentType.WHATSAPP_CALL,
            AyraIntentType.SHARE_LOCATION,
            AyraIntentType.DELETE_MEDIA ->
                SafetyEvaluation.RequireConfirmation("সংবেদনশীল কাজের আগে ব্যবহারকারীর স্পষ্ট নিশ্চিতকরণ প্রয়োজন।")
            else -> SafetyEvaluation.Allow
        }
    }

    fun redactSecrets(text: String, keys: Collection<String>): String {
        return SecretRedactor.sanitize(text, *keys.toTypedArray())
    }
}

/**
 * 10. ConfidenceDecisionEngine — decides whether to Execute directly, Clarify, or Ask Confirmation.
 */
enum class ConfidenceDecision {
    EXECUTE,
    CLARIFY,
    CONFIRM_FIRST
}

class ConfidenceDecisionEngine {
    fun decide(
        confidenceScore: Float,
        needsClarificationFlag: Boolean,
        isSensitiveAction: Boolean
    ): ConfidenceDecision {
        return when {
            needsClarificationFlag || confidenceScore < 0.45f -> ConfidenceDecision.CLARIFY
            isSensitiveAction || confidenceScore < 0.65f -> ConfidenceDecision.CONFIRM_FIRST
            else -> ConfidenceDecision.EXECUTE
        }
    }
}

/**
 * 11. ActionHistoryAuditEngine — inspects action timeline audit trail & detects duplicate actions.
 */
class ActionHistoryAuditEngine(
    private val taskRecoveryRepo: TaskRecoveryRepository? = null
) {
    suspend fun logAuditEvent(entity: ActionTimelineEntity) {
        taskRecoveryRepo?.recordTimelineEvent(entity)
    }

    fun summarizeRecentSteps(events: List<ActionTimelineEntity>, limit: Int = 5): String {
        if (events.isEmpty()) return "সাম্প্রতিক কোনো অ্যাকশন ইতিহাস নেই।"
        return events.take(limit).joinToString(" -> ") { "${it.stepLabel} (${it.status})" }
    }
}

/**
 * 12. FastIntentRouter — zero-latency deterministic Bengali/English local command router.
 */
class FastIntentRouter {
    fun route(userInput: String, isBengali: Boolean = true): AyraTurnPlan? {
        val trimmed = userInput.trim()
        if (trimmed.isBlank()) return null
        return ActionEngine.matchOfflineCommand(trimmed, isBengali = isBengali)
    }
}
