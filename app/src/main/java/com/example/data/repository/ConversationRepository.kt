package com.example.data.repository

import com.example.data.firebase.FirebaseManager
import com.example.data.local.ChatDao
import com.example.data.local.ChatMessageEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class ConversationRepository(
    private val chatDao: ChatDao,
    private val firebaseManager: FirebaseManager
) {
    fun observeMessages(limit: Int): Flow<List<ChatMessageEntity>> {
        // Query returns DESC for efficient LIMIT pagination; reverse for chronological display.
        return chatDao.observeRecentMessages(limit).map { it.reversed() }
    }

    fun observeTotalCount(): Flow<Int> = chatDao.observeTotalCount()

    suspend fun getRecentHistoryForContext(limit: Int = 14): List<ChatMessageEntity> {
        return chatDao.getRecentMessagesSync(limit).reversed()
    }

    suspend fun addMessage(message: ChatMessageEntity) {
        chatDao.insertMessage(message)
        if (!message.isError && message.role != "system") {
            val synced = firebaseManager.syncChatMessage(message)
            if (synced) {
                chatDao.markSynced(message.id)
            }
        }
    }

    suspend fun syncPendingToCloud(): Int {
        val pending = chatDao.getUnsyncedMessages()
        var syncedCount = 0
        for (msg in pending) {
            if (firebaseManager.syncChatMessage(msg)) {
                chatDao.markSynced(msg.id)
                syncedCount++
            }
        }
        return syncedCount
    }

    suspend fun pullAndMergeFromCloud(limit: Int = 60): Int {
        val remoteMessages = firebaseManager.fetchRemoteChatHistory(limit)
        var mergedCount = 0
        for (remote in remoteMessages) {
            val existing = chatDao.getMessageById(remote.id)
            if (existing == null || existing.syncedToCloud) {
                chatDao.insertMessage(remote)
                mergedCount++
            }
        }
        return mergedCount
    }

    suspend fun syncWithCloud(): Int {
        val pushed = syncPendingToCloud()
        val pulled = pullAndMergeFromCloud()
        return pushed + pulled
    }

    suspend fun clearConversation(): Boolean {
        chatDao.clearAll()
        return firebaseManager.clearCloudChatHistory()
    }
}
