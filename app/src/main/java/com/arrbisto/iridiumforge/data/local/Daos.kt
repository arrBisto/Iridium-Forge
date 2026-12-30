package com.arrbisto.iridiumforge.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface KnowledgeDao {
    @Query("SELECT * FROM knowledge_chunks ORDER BY timestamp DESC")
    fun observeAll(): Flow<List<KnowledgeChunk>>

    @Query("SELECT * FROM knowledge_chunks WHERE partition = :partition ORDER BY timestamp DESC")
    fun observeByPartition(partition: String): Flow<List<KnowledgeChunk>>

    @Query("SELECT COUNT(*) FROM knowledge_chunks")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(chunk: KnowledgeChunk): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(chunks: List<KnowledgeChunk>)

    @Query("DELETE FROM knowledge_chunks WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface SnippetDao {
    @Query("SELECT * FROM code_snippets ORDER BY timestamp DESC")
    fun observeAll(): Flow<List<CodeSnippet>>

    @Query("SELECT COUNT(*) FROM code_snippets")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(snippet: CodeSnippet): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(snippets: List<CodeSnippet>)

    @Query("DELETE FROM code_snippets WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface ChatDao {
    @Query("SELECT * FROM chat_messages ORDER BY timestamp ASC")
    fun observeAll(): Flow<List<ChatMessageEntity>>

    @Query("SELECT COUNT(*) FROM chat_messages")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(msg: ChatMessageEntity): Long

    @Query("DELETE FROM chat_messages")
    suspend fun clear()
}

@Dao
interface VaultMetaDao {
    @Query("SELECT * FROM vault_entries ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<VaultEntryMeta>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: VaultEntryMeta)

    @Query("DELETE FROM vault_entries WHERE alias = :alias")
    suspend fun deleteByAlias(alias: String)
}

@Dao
interface GotchaDao {
    @Query("SELECT * FROM gotcha_entries ORDER BY timestamp DESC")
    fun observeAll(): Flow<List<GotchaEntry>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entry: GotchaEntry): Long

    @Query("DELETE FROM gotcha_entries WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface TerminalDao {
    @Query("SELECT * FROM terminal_entries ORDER BY timestamp ASC")
    fun observeAll(): Flow<List<TerminalEntry>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entry: TerminalEntry): Long

    @Query("DELETE FROM terminal_entries")
    suspend fun clear()
}

@Dao
interface ForgeHistoryDao {
    @Query("SELECT * FROM forge_history ORDER BY timestamp DESC LIMIT 20")
    fun observeRecent(): Flow<List<ForgeArtifactRecord>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(record: ForgeArtifactRecord): Long
}
