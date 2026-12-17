package com.example.ai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Collections
import java.util.UUID

enum class RespondingAiRole(val labelBn: String, val badgeText: String) {
    PRIMARY("Primary AI (OpenRouter 1)", "Primary AI"),
    BACKUP("Backup AI (OpenRouter 2)", "Backup AI")
}

data class DualAiTurnResult(
    val actionId: String,
    val respondingRole: RespondingAiRole,
    val outcome: AiTurnOutcome,
    val failoverTriggered: Boolean,
    val failoverReason: String? = null,
    val latencyMs: Long
)

data class DualAiStreamResult(
    val actionId: String,
    val respondingRole: RespondingAiRole,
    val result: Result<Pair<String, com.example.data.repository.AiProviderType>>,
    val failoverTriggered: Boolean,
    val failoverReason: String? = null
)

/**
 * Central Arbitration Controller for Dual OpenRouter AI (Primary AI 1 + Backup AI 2):
 * - Single hardware voice input transcript is shared between both pipelines (no 2nd physical mic).
 * - Primary AI answers first unless Backup AI is explicitly requested (`preferBackupAi = true`)
 *   or Primary fails / exceeds primary timeout deadline.
 * - Strict SpeakerLock guarantees Primary AI and Backup AI NEVER speak simultaneously.
 * - Global actionId deduplication guarantees NO command ever runs twice.
 */
