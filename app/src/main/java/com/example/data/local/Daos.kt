package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ChatDao {
    @Query("SELECT * FROM chat_messages ORDER BY timestamp DESC LIMIT :limit")
    fun observeRecentMessages(limit: Int): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM chat_messages ORDER BY timestamp DESC LIMIT :limit")
    suspend fun getRecentMessagesSync(limit: Int): List<ChatMessageEntity>

    @Query("SELECT * FROM chat_messages WHERE syncedToCloud = 0 AND isError = 0 AND role != 'system' ORDER BY timestamp ASC LIMIT 100")
    suspend fun getUnsyncedMessages(): List<ChatMessageEntity>

    @Query("SELECT * FROM chat_messages WHERE id = :id")
    suspend fun getMessageById(id: String): ChatMessageEntity?

    @Query("SELECT COUNT(*) FROM chat_messages")
    fun observeTotalCount(): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(message: ChatMessageEntity)

    @Query("UPDATE chat_messages SET syncedToCloud = 1 WHERE id = :id")
    suspend fun markSynced(id: String)

    @Query("DELETE FROM chat_messages")
    suspend fun clearAll()
}

@Dao
interface MemoryDao {
    @Query("SELECT * FROM memories ORDER BY updatedAt DESC")
    fun observeAllMemories(): Flow<List<MemoryEntity>>

    @Query("SELECT * FROM memories ORDER BY updatedAt DESC LIMIT :limit")
    suspend fun getTopMemoriesSync(limit: Int): List<MemoryEntity>

    @Query("SELECT * FROM memories WHERE syncedToCloud = 0")
    suspend fun getUnsyncedMemories(): List<MemoryEntity>

    @Query("SELECT * FROM memories WHERE id = :id")
    suspend fun getMemoryById(id: String): MemoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMemory(memory: MemoryEntity)

    @Query("DELETE FROM memories WHERE id = :id")
    suspend fun deleteMemoryById(id: String)

    @Query("UPDATE memories SET syncedToCloud = 1 WHERE id = :id")
    suspend fun markSynced(id: String)

    @Query("DELETE FROM memories")
    suspend fun clearAll()
}

@Dao
interface NoteDao {
    @Query("SELECT * FROM notes ORDER BY updatedAt DESC")
    fun observeAllNotes(): Flow<List<NoteEntity>>

    @Query("SELECT * FROM notes WHERE syncedToCloud = 0")
    suspend fun getUnsyncedNotes(): List<NoteEntity>

    @Query("SELECT * FROM notes WHERE id = :id")
    suspend fun getNoteById(id: String): NoteEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertNote(note: NoteEntity)

    @Query("DELETE FROM notes WHERE id = :id")
    suspend fun deleteNoteById(id: String)

    @Query("UPDATE notes SET syncedToCloud = 1 WHERE id = :id")
    suspend fun markSynced(id: String)
}

@Dao
interface ReminderDao {
    @Query("SELECT * FROM reminders ORDER BY isCompleted ASC, triggerAtMillis ASC")
    fun observeAllReminders(): Flow<List<ReminderEntity>>

    @Query("SELECT * FROM reminders WHERE syncedToCloud = 0")
    suspend fun getUnsyncedReminders(): List<ReminderEntity>

    @Query("SELECT * FROM reminders WHERE isCompleted = 0 AND isCancelled = 0 AND triggerAtMillis > :nowMillis")
    suspend fun getActiveFutureReminders(nowMillis: Long): List<ReminderEntity>

    @Query("SELECT * FROM reminders WHERE id = :id")
    suspend fun getReminderById(id: String): ReminderEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertReminder(reminder: ReminderEntity)

    @Update
    suspend fun updateReminder(reminder: ReminderEntity)

    @Query("DELETE FROM reminders WHERE id = :id")
    suspend fun deleteReminderById(id: String)

    @Query("UPDATE reminders SET syncedToCloud = 1 WHERE id = :id")
    suspend fun markSynced(id: String)
}

@Dao
interface TaskCheckpointDao {
    @Query("SELECT * FROM task_checkpoints ORDER BY updatedAtMs DESC")
    fun observeAllCheckpoints(): Flow<List<TaskCheckpointEntity>>

    @Query("SELECT * FROM task_checkpoints WHERE status IN ('INTERRUPTED', 'PAUSED') ORDER BY updatedAtMs DESC LIMIT 1")
    fun observeLatestRecoverable(): Flow<TaskCheckpointEntity?>

    @Query("SELECT * FROM task_checkpoints WHERE status IN ('INTERRUPTED', 'PAUSED') ORDER BY updatedAtMs DESC LIMIT 1")
    suspend fun getLatestRecoverableSync(): TaskCheckpointEntity?

    @Query("SELECT * FROM task_checkpoints WHERE taskId = :taskId")
    suspend fun getCheckpointById(taskId: String): TaskCheckpointEntity?

    @Query("SELECT * FROM task_checkpoints WHERE syncedToCloud = 0")
    suspend fun getUnsyncedCheckpoints(): List<TaskCheckpointEntity>

    @Query("UPDATE task_checkpoints SET status = 'INTERRUPTED', syncedToCloud = 0, updatedAtMs = :nowMs WHERE status = 'RUNNING'")
    suspend fun markStaleRunningAsInterrupted(nowMs: Long = System.currentTimeMillis()): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCheckpoint(checkpoint: TaskCheckpointEntity)

    @Query("UPDATE task_checkpoints SET syncedToCloud = 1 WHERE taskId = :taskId")
    suspend fun markSynced(taskId: String)

    @Query("DELETE FROM task_checkpoints WHERE taskId = :taskId")
    suspend fun deleteById(taskId: String)

    @Query("DELETE FROM task_checkpoints")
    suspend fun clearAll()
}

@Dao
interface ActionTimelineDao {
    @Query("SELECT * FROM action_timeline ORDER BY createdAtMs DESC LIMIT :limit")
    fun observeRecentEvents(limit: Int = 80): Flow<List<ActionTimelineEntity>>

    @Query("SELECT * FROM action_timeline WHERE taskId = :taskId ORDER BY createdAtMs ASC")
    suspend fun getByTaskIdSync(taskId: String): List<ActionTimelineEntity>

    @Query("SELECT * FROM action_timeline WHERE id = :id")
    suspend fun getByIdSync(id: String): ActionTimelineEntity?

    @Query("SELECT * FROM action_timeline WHERE syncedToCloud = 0 ORDER BY createdAtMs ASC LIMIT 80")
    suspend fun getUnsyncedEvents(): List<ActionTimelineEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertEvent(event: ActionTimelineEntity)

    @Query("UPDATE action_timeline SET syncedToCloud = 1 WHERE id = :id")
    suspend fun markSynced(id: String)

    @Query("DELETE FROM action_timeline")
    suspend fun clearAll()
}
