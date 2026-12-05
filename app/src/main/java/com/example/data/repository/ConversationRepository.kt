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

    suspend fun clearConversation(): Boolean {
        chatDao.clearAll()
        return firebaseManager.clearCloudChatHistory()
    }
}
