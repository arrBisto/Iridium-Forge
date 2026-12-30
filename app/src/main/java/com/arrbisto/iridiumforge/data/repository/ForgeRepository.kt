package com.arrbisto.iridiumforge.data.repository

import com.arrbisto.iridiumforge.core.IridiumCompilerEngine
import com.arrbisto.iridiumforge.data.local.ChatMessageEntity
import com.arrbisto.iridiumforge.data.local.CodeSnippet
import com.arrbisto.iridiumforge.data.local.ForgeArtifactRecord
import com.arrbisto.iridiumforge.data.local.GotchaEntry
import com.arrbisto.iridiumforge.data.local.IridiumDatabase
import com.arrbisto.iridiumforge.data.local.KnowledgeChunk
import com.arrbisto.iridiumforge.data.local.TerminalEntry
import com.arrbisto.iridiumforge.data.local.VaultEntryMeta
import kotlinx.coroutines.flow.Flow

class ForgeRepository(private val db: IridiumDatabase) {
    val knowledge: Flow<List<KnowledgeChunk>> = db.knowledgeDao().observeAll()
    val snippets: Flow<List<CodeSnippet>> = db.snippetDao().observeAll()
    val messages: Flow<List<ChatMessageEntity>> = db.chatDao().observeAll()
    val vaultEntries: Flow<List<VaultEntryMeta>> = db.vaultMetaDao().observeAll()
    val gotchas: Flow<List<GotchaEntry>> = db.gotchaDao().observeAll()
    val terminalEntries: Flow<List<TerminalEntry>> = db.terminalDao().observeAll()
    val recentArtifacts: Flow<List<ForgeArtifactRecord>> = db.forgeHistoryDao().observeRecent()

    suspend fun ensureSeeded() {
        if (db.knowledgeDao().count() == 0) {
            db.knowledgeDao().insertAll(
                listOf(
                    KnowledgeChunk(
                        partition = "self_manual",
                        title = "IRIDIUM Sigils & Memory Layout",
                        content = "% scalar (f/d/i/u/b), # 128-bit NEON SIMD (f/d/i/h/b), @ :noalias pointer. Page 0 globals live on ARM64 x28 (p0_ld/p0_st). Artifacts: .ir -> 16B .irx -> .irb.",
                        sourceUrl = "local://slot1_kernel.bin",
                    ),
                    KnowledgeChunk(
                        partition = "self_manual",
                        title = "6-Gate Verification Error Codes",
                        content = "ERR_SIGIL_TYPE_MISMATCH (G1), ERR_UNPROVEN_BOUNDS / ERR_ALIAS_VIOLATION / ERR_ALIGN_FAULT (G3), ERR_UNIT_MISMATCH / ERR_PRECISION_DRIFT (G4), ERR_UNICORN_TRAP (G5/G6).",
                        sourceUrl = "local://self_manual.mmap",
                    ),
                    KnowledgeChunk(
                        partition = "ecc_vault",
                        title = "Strict C++20 Zero-Copy Contract",
                        content = "Core native libraries compile with -fno-exceptions -fno-rtti -O3 -march=armv8.2-a+simd. Pass dup()'d ParcelFileDescriptor FDs into mmap arenas and tear down plugins LIFO.",
                        sourceUrl = "local://ecc_vault.mmap",
                    ),
                    KnowledgeChunk(
                        partition = "ecc_vault",
                        title = "Blind Secret Handle Policy",
                        content = "Store API keys and GitHub tokens in Android Keystore AES-256-GCM / libsodium and reference them strictly as @sec:<alias> handles so model prompts never expose secret bytes.",
                        sourceUrl = "local://ecc_vault.mmap",
                    ),
                    KnowledgeChunk(
                        partition = "hippocampus",
                        title = "Snapdragon 888+ Thread Pinning",
                        content = "Offload prompt prefill to Adreno 660 OpenCL/Vulkan while pinning decode threads to Cortex-X1 + Cortex-A78 big.LITTLE cores with Q8_0 KV cache quantization.",
                        sourceUrl = "local://hippocampus.mmap",
                    ),
                ),
            )
        }

        if (db.snippetDao().count() == 0) {
            db.snippetDao().insertAll(
                IridiumCompilerEngine.cookbookPresets.map { preset ->
                    CodeSnippet(
                        title = preset.title,
                        language = "ir",
                        code = preset.code,
                        note = preset.subtitle,
                    )
                },
            )
        }

        if (db.chatDao().count() == 0) {
            db.chatDao().insert(
                ChatMessageEntity(
                    role = "assistant",
                    text = "Iridium Forge Co-Pilot online. Import a file, APK, or `.gguf` model from the top bar, ask for an ARM64 NEON `.ir` kernel, or tap the mic for voice input.",
                    routerMode = "Offline",
                ),
            )
        }
    }

    suspend fun addKnowledge(chunk: KnowledgeChunk) = db.knowledgeDao().insert(chunk)
    suspend fun deleteKnowledge(id: Long) = db.knowledgeDao().deleteById(id)

    suspend fun addSnippet(snippet: CodeSnippet) = db.snippetDao().insert(snippet)
    suspend fun deleteSnippet(id: Long) = db.snippetDao().deleteById(id)

    suspend fun addMessage(msg: ChatMessageEntity) = db.chatDao().insert(msg)
    suspend fun clearChat() = db.chatDao().clear()

    suspend fun upsertVaultMeta(meta: VaultEntryMeta) = db.vaultMetaDao().upsert(meta)
    suspend fun deleteVaultMeta(alias: String) = db.vaultMetaDao().deleteByAlias(alias)

    suspend fun addGotcha(entry: GotchaEntry) = db.gotchaDao().insert(entry)
    suspend fun deleteGotcha(id: Long) = db.gotchaDao().deleteById(id)

    suspend fun addTerminalEntry(entry: TerminalEntry) = db.terminalDao().insert(entry)
    suspend fun clearTerminal() = db.terminalDao().clear()

    suspend fun addArtifactRecord(record: ForgeArtifactRecord) = db.forgeHistoryDao().insert(record)
}
