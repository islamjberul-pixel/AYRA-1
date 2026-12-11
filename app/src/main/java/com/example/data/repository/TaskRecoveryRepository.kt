package com.example.data.repository

import com.example.data.firebase.FirebaseManager
import com.example.data.local.ActionTimelineDao
import com.example.data.local.ActionTimelineEntity
import com.example.data.local.TaskCheckpointDao
import com.example.data.local.TaskCheckpointEntity
import com.example.screen.SecureScreenGuard
import kotlinx.coroutines.flow.Flow
import org.json.JSONArray

/**
 * Manages durable Task Checkpoints and Action Timeline records across Room v2 and Firebase RTDB.
 *
 * CRITICAL SAFETY GUARANTEE:
 * - On app startup (`restoreOnStartup()`), any stale `RUNNING` checkpoints left behind by a crash
 *   or force-kill are atomically transitioned to `INTERRUPTED`.
 * - NEVER auto-resumes or auto-executes tasks on boot/startup. Recovery is STRICTLY MANUAL via
 *   explicit user click or explicit voice/text resume commands.
 * - Filters out OTPs, passwords, PINs, card numbers, and secrets before persisting.
 */
class TaskRecoveryRepository(
    private val checkpointDao: TaskCheckpointDao,
    private val timelineDao: ActionTimelineDao,
    private val firebaseManager: FirebaseManager
) {
    val allCheckpoints: Flow<List<TaskCheckpointEntity>> = checkpointDao.observeAllCheckpoints()
    val latestRecoverableCheckpoint: Flow<TaskCheckpointEntity?> = checkpointDao.observeLatestRecoverable()
    val recentTimelineEvents: Flow<List<ActionTimelineEntity>> = timelineDao.observeRecentEvents(80)

    suspend fun restoreOnStartup(): TaskCheckpointEntity? {
        checkpointDao.markStaleRunningAsInterrupted(System.currentTimeMillis())
        return checkpointDao.getLatestRecoverableSync()
    }

    suspend fun getLatestRecoverableSync(): TaskCheckpointEntity? {
        return checkpointDao.getLatestRecoverableSync()
    }

    suspend fun getCheckpointById(taskId: String): TaskCheckpointEntity? {
        return checkpointDao.getCheckpointById(taskId)
    }

    suspend fun getTimelineForTask(taskId: String): List<ActionTimelineEntity> {
        return timelineDao.getByTaskIdSync(taskId)
    }

    suspend fun upsertCheckpoint(checkpoint: TaskCheckpointEntity): TaskCheckpointEntity {
        val sanitized = sanitizeCheckpoint(checkpoint).copy(syncedToCloud = false)
        checkpointDao.upsertCheckpoint(sanitized)
        if (firebaseManager.syncTaskCheckpoint(sanitized)) {
            checkpointDao.markSynced(sanitized.taskId)
        }
        return sanitized
    }

    suspend fun markPaused(taskId: String, stepLabel: String = ""): TaskCheckpointEntity? {
        val existing = checkpointDao.getCheckpointById(taskId) ?: return null
        val updated = existing.copy(
            status = "PAUSED",
            currentStepLabel = stepLabel.ifBlank { existing.currentStepLabel },
            updatedAtMs = System.currentTimeMillis(),
            syncedToCloud = false
        )
        return upsertCheckpoint(updated)
    }

    suspend fun markCompleted(taskId: String, summaryLabel: String = "সম্পন্ন"): TaskCheckpointEntity? {
        val existing = checkpointDao.getCheckpointById(taskId) ?: return null
        val updated = existing.copy(
            status = "COMPLETED",
            completedStepCount = existing.totalSteps.coerceAtLeast(existing.completedStepCount),
            currentStepLabel = summaryLabel,
            updatedAtMs = System.currentTimeMillis(),
            syncedToCloud = false
        )
        return upsertCheckpoint(updated)
    }

    suspend fun markCancelled(taskId: String): TaskCheckpointEntity? {
        val existing = checkpointDao.getCheckpointById(taskId) ?: return null
        val updated = existing.copy(
            status = "CANCELLED",
            currentStepLabel = "বাতিল করা হয়েছে",
            updatedAtMs = System.currentTimeMillis(),
            syncedToCloud = false
        )
        return upsertCheckpoint(updated)
    }

    suspend fun deleteCheckpoint(taskId: String) {
        checkpointDao.deleteById(taskId)
        firebaseManager.deleteCloudTaskCheckpoint(taskId)
    }

    suspend fun clearAllHistory() {
        checkpointDao.clearAll()
        timelineDao.clearAll()
    }

    suspend fun recordTimelineEvent(event: ActionTimelineEntity): ActionTimelineEntity {
        val sanitized = sanitizeTimelineEvent(event).copy(syncedToCloud = false)
        timelineDao.upsertEvent(sanitized)
        if (firebaseManager.syncActionTimeline(sanitized)) {
            timelineDao.markSynced(sanitized.id)
        }
        return sanitized
    }

    suspend fun syncPendingToCloud(): Int {
        var synced = 0
        for (cp in checkpointDao.getUnsyncedCheckpoints()) {
            if (firebaseManager.syncTaskCheckpoint(cp)) {
                checkpointDao.markSynced(cp.taskId)
                synced++
            }
        }
        for (ev in timelineDao.getUnsyncedEvents()) {
            if (firebaseManager.syncActionTimeline(ev)) {
                timelineDao.markSynced(ev.id)
                synced++
            }
        }
        return synced
    }

    suspend fun pullAndMergeFromCloud(): Int {
        var merged = 0
        for (remote in firebaseManager.fetchRemoteTaskCheckpoints()) {
            val local = checkpointDao.getCheckpointById(remote.taskId)
            val safeRemote = if (remote.status == "RUNNING") remote.copy(status = "INTERRUPTED") else remote
            if (local == null || (local.syncedToCloud && safeRemote.updatedAtMs >= local.updatedAtMs)) {
                checkpointDao.upsertCheckpoint(safeRemote)
                merged++
            }
        }
        for (remote in firebaseManager.fetchRemoteActionTimeline()) {
            val local = timelineDao.getByIdSync(remote.id)
            if (local == null) {
                timelineDao.upsertEvent(remote)
                merged++
            }
        }
        return merged
    }

    suspend fun syncFromCloud() {
        syncPendingToCloud()
        pullAndMergeFromCloud()
    }

    private fun sanitizeCheckpoint(cp: TaskCheckpointEntity): TaskCheckpointEntity {
        val safeTitle = redactIfSensitive(cp.title)
        val safeCmd = redactIfSensitive(cp.lastUserCommand)
        val safeQuery = redactIfSensitive(cp.queryOrArgsJson)
        val safeStep = redactIfSensitive(cp.currentStepLabel)
        return cp.copy(
            title = safeTitle,
            lastUserCommand = safeCmd,
            queryOrArgsJson = safeQuery,
            currentStepLabel = safeStep
        )
    }

    private fun sanitizeTimelineEvent(ev: ActionTimelineEntity): ActionTimelineEntity {
        return ev.copy(
            stepLabel = redactIfSensitive(ev.stepLabel),
            actualResult = redactIfSensitive(ev.actualResult),
            errorMessage = redactIfSensitive(ev.errorMessage)
        )
    }

    private fun redactIfSensitive(raw: String): String {
        if (raw.isBlank()) return ""
        return if (SecureScreenGuard.isSensitiveText(raw)) {
            "[সুরক্ষিত সংবেদনশীল তথ্য]"
        } else {
            raw
        }
    }

    companion object {
        fun decodeStringArray(json: String): List<String> {
            if (json.isBlank()) return emptyList()
            return runCatching {
                val arr = JSONArray(json)
                buildList {
                    for (i in 0 until arr.length()) {
                        val item = arr.optString(i).trim()
                        if (item.isNotBlank()) add(item)
                    }
                }
            }.getOrDefault(emptyList())
        }

        fun encodeStringArray(items: List<String>): String {
            val arr = JSONArray()
            items.distinct().forEach { if (it.isNotBlank()) arr.put(it) }
            return arr.toString()
        }

        fun hasActionExecuted(checkpoint: TaskCheckpointEntity?, actionId: String): Boolean {
            if (checkpoint == null || actionId.isBlank()) return false
            return actionId in decodeStringArray(checkpoint.executedActionIdsJson)
        }

        fun appendExecutedActionId(json: String, actionId: String): String {
            if (actionId.isBlank()) return json
            val existing = decodeStringArray(json)
            return encodeStringArray(existing + actionId)
        }

        fun isManualResumeCommand(rawInput: String): Boolean {
            val lower = rawInput.lowercase().trim()
            if (lower.isBlank()) return false
            return "আগের কাজটা" in lower ||
                "আগের কাজ" in lower ||
                "অসমাপ্ত কাজ" in lower ||
                "আগের search" in lower ||
                "আগের সার্চ" in lower ||
                "ওই কাজটা শেষ" in lower ||
                "কাজটা শেষ করো" in lower ||
                "চালিয়ে যাও" in lower ||
                "চালিয়ে যাও" in lower ||
                "resume করো" in lower ||
                "resume task" in lower ||
                "continue previous task" in lower
        }
    }
}
