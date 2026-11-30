package com.salesassistant.core.database

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters

@Database(
    entities = [
        CustomerEntity::class, CallEntity::class, RecordingEntity::class, TranscriptEntity::class,
        CallAnalysisEntity::class, InteractionEntity::class, CustomerMemoryEntity::class,
        ActionEntity::class, ReminderEntity::class, AiFeedbackEntity::class, DraftEntity::class,
        ScanStateEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun customerDao(): CustomerDao
    abstract fun callDao(): CallDao
    abstract fun recordingDao(): RecordingDao
    abstract fun transcriptDao(): TranscriptDao
    abstract fun analysisDao(): AnalysisDao
    abstract fun interactionDao(): InteractionDao
    abstract fun memoryDao(): MemoryDao
    abstract fun actionDao(): ActionDao
    abstract fun reminderDao(): ReminderDao
    abstract fun feedbackDao(): FeedbackDao
    abstract fun draftDao(): DraftDao
    abstract fun scanStateDao(): ScanStateDao

    companion object {
        const val NAME = "sales_assistant.db"
        // Future schema changes: add Migration objects here. Release builds never use destructive fallback.
        val MIGRATIONS = emptyArray<androidx.room.migration.Migration>()
    }
}
