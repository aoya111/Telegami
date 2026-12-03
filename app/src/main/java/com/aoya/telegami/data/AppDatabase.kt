package com.aoya.telegami.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.RoomDatabase.JournalMode
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(entities = [DeletedMessage::class], version = 2, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun deletedMessageDao(): DeletedMessageDao

    companion object {
        @Volatile
        private var dbInstance: AppDatabase? = null

        // v2 adds the dialogId/createdAt indices used by per-chat loads and
        // retention.
        private val MIGRATION_1_2 =
            object : Migration(1, 2) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("CREATE INDEX IF NOT EXISTS index_DeletedMessage_dialogId ON DeletedMessage(dialogId)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS index_DeletedMessage_createdAt ON DeletedMessage(createdAt)")
                }
            }

        fun getDatabase(context: Context): AppDatabase =
            dbInstance ?: synchronized(this) {
                val instance =
                    Room
                        .databaseBuilder(
                            context,
                            AppDatabase::class.java,
                            "telegami",
                        ).addMigrations(MIGRATION_1_2)
                        // The module loads into every Telegram process, so more
                        // than one may open this file.
                        .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                        .enableMultiInstanceInvalidation()
                        .build()
                dbInstance = instance
                instance
            }
    }
}
