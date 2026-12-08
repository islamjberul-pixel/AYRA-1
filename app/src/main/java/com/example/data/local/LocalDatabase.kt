package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        ChatMessageEntity::class,
        MemoryEntity::class,
        NoteEntity::class,
        ReminderEntity::class,
        TaskCheckpointEntity::class,
        ActionTimelineEntity::class
    ],
    version = 2,
    exportSchema = false
)
abstract class LocalDatabase : RoomDatabase() {
    abstract fun chatDao(): ChatDao
    abstract fun memoryDao(): MemoryDao
    abstract fun noteDao(): NoteDao
    abstract fun reminderDao(): ReminderDao
    abstract fun taskCheckpointDao(): TaskCheckpointDao
    abstract fun actionTimelineDao(): ActionTimelineDao

    companion object {
        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE chat_messages ADD COLUMN voiceDurationMs INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE chat_messages ADD COLUMN transcriptSource TEXT NOT NULL DEFAULT 'text'")
                db.execSQL("ALTER TABLE chat_messages ADD COLUMN timelineTaskId TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE chat_messages ADD COLUMN actionStatusLabel TEXT NOT NULL DEFAULT ''")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `task_checkpoints` (
                        `taskId` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `intentName` TEXT NOT NULL,
                        `targetPackage` TEXT NOT NULL DEFAULT '',
                        `queryOrArgsJson` TEXT NOT NULL DEFAULT '',
                        `completedStepsJson` TEXT NOT NULL DEFAULT '[]',
                        `executedActionIdsJson` TEXT NOT NULL DEFAULT '[]',
                        `completedStepCount` INTEGER NOT NULL DEFAULT 0,
                        `totalSteps` INTEGER NOT NULL DEFAULT 1,
                        `currentStepLabel` TEXT NOT NULL DEFAULT '',
                        `lastUserCommand` TEXT NOT NULL DEFAULT '',
                        `status` TEXT NOT NULL DEFAULT 'RUNNING',
                        `requiresSensitiveConfirm` INTEGER NOT NULL DEFAULT 0,
                        `updatedAtMs` INTEGER NOT NULL,
                        `syncedToCloud` INTEGER NOT NULL DEFAULT 0,
                        PRIMARY KEY(`taskId`)
                    )
                    """.trimIndent()
                )

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `action_timeline` (
                        `id` TEXT NOT NULL,
                        `taskId` TEXT NOT NULL,
                        `turnId` TEXT NOT NULL DEFAULT '',
                        `actionId` TEXT NOT NULL,
                        `stepLabel` TEXT NOT NULL,
                        `previousState` TEXT NOT NULL DEFAULT '',
                        `currentState` TEXT NOT NULL DEFAULT '',
                        `expectedResult` TEXT NOT NULL DEFAULT '',
                        `actualResult` TEXT NOT NULL DEFAULT '',
                        `errorMessage` TEXT NOT NULL DEFAULT '',
                        `retryCount` INTEGER NOT NULL DEFAULT 0,
                        `status` TEXT NOT NULL DEFAULT 'PENDING',
                        `createdAtMs` INTEGER NOT NULL,
                        `syncedToCloud` INTEGER NOT NULL DEFAULT 0,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
            }
        }

        @Volatile
        private var INSTANCE: LocalDatabase? = null

        fun getInstance(context: Context): LocalDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    LocalDatabase::class.java,
                    "ayra_ai_local.db"
                )
                    .addMigrations(MIGRATION_1_2)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
