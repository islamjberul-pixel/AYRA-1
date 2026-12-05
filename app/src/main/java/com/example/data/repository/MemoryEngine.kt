package com.example.data.repository

import com.example.data.firebase.FirebaseManager
import com.example.data.local.MemoryDao
import com.example.data.local.MemoryEntity
import com.example.data.local.NoteDao
import com.example.data.local.NoteEntity
import com.example.data.local.ReminderDao
import com.example.data.local.ReminderEntity
import kotlinx.coroutines.flow.Flow

class MemoryEngine(
    private val memoryDao: MemoryDao,
    private val noteDao: NoteDao,
    private val reminderDao: ReminderDao,
    private val firebaseManager: FirebaseManager
) {
    val allMemories: Flow<List<MemoryEntity>> = memoryDao.observeAllMemories()
    val allNotes: Flow<List<NoteEntity>> = noteDao.observeAllNotes()
    val allReminders: Flow<List<ReminderEntity>> = reminderDao.observeAllReminders()

    suspend fun getTopMemories(limit: Int = 12): List<MemoryEntity> {
        return memoryDao.getTopMemoriesSync(limit)
    }

    suspend fun saveMemory(content: String, category: String = "general"): MemoryEntity {
        val entity = MemoryEntity(
            content = content.trim(),
            category = category,
            syncedToCloud = false
        )
        memoryDao.insertMemory(entity)
        if (firebaseManager.syncMemory(entity)) {
            memoryDao.markSynced(entity.id)
        }
        return entity
    }

    suspend fun deleteMemory(id: String) {
        memoryDao.deleteMemoryById(id)
        firebaseManager.deleteCloudMemory(id)
    }

    suspend fun clearAllMemories() {
        memoryDao.clearAll()
    }

    suspend fun syncFromCloud() {
        val remoteMemories = firebaseManager.fetchRemoteMemories()
        remoteMemories.forEach { remote ->
            memoryDao.insertMemory(remote)
        }
    }

    suspend fun upsertNote(title: String, content: String, existingId: String? = null): NoteEntity {
        val now = System.currentTimeMillis()
        val existing = existingId?.let { noteDao.getNoteById(it) }
        val note = NoteEntity(
            id = existing?.id ?: java.util.UUID.randomUUID().toString(),
            title = title.trim().ifBlank { "Untitled Note" },
            content = content.trim(),
            createdAt = existing?.createdAt ?: now,
            updatedAt = now,
            syncedToCloud = false
        )
        noteDao.upsertNote(note)
        if (firebaseManager.syncNote(note)) {
            noteDao.markSynced(note.id)
        }
        return note
    }

    suspend fun deleteNote(id: String) {
        noteDao.deleteNoteById(id)
        firebaseManager.deleteCloudNote(id)
    }

    suspend fun saveReminder(reminder: ReminderEntity): ReminderEntity {
        reminderDao.upsertReminder(reminder)
        if (firebaseManager.syncReminder(reminder)) {
            reminderDao.markSynced(reminder.id)
        }
        return reminder
    }

    suspend fun markReminderCompleted(id: String, completed: Boolean) {
        val existing = reminderDao.getReminderById(id) ?: return
        val updated = existing.copy(isCompleted = completed, syncedToCloud = false)
        reminderDao.updateReminder(updated)
        if (firebaseManager.syncReminder(updated)) {
            reminderDao.markSynced(updated.id)
        }
    }

    suspend fun cancelReminderRecord(id: String) {
        val existing = reminderDao.getReminderById(id) ?: return
        val updated = existing.copy(isCancelled = true, syncedToCloud = false)
        reminderDao.updateReminder(updated)
        if (firebaseManager.syncReminder(updated)) {
            reminderDao.markSynced(updated.id)
        }
    }

    suspend fun deleteReminder(id: String) {
        reminderDao.deleteReminderById(id)
        firebaseManager.deleteCloudReminder(id)
    }

    suspend fun getActiveFutureReminders(): List<ReminderEntity> {
        return reminderDao.getActiveFutureReminders(System.currentTimeMillis())
    }
}