class DualAiArbitrationController(
    private val primaryDeadlineMs: Long = 16_000L
) {
    private val speakerLock = Mutex()
    private val executedActionIds: MutableSet<String> =
        Collections.synchronizedSet(LinkedHashSet())

    @Volatile
    private var activeSpeakerRole: RespondingAiRole? = null

    fun createActionId(): String = UUID.randomUUID().toString()

    /**
     * Atomically claims an actionId for execution. Returns false if already claimed/executed.
     */
    fun tryAcquireActionId(actionId: String): Boolean {
        if (actionId.isBlank()) return false
        synchronized(executedActionIds) {
            if (actionId in executedActionIds) return false
            if (executedActionIds.size > 200) {
                val iter = executedActionIds.iterator()
                if (iter.hasNext()) {
                    iter.next()
                    iter.remove()
                }
            }
            return executedActionIds.add(actionId)
        }
    }

    fun hasExecutedActionId(actionId: String): Boolean =
        actionId.isNotBlank() && actionId in executedActionIds

    fun currentSpeakerRole(): RespondingAiRole? = activeSpeakerRole

    suspend fun <T> withSpeakerLock(
        role: RespondingAiRole,
        block: suspend () -> T
    ): T {
        return speakerLock.withLock {
            activeSpeakerRole = role
            try {
                block()
            } finally {
                if (activeSpeakerRole == role) {
                    activeSpeakerRole = null
                }
            }
        }
    }

    /**
     * Arbitrates structured intent planning between Primary AI and Backup AI.
     * On Primary failure or deadline expiration, cancels Primary and transitions seamlessly to Backup AI.
     */
    suspend fun arbitratePlanTurn(
        hasBackupReady: Boolean,
        preferBackupAi: Boolean = false,
        actionId: String = createActionId(),
        runPrimary: suspend () -> AiTurnOutcome,
        runBackup: suspend () -> AiTurnOutcome
    ): DualAiTurnResult {
        val startMs = System.currentTimeMillis()
        if (preferBackupAi && hasBackupReady) {
            val backupOutcome = runBackup()
            if (backupOutcome is AiTurnOutcome.PlanSuccess) {
                return DualAiTurnResult(
                    actionId = actionId,
                    respondingRole = RespondingAiRole.BACKUP,
                    outcome = backupOutcome,
                    failoverTriggered = false,
                    latencyMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                )
            }
        }

        val primaryOutcome = try {
            withTimeoutOrNull(primaryDeadlineMs) {
                runPrimary()
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            AiTurnOutcome.Error(e.localizedMessage ?: "Primary AI ত্রুটি")
        }

        if (primaryOutcome is AiTurnOutcome.PlanSuccess) {
            return DualAiTurnResult(
                actionId = actionId,
                respondingRole = RespondingAiRole.PRIMARY,
                outcome = primaryOutcome,
                failoverTriggered = false,
                latencyMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
            )
        }

        val failureReason = when (primaryOutcome) {
            null -> "Primary AI নির্ধারিত সময়ে (${primaryDeadlineMs / 1000}s) উত্তর দেয়নি"
            is AiTurnOutcome.Error -> primaryOutcome.message
            is AiTurnOutcome.PlanSuccess -> "Primary AI ব্যর্থ হয়েছে"
        }

        if (!hasBackupReady) {
            return DualAiTurnResult(
                actionId = actionId,
                respondingRole = RespondingAiRole.PRIMARY,
                outcome = primaryOutcome ?: AiTurnOutcome.Error(failureReason),
                failoverTriggered = false,
                latencyMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
            )
        }

        val backupOutcome = try {
            runBackup()
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            AiTurnOutcome.Error(e.localizedMessage ?: "Backup AI ত্রুটি")
        }

        val chosenRole = if (backupOutcome is AiTurnOutcome.PlanSuccess) {
            RespondingAiRole.BACKUP
        } else {
            RespondingAiRole.PRIMARY
        }
        return DualAiTurnResult(
            actionId = actionId,
            respondingRole = chosenRole,
            outcome = backupOutcome,
            failoverTriggered = true,
            failoverReason = failureReason,
            latencyMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
        )
    }

    private class PreFirstTokenTimeoutException :
        CancellationException("Primary AI নির্ধারিত সময়ে প্রথম টোকেন পাঠায়নি")

    /**
     * Arbitrates streaming conversational turn. Backup AI takes over ONLY if Primary fails
     * or times out BEFORE emitting partial tokens/sentences to TTS or UI.
     */
    suspend fun arbitrateStreamingTurn(
        hasBackupReady: Boolean,
        preferBackupAi: Boolean = false,
        actionId: String = createActionId(),
        hasEmittedOutput: () -> Boolean = { false },
        runPrimary: suspend () -> Result<Pair<String, com.example.data.repository.AiProviderType>>,
        runBackup: suspend () -> Result<Pair<String, com.example.data.repository.AiProviderType>>
    ): DualAiStreamResult {
        if (preferBackupAi && hasBackupReady) {
            val backupRes = runBackup()
            if (backupRes.isSuccess) {
                return DualAiStreamResult(
                    actionId = actionId,
                    respondingRole = RespondingAiRole.BACKUP,
                    result = backupRes,
                    failoverTriggered = false
                )
            }
        }

        var primaryAlreadyStreamed = false
        val primaryRes: Result<Pair<String, com.example.data.repository.AiProviderType>> = try {
            coroutineScope {
                val primaryJob = async { runPrimary() }
                val firstTokenWatchdog = launch {
                    delay(primaryDeadlineMs)
                    if (!hasEmittedOutput()) {
                        primaryJob.cancel(PreFirstTokenTimeoutException())
                    }
                }
                try {
                    val outcome = primaryJob.await()
                    if (hasEmittedOutput() || outcome.exceptionOrNull() is AlreadyStreamedException) {
                        primaryAlreadyStreamed = true
                    }
                    outcome
                } finally {
                    firstTokenWatchdog.cancel()
                }
            }
        } catch (_: PreFirstTokenTimeoutException) {
            primaryAlreadyStreamed = hasEmittedOutput()
            Result.failure(IllegalStateException("Primary AI সময়সীমা অতিক্রম করেছে"))
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            if (e is AlreadyStreamedException || hasEmittedOutput()) {
                primaryAlreadyStreamed = true
            }
            Result.failure(if (primaryAlreadyStreamed && e !is AlreadyStreamedException) {
                AlreadyStreamedException(e.localizedMessage ?: "Primary AI স্ট্রিম ব্যাহত হয়েছে")
            } else {
                e
            })
        }

        if (primaryRes.isSuccess) {
            return DualAiStreamResult(
                actionId = actionId,
                respondingRole = RespondingAiRole.PRIMARY,
                result = primaryRes,
                failoverTriggered = false
            )
        }

        val err = primaryRes.exceptionOrNull()
        if (err is AlreadyStreamedException || hasEmittedOutput()) {
            primaryAlreadyStreamed = true
        }
        val finalPrimaryRes = if (primaryAlreadyStreamed && err !is AlreadyStreamedException) {
            Result.failure(
                AlreadyStreamedException(
                    err?.localizedMessage ?: "স্ট্রিম উত্তর সম্পূর্ণ হওয়ার আগেই সংযোগ বিচ্ছিন্ন হয়েছে।"
                )
            )
        } else {
            primaryRes
        }
        if (!hasBackupReady || primaryAlreadyStreamed) {
            return DualAiStreamResult(
                actionId = actionId,
                respondingRole = RespondingAiRole.PRIMARY,
                result = finalPrimaryRes,
                failoverTriggered = false
            )
        }

        val backupRes = runBackup()
        return DualAiStreamResult(
            actionId = actionId,
            respondingRole = if (backupRes.isSuccess) RespondingAiRole.BACKUP else RespondingAiRole.PRIMARY,
            result = backupRes,
            failoverTriggered = true,
            failoverReason = err?.localizedMessage
        )
    }

    fun resetForTest() {
        synchronized(executedActionIds) {
            executedActionIds.clear()
        }
        activeSpeakerRole = null
    }
}
