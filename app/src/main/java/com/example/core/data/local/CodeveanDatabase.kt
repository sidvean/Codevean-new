package com.example.core.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        ProjectEntity::class,
        ChatSessionEntity::class,
        ChatMessageEntity::class,
        IssueEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class CodeveanDatabase : RoomDatabase() {

    abstract fun projectDao(): ProjectDao
    abstract fun chatSessionDao(): ChatSessionDao
    abstract fun chatMessageDao(): ChatMessageDao
    abstract fun issueDao(): IssueDao

    companion object {
        private const val DATABASE_NAME = "codevean.db"

        fun create(context: Context): CodeveanDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                CodeveanDatabase::class.java,
                DATABASE_NAME
            ).build()
    }
}
