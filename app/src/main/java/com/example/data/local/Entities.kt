package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey
import java.util.UUID

@Entity(tableName = "chat_messages")
data class ChatMessageEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val role: String, // "user", "assistant", "system"
    val text: String,
    val languageTag: String = "en", // "bn", "banglish", "en"
    val attachmentUri: String? = null,
    val actionSummary: String? = null,
    val isError: Boolean = false,
    val timestamp: Long = System.currentTimeMillis(),
    val syncedToCloud: Boolean = false,
    val voiceDurationMs: Long = 0L,
    val transcriptSource: String = "text", // "text", "voice_live", "voice_message"
    val timelineTaskId: String = "",
    val actionStatusLabel: String = ""
)

@Entity(tableName = "memories")
data class MemoryEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val content: String,
    val category: String = "general", // "preference", "fact", "contact_note", "general"
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val syncedToCloud: Boolean = false
)

@Entity(tableName = "notes")
data class NoteEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val title: String,
    val content: String,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val syncedToCloud: Boolean = false
)

@Entity(tableName = "reminders")
data class ReminderEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val requestCode: Int = (System.currentTimeMillis() and 0x7FFFFFFF).toInt(),
    val title: String,
    val notes: String = "",
    val triggerAtMillis: Long,
    val isCompleted: Boolean = false,
    val isCancelled: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val syncedToCloud: Boolean = false
)

@Entity(tableName = "task_checkpoints")
data class TaskCheckpointEntity(
    @PrimaryKey val taskId: String = UUID.randomUUID().toString(),
    val title: String,
    val intentName: String,
    val targetPackage: String = "",
    val queryOrArgsJson: String = "",
    val completedStepsJson: String = "[]",
    val executedActionIdsJson: String = "[]",
    val completedStepCount: Int = 0,
    val totalSteps: Int = 1,
    val currentStepLabel: String = "",
    val lastUserCommand: String = "",
    val status: String = "RUNNING", // "RUNNING", "PAUSED", "INTERRUPTED", "COMPLETED", "CANCELLED"
    val requiresSensitiveConfirm: Boolean = false,
    val updatedAtMs: Long = System.currentTimeMillis(),
    val syncedToCloud: Boolean = false
)

@Entity(tableName = "action_timeline")
data class ActionTimelineEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val taskId: String,
    val turnId: String = "",
    val actionId: String,
    val stepLabel: String,
    val previousState: String = "",
    val currentState: String = "",
    val expectedResult: String = "",
    val actualResult: String = "",
    val errorMessage: String = "",
    val retryCount: Int = 0,
    val status: String = "PENDING", // "PENDING", "RUNNING", "SUCCESS", "FAILED", "CANCELLED", "WAITING_USER"
    val createdAtMs: Long = System.currentTimeMillis(),
    val syncedToCloud: Boolean = false
)
