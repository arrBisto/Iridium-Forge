package com.arrbisto.iridiumforge.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "knowledge_chunks")
data class KnowledgeChunk(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val partition: String, // "domain_rag", "ecc_vault", "self_manual", "hippocampus"
    val title: String,
    val content: String,
    val sourceUrl: String = "",
    val shieldStatus: String = "CLEAN",
    val simHashHex: String = "",
    val timestamp: Long = System.currentTimeMillis(),
)

@Entity(tableName = "code_snippets")
data class CodeSnippet(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val language: String,
    val code: String,
    val note: String = "",
    val timestamp: Long = System.currentTimeMillis(),
)

@Entity(tableName = "chat_messages")
data class ChatMessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val role: String, // "user", "assistant", "system"
    val text: String,
    val attachmentName: String? = null,
    val routerMode: String = "Offline",
    val timestamp: Long = System.currentTimeMillis(),
)

@Entity(tableName = "vault_entries")
data class VaultEntryMeta(
    @PrimaryKey val alias: String, // exposed as @sec:<alias>
    val providerLabel: String,
    val description: String,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "gotcha_entries")
data class GotchaEntry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val errorCode: String,
    val gateNumber: Int,
    val summary: String,
    val fixHint: String,
    val timestamp: Long = System.currentTimeMillis(),
)

@Entity(tableName = "terminal_entries")
data class TerminalEntry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val command: String,
    val output: String,
    val exitCode: Int,
    val timestamp: Long = System.currentTimeMillis(),
)

@Entity(tableName = "forge_history")
data class ForgeArtifactRecord(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val fileName: String,
    val formatLabel: String,
    val archLabel: String,
    val byteSize: Long,
    val hashHex: String,
    val sourceUri: String,
    val passedGatesMask: Int,
    val instCount: Int,
    val timestamp: Long = System.currentTimeMillis(),
)
