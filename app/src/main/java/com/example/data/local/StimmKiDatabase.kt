package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        ChatSessionEntity::class,
        ChatMessageEntity::class,
        LocalModelEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class StimmKiDatabase : RoomDatabase() {
    abstract fun chatDao(): ChatDao
    abstract fun localModelDao(): LocalModelDao

    companion object {
        @Volatile
        private var INSTANCE: StimmKiDatabase? = null

        fun getInstance(context: Context): StimmKiDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    StimmKiDatabase::class.java,
                    "stimmki_local.db"
                ).build().also { INSTANCE = it }
            }
        }
    }
}
