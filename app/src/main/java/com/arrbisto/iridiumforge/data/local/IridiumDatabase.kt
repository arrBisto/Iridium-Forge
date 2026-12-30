package com.arrbisto.iridiumforge.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        KnowledgeChunk::class,
        CodeSnippet::class,
        ChatMessageEntity::class,
        VaultEntryMeta::class,
        GotchaEntry::class,
        TerminalEntry::class,
        ForgeArtifactRecord::class,
    ],
    version = 1,
    exportSchema = false,
)
abstract class IridiumDatabase : RoomDatabase() {
    abstract fun knowledgeDao(): KnowledgeDao
    abstract fun snippetDao(): SnippetDao
    abstract fun chatDao(): ChatDao
    abstract fun vaultMetaDao(): VaultMetaDao
    abstract fun gotchaDao(): GotchaDao
    abstract fun terminalDao(): TerminalDao
    abstract fun forgeHistoryDao(): ForgeHistoryDao

    companion object {
        @Volatile
        private var instance: IridiumDatabase? = null

        fun getInstance(context: Context): IridiumDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    IridiumDatabase::class.java,
                    "iridium_forge.db",
                ).fallbackToDestructiveMigration(dropAllTables = true).build().also { instance = it }
            }
        }
    }
}
