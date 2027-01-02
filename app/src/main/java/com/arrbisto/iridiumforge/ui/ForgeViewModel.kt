package com.arrbisto.iridiumforge.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.arrbisto.iridiumforge.core.AdBlockEngine
import com.arrbisto.iridiumforge.core.AiRouterClient
import com.arrbisto.iridiumforge.core.BinaryInspectionResult
import com.arrbisto.iridiumforge.core.CompileResult
import com.arrbisto.iridiumforge.core.ForgeRuntimeState
import com.arrbisto.iridiumforge.core.ForgeSettings
import com.arrbisto.iridiumforge.core.GgufModelItem
import com.arrbisto.iridiumforge.core.GgufModelScanner
import com.arrbisto.iridiumforge.core.RuntimeModelSnapshot
import com.arrbisto.iridiumforge.core.IridiumCompilerEngine
import com.arrbisto.iridiumforge.core.IridiumNativeBridge
import com.arrbisto.iridiumforge.core.KaliEnvironmentStatus
import com.arrbisto.iridiumforge.core.KaliInstallProgress
import com.arrbisto.iridiumforge.core.KaliInstallStage
import com.arrbisto.iridiumforge.core.KaliProotManager
import com.arrbisto.iridiumforge.core.KeystoreVaultManager
import com.arrbisto.iridiumforge.core.SettingsStore
import com.arrbisto.iridiumforge.core.AgenticAccessibilityService
import com.arrbisto.iridiumforge.core.VoiceEngineController
import com.arrbisto.iridiumforge.core.ZeroCopyInspector
import com.arrbisto.iridiumforge.data.local.ChatMessageEntity
import com.arrbisto.iridiumforge.data.local.CodeSnippet
import com.arrbisto.iridiumforge.data.local.ForgeArtifactRecord
import com.arrbisto.iridiumforge.data.local.GotchaEntry
import com.arrbisto.iridiumforge.data.local.IridiumDatabase
import com.arrbisto.iridiumforge.data.local.KnowledgeChunk
import com.arrbisto.iridiumforge.data.local.TerminalEntry
import com.arrbisto.iridiumforge.data.local.VaultEntryMeta
import com.arrbisto.iridiumforge.data.repository.ForgeRepository
import java.io.File
import java.io.OutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class ForgeTab(val route: String, val label: String, val description: String) {
    FORGE(
        "forge",
        "Forge",
        "Inspect binaries, verify IRIDIUM kernels across 6 gates, and export builds.",
    ),
    CHAT(
        "chat",
        "Chat",
        "Talk or type to your AI co-pilot with file attachments and interruptible voice.",
    ),
    BROWSER(
        "browser",
        "Browser",
        "Browse ad-free, distill docs into RAG, or push converted builds to GitHub.",
    ),
    KNOWLEDGE(
        "knowledge",
        "Knowledge",
        "Manage RAG partitions, saved code snippets, Hippocampus memories, and gotchas.",
    ),
    TERMINAL(
        "terminal",
        "Terminal",
        "Control your rootless Kali Linux proot shell with quick-keys and tool shortcuts.",
    ),
    SYSTEM(
        "system",
        "System",
        "Manage encrypted API keys, AI models, Kokoro voices, Agentic, and telemetry.",
    ),
}

data class InstalledAppItem(
    val label: String,
    val packageName: String,
    val apkPath: String,
    val sizeMb: String,
)

class ForgeViewModel(application: Application) : AndroidViewModel(application) {
    private val db = IridiumDatabase.getInstance(application)
    val repo = ForgeRepository(db)
    val settingsStore = SettingsStore(application)
    val vaultManager = KeystoreVaultManager(application)
    val voiceController = VoiceEngineController(application)
    val kaliManager = KaliProotManager(application)
    private val aiRouter = AiRouterClient(vaultManager)

    val settings: StateFlow<ForgeSettings> = settingsStore.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ForgeSettings())

    val knowledge: StateFlow<List<KnowledgeChunk>> = repo.knowledge
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val snippets: StateFlow<List<CodeSnippet>> = repo.snippets
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val messages: StateFlow<List<ChatMessageEntity>> = repo.messages
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val vaultEntries: StateFlow<List<VaultEntryMeta>> = repo.vaultEntries
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val gotchas: StateFlow<List<GotchaEntry>> = repo.gotchas
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val terminalEntries: StateFlow<List<TerminalEntry>> = repo.terminalEntries
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val recentArtifacts: StateFlow<List<ForgeArtifactRecord>> = repo.recentArtifacts
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _selectedTab = MutableStateFlow(ForgeTab.FORGE)
    val selectedTab: StateFlow<ForgeTab> = _selectedTab.asStateFlow()

    private val _irSource = MutableStateFlow(IridiumCompilerEngine.cookbookPresets.first().code)
    val irSource: StateFlow<String> = _irSource.asStateFlow()

    private val _compileResult = MutableStateFlow(IridiumCompilerEngine.compileAndVerify(_irSource.value))
    val compileResult: StateFlow<CompileResult> = _compileResult.asStateFlow()

    private val _activeArtifact = MutableStateFlow<BinaryInspectionResult?>(null)
    val activeArtifact: StateFlow<BinaryInspectionResult?> = _activeArtifact.asStateFlow()

    private val _chatStreamingText = MutableStateFlow<String?>(null)
    val chatStreamingText: StateFlow<String?> = _chatStreamingText.asStateFlow()

    private val _pendingAttachment = MutableStateFlow<BinaryInspectionResult?>(null)
    val pendingAttachment: StateFlow<BinaryInspectionResult?> = _pendingAttachment.asStateFlow()

    private val _blockedAdsCount = MutableStateFlow(0)
    val blockedAdsCount: StateFlow<Int> = _blockedAdsCount.asStateFlow()

    private val _kaliStatus = MutableStateFlow(kaliManager.ensureDirectoriesAndBootstrap())
    val kaliStatus: StateFlow<KaliEnvironmentStatus> = _kaliStatus.asStateFlow()

    private val _kaliInstallProgress = MutableStateFlow(KaliInstallProgress())
    val kaliInstallProgress: StateFlow<KaliInstallProgress> = _kaliInstallProgress.asStateFlow()

    private var kaliInstallJob: Job? = null

    private val _installedApps = MutableStateFlow<List<InstalledAppItem>>(emptyList())
    val installedApps: StateFlow<List<InstalledAppItem>> = _installedApps.asStateFlow()

    private val _showInstalledAppsSheet = MutableStateFlow(false)
    val showInstalledAppsSheet: StateFlow<Boolean> = _showInstalledAppsSheet.asStateFlow()

    private val _discoveredModels = MutableStateFlow<List<String>>(emptyList())
    val discoveredModels: StateFlow<List<String>> = _discoveredModels.asStateFlow()

    private val _availableModels = MutableStateFlow<List<GgufModelItem>>(emptyList())
    val availableModels: StateFlow<List<GgufModelItem>> = _availableModels.asStateFlow()

    private val _selectedPrimaryModel = MutableStateFlow<GgufModelItem?>(null)
    val selectedPrimaryModel: StateFlow<GgufModelItem?> = _selectedPrimaryModel.asStateFlow()

    private val _selectedDraftModel = MutableStateFlow<GgufModelItem?>(null)
    val selectedDraftModel: StateFlow<GgufModelItem?> = _selectedDraftModel.asStateFlow()

    private val _llamaStatus = MutableStateFlow(IridiumNativeBridge.llamaStatus())
    val llamaStatus: StateFlow<String> = _llamaStatus.asStateFlow()

    val runtimeState: StateFlow<RuntimeModelSnapshot> = ForgeRuntimeState.snapshot

    private val _browserUrl = MutableStateFlow("https://duckduckgo.com")
    val browserUrl: StateFlow<String> = _browserUrl.asStateFlow()

    private val _toastEvents = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val toastEvents = _toastEvents.asSharedFlow()

    init {
        IridiumNativeBridge.initRuntime(
            application.filesDir.absolutePath,
            application.cacheDir.absolutePath,
        )
        IridiumNativeBridge.pinKernelPrompt(AiRouterClient.SLOT_1_KERNEL_CHATML)
        val initialLlamaStatus = IridiumNativeBridge.llamaStatus()
        _llamaStatus.value = initialLlamaStatus
        ForgeRuntimeState.updateStatus(initialLlamaStatus)
        viewModelScope.launch {
            repo.ensureSeeded()
            val initial = settingsStore.settings.first()
            scanAndSelectModels(initial.modelsFolderUri, initial.primaryModelUri, initial.draftModelUri, showToast = false)
            val savedPrimary = _selectedPrimaryModel.value
            if (IridiumNativeBridge.isNativeLoaded && initial.primaryModelUri.isNotBlank() && savedPrimary != null) {
                loadLlamaModelInternal(savedPrimary, _selectedDraftModel.value, initial.openClPrefillEnabled, silent = true)
            }
            settingsStore.settings.collect { s ->
                voiceController.selectVoice(s.activeVoice)
            }
        }
    }

    fun selectTab(tab: ForgeTab) {
        _selectedTab.value = tab
    }

    fun updateIrSource(code: String) {
        _irSource.value = code
    }

    fun loadCookbookPreset(id: String) {
        val preset = IridiumCompilerEngine.cookbookPresets.find { it.id == id } ?: return
        _irSource.value = preset.code
        runSixGateVerification()
        emitToast("Loaded preset: ${preset.title}")
    }

    fun runSixGateVerification() {
        val result = IridiumCompilerEngine.compileAndVerify(_irSource.value)
        _compileResult.value = result
        viewModelScope.launch {
            val failed = result.gates.firstOrNull { it.errorCode != null }
            if (failed != null) {
                repo.addGotcha(
                    GotchaEntry(
                        errorCode = failed.errorCode ?: "ERR_GATE",
                        gateNumber = failed.number,
                        summary = failed.detail,
                        fixHint = failed.fixHint ?: "Review IRIDIUM sigil and stride rules.",
                    ),
                )
                emitToast("Gate ${failed.number} failed (${failed.errorCode}) — logged to Gotchas")
            } else {
                emitToast("All 6 gates passed — ${result.instCount} SsaInst (${result.irxBytes.size} B .irx)")
            }
        }
    }

    fun inspectImportedUri(uri: Uri, routeMode: String) {
        viewModelScope.launch {
            runCatching {
                val res = ZeroCopyInspector.inspectUri(getApplication(), uri)
                _activeArtifact.value = res
                when (routeMode) {
                    "knowledge" -> {
                        val content = res.textPreview.ifBlank { res.summary }
                        val (_, shield) = AdBlockEngine.scanAgentShield(content)
                        repo.addKnowledge(
                            KnowledgeChunk(
                                partition = "domain_rag",
                                title = res.fileName,
                                content = AdBlockEngine.sanitizeToMarkdown(content),
                                sourceUrl = res.sourceUri,
                                shieldStatus = shield,
                            ),
                        )
                        _selectedTab.value = ForgeTab.KNOWLEDGE
                        emitToast("Ingested ${res.fileName} into domain_rag")
                    }
                    "photo" -> {
                        _pendingAttachment.value = res
                        settingsStore.setRouterMode("Vision")
                        _selectedTab.value = ForgeTab.CHAT
                        emitToast("Attached screenshot for Vision analysis")
                    }
                    else -> {
                        if (res.suggestedIrKernel.isNotBlank()) {
                            _irSource.value = res.suggestedIrKernel
                            runSixGateVerification()
                        }
                        repo.addArtifactRecord(
                            ForgeArtifactRecord(
                                fileName = res.fileName,
                                formatLabel = res.formatLabel,
                                archLabel = res.archLabel,
                                byteSize = res.byteSize,
                                hashHex = res.hashHex,
                                sourceUri = res.sourceUri,
                                passedGatesMask = _compileResult.value.passedMask,
                                instCount = _compileResult.value.instCount,
                            ),
                        )
                        _selectedTab.value = ForgeTab.FORGE
                        emitToast("Mapped ${res.fileName} (${res.formatLabel})")
                    }
                }
            }.onFailure { e ->
                emitToast("Import failed: ${e.message ?: "unable to read URI"}")
            }
        }
    }

    fun openInstalledAppsPicker() {
        _showInstalledAppsSheet.value = true
        viewModelScope.launch(Dispatchers.IO) {
            val pm = getApplication<Application>().packageManager
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val apps = pm.queryIntentActivities(intent, 0).mapNotNull { info ->
                val ai = info.activityInfo?.applicationInfo ?: return@mapNotNull null
                val file = File(ai.sourceDir)
                val mb = if (file.exists()) "%.1f MB".format(file.length() / (1024f * 1024f)) else "?"
                InstalledAppItem(
                    label = info.loadLabel(pm).toString(),
                    packageName = ai.packageName,
                    apkPath = ai.sourceDir,
                    sizeMb = mb,
                )
            }.distinctBy { it.packageName }.sortedBy { it.label.lowercase() }
            _installedApps.value = apps
        }
    }

    fun dismissInstalledAppsPicker() {
        _showInstalledAppsSheet.value = false
    }

    fun importInstalledApk(item: InstalledAppItem) {
        _showInstalledAppsSheet.value = false
        val uri = Uri.fromFile(File(item.apkPath))
        inspectImportedUri(uri, "forge")
    }

    fun saveModelsFolder(uri: Uri) {
        viewModelScope.launch {
            runCatching {
                getApplication<Application>().contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            val uriStr = uri.toString()
            settingsStore.setModelsFolderUri(uriStr)
            val current = settings.value
            scanAndSelectModels(uriStr, current.primaryModelUri, current.draftModelUri, showToast = true)
        }
    }

    fun saveExportFolder(uri: Uri) {
        viewModelScope.launch {
            runCatching {
                getApplication<Application>().contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
            settingsStore.setExportFolderUri(uri.toString())
            emitToast("Default export path linked")
        }
    }

    fun scanDeviceModels() {
        viewModelScope.launch {
            val current = settings.value
            scanAndSelectModels(current.modelsFolderUri, current.primaryModelUri, current.draftModelUri, showToast = true)
        }
    }

    fun selectPrimaryModel(model: GgufModelItem) {
        _selectedPrimaryModel.value = model
        val matchedDraft = GgufModelScanner.pickDefaultDraft(
            models = _availableModels.value,
            primaryUri = model.uriString,
            persistedUri = "",
        )
        _selectedDraftModel.value = matchedDraft
        viewModelScope.launch {
            settingsStore.setPrimaryModel(model.uriString, model.name)
            settingsStore.setDraftModel(
                matchedDraft?.uriString.orEmpty(),
                matchedDraft?.name.orEmpty(),
            )
        }
    }

    fun selectDraftModel(model: GgufModelItem?) {
        _selectedDraftModel.value = model
        viewModelScope.launch {
            settingsStore.setDraftModel(model?.uriString.orEmpty(), model?.name.orEmpty())
        }
    }

    private suspend fun scanAndSelectModels(
        folderUri: String,
        persistedPrimaryUri: String,
        persistedDraftUri: String,
        showToast: Boolean,
    ) {
        val models = withContext(Dispatchers.IO) {
            GgufModelScanner.scanModelsFolder(getApplication(), folderUri)
        }
        _availableModels.value = models
        _discoveredModels.value = models.map { "${it.name} (${it.sizeLabel})" }

        val primary = GgufModelScanner.pickDefaultPrimary(models, persistedPrimaryUri)
        val draft = primary?.let { GgufModelScanner.pickDefaultDraft(models, it.uriString, persistedDraftUri) }

        _selectedPrimaryModel.value = primary
        _selectedDraftModel.value = draft

        if (primary != null) {
            settingsStore.setPrimaryModel(primary.uriString, primary.name)
        }
        settingsStore.setDraftModel(draft?.uriString.orEmpty(), draft?.name.orEmpty())
        if (showToast) {
            emitToast(
                if (models.isEmpty()) "No .gguf files found in selected folder"
                else "Found ${models.size} .gguf model(s)",
            )
        }
    }

    fun exportCurrentBundleToUri(uri: Uri, modeLabel: String) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val res = _compileResult.value
                val outStream: OutputStream? = getApplication<Application>().contentResolver.openOutputStream(uri)
                outStream?.use { os ->
                    val payload = buildString {
                        appendLine("; Iridium Forge Export — Mode: $modeLabel")
                        appendLine("; Gates passed mask: 0x${res.passedMask.toString(16)}")
                        appendLine("; .irx packed bytes: ${res.irxBytes.size}")
                        appendLine()
                        appendLine(_irSource.value)
                        appendLine()
                        appendLine("; --- ARM64 NEON DISASSEMBLY (.irb) ---")
                        appendLine(res.irbDisassembly)
                    }
                    os.write(payload.toByteArray(Charsets.UTF_8))
                }
                emitToast("Exported $modeLabel bundle successfully")
            }.onFailure { e ->
                emitToast("Export failed: ${e.message ?: "error"}")
            }
        }
    }

    fun sendChatMessage(text: String, speakReply: Boolean = false) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        val attachment = _pendingAttachment.value
        _pendingAttachment.value = null
        val currentSettings = settings.value

        viewModelScope.launch {
            repo.addMessage(
                ChatMessageEntity(
                    role = "user",
                    text = clean,
                    attachmentName = attachment?.fileName,
                    routerMode = currentSettings.routerMode,
                ),
            )
            _chatStreamingText.value = ""
            val reply = aiRouter.respond(
                userPrompt = clean,
                settings = currentSettings,
                attachmentSummary = attachment?.let { "${it.fileName} (${it.formatLabel})" },
                ragChunks = knowledge.value,
                onPartial = { partial -> _chatStreamingText.value = partial },
            )
            _chatStreamingText.value = null
            repo.addMessage(
                ChatMessageEntity(
                    role = "assistant",
                    text = reply,
                    routerMode = currentSettings.routerMode,
                ),
            )
            if (speakReply || voiceController.isDuplexActive.value) {
                voiceController.speak(reply)
            }
        }
    }

    fun saveSnippet(title: String, language: String, code: String, note: String = "") {
        viewModelScope.launch {
            repo.addSnippet(CodeSnippet(title = title, language = language, code = code, note = note))
            emitToast("Saved snippet to vault")
        }
    }

    fun clearPendingAttachment() {
        _pendingAttachment.value = null
    }

    fun incrementBlockedAdCount() {
        while (true) {
            val current = _blockedAdsCount.value
            if (_blockedAdsCount.compareAndSet(current, current + 1)) break
        }
    }

    fun updateBrowserUrl(url: String) {
        val normalized = when {
            url.isBlank() -> return
            url.startsWith("https://") || url.startsWith("http://") -> url.trim()
            else -> "https://${url.trim()}"
        }
        _browserUrl.value = normalized
    }

    fun distillWebPageToRag(url: String, title: String, rawText: String) {
        viewModelScope.launch {
            val cleaned = AdBlockEngine.sanitizeToMarkdown(rawText)
            val (_, shieldStatus) = AdBlockEngine.scanAgentShield(rawText)
            repo.addKnowledge(
                KnowledgeChunk(
                    partition = "domain_rag",
                    title = title.ifBlank { url },
                    content = cleaned.ifBlank { "Captured page metadata from $url" },
                    sourceUrl = url,
                    shieldStatus = shieldStatus,
                ),
            )
            emitToast("Distilled to RAG ($shieldStatus)")
        }
    }

    fun researchTopicInBrowser(topic: String) {
        val clean = topic.trim()
        if (clean.isEmpty()) return
        val encoded = Uri.encode(clean)
        _browserUrl.value = "https://duckduckgo.com/?q=$encoded"
        _selectedTab.value = ForgeTab.BROWSER
        emitToast("Opened ad-free research for \"$clean\"")
    }

    fun addKnowledgeChunk(partition: String, title: String, content: String) {
        if (title.isBlank() || content.isBlank()) return
        viewModelScope.launch {
            val (_, shield) = AdBlockEngine.scanAgentShield(content)
            repo.addKnowledge(
                KnowledgeChunk(
                    partition = partition,
                    title = title.trim(),
                    content = content.trim(),
                    sourceUrl = "local://manual",
                    shieldStatus = shield,
                ),
            )
            emitToast("Saved to $partition")
        }
    }

    fun runTerminalCommand(cmd: String) {
        val clean = cmd.trim()
        if (clean.isEmpty()) return
        val tokens = clean.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (tokens.firstOrNull() == "forge-bootstrap") {
            val action = tokens.getOrNull(1)?.lowercase()
            if (action == null || action == "install" || action == "extract") {
                runKaliBootstrap(clean)
                return
            }
        }
        viewModelScope.launch {
            val res = kaliManager.runCommand(clean)
            if (res.output == "__CLEAR__") {
                repo.clearTerminal()
            } else {
                repo.addTerminalEntry(
                    TerminalEntry(
                        command = clean,
                        output = res.output,
                        exitCode = res.exitCode,
                    ),
                )
            }
            _kaliStatus.value = kaliManager.status()
        }
    }

    fun runKaliBootstrap(commandLabel: String = "forge-bootstrap install") {
        if (kaliInstallJob?.isActive == true) {
            emitToast("Kali bootstrap already running")
            return
        }
        kaliInstallJob = viewModelScope.launch {
            try {
                val res = kaliManager.runCommand(
                    rawCommand = commandLabel,
                    onProgress = { progress ->
                        _kaliInstallProgress.value = progress
                    },
                    onLogLine = { line ->
                        viewModelScope.launch {
                            repo.addTerminalEntry(
                                TerminalEntry(
                                    command = "liblzma",
                                    output = line,
                                    exitCode = 0,
                                ),
                            )
                        }
                    },
                )
                repo.addTerminalEntry(
                    TerminalEntry(
                        command = commandLabel,
                        output = res.output,
                        exitCode = res.exitCode,
                    ),
                )
                val updated = kaliManager.status()
                _kaliStatus.value = updated
                emitToast(
                    if (updated.rootfsInstalled) "Kali ARM64 rootfs ACTIVE"
                    else if (res.exitCode == 0) "Kali bootstrap complete"
                    else "Kali bootstrap error: ${res.output.take(80)}",
                )
            } catch (_: CancellationException) {
                _kaliInstallProgress.value = KaliInstallProgress(
                    stage = KaliInstallStage.IDLE,
                    message = "Kali bootstrap paused.",
                )
                _kaliStatus.value = kaliManager.status()
            }
        }
    }

    fun stageOrExtractKali() {
        val st = kaliManager.ensureDirectoriesAndBootstrap()
        _kaliStatus.value = st
        if ((st.archiveBytes > 0L && !st.rootfsInstalled) || st.rootfsInstalled) {
            if (kaliInstallJob?.isActive == true) {
                emitToast("Kali extraction already running")
                return
            }
            kaliInstallJob = viewModelScope.launch {
                try {
                    val res = kaliManager.extractAndProvisionIfArchivePresent(
                        onProgress = { progress ->
                            _kaliInstallProgress.value = progress
                        },
                        onLogLine = { line ->
                            viewModelScope.launch {
                                repo.addTerminalEntry(
                                    TerminalEntry(
                                        command = "liblzma",
                                        output = line,
                                        exitCode = 0,
                                    ),
                                )
                            }
                        },
                    )
                    val updated = kaliManager.status()
                    _kaliStatus.value = updated
                    emitToast(
                        when {
                            updated.prootVerified -> "Kali READY (ACTIVE) · proot ${updated.prootCheckOutput}"
                            updated.rootfsInstalled -> "Kali READY (ACTIVE) — rootfs extracted"
                            else -> res.output.take(80)
                        },
                    )
                } catch (_: CancellationException) {
                    _kaliInstallProgress.value = KaliInstallProgress(
                        stage = KaliInstallStage.IDLE,
                        message = "Kali extraction paused.",
                    )
                    _kaliStatus.value = kaliManager.status()
                }
            }
        } else {
            runTerminalCommand("forge-bootstrap status")
            emitToast("Kali bootstrap script staged in app files")
        }
    }

    fun refreshKaliStatus() {
        _kaliStatus.value = kaliManager.ensureDirectoriesAndBootstrap()
    }

    fun provisionKaliReTools() {
        if (kaliInstallJob?.isActive == true) {
            emitToast("Kali provisioning already running")
            return
        }
        kaliInstallJob = viewModelScope.launch {
            repo.addTerminalEntry(
                TerminalEntry(
                    command = "provision-re-tools",
                    output = "Starting apt-get install of RE & Verifier toolchain inside Kali ARM64 PTY…",
                    exitCode = 0,
                ),
            )
            val res = kaliManager.provisionReAndVerifierTools(
                onLogLine = { line ->
                    viewModelScope.launch {
                        repo.addTerminalEntry(
                            TerminalEntry(
                                command = "apt/verifier",
                                output = line,
                                exitCode = 0,
                            ),
                        )
                    }
                },
            )
            repo.addTerminalEntry(
                TerminalEntry(
                    command = res.command,
                    output = res.output,
                    exitCode = res.exitCode,
                ),
            )
            _kaliStatus.value = kaliManager.status()
            emitToast(
                if (res.exitCode == 0) "RE & Verifier tools provisioned"
                else "Tool provisioning error (exit ${res.exitCode})",
            )
        }
    }

    fun startFullKaliInstall() {
        if (kaliInstallJob?.isActive == true) {
            emitToast("Kali rootfs download already running")
            return
        }
        kaliInstallJob = viewModelScope.launch {
            try {
                val result = kaliManager.downloadAndInstallFullRootfs(
                    onProgress = { progress ->
                        _kaliInstallProgress.value = progress
                    },
                    onLogLine = { line ->
                        viewModelScope.launch {
                            repo.addTerminalEntry(
                                TerminalEntry(
                                    command = "liblzma",
                                    output = line,
                                    exitCode = 0,
                                ),
                            )
                        }
                    },
                )
                _kaliStatus.value = kaliManager.status()
                result.onSuccess {
                    emitToast("Full Kali ARM64 rootfs step complete")
                }.onFailure { err ->
                    emitToast("Kali install failed: ${err.message ?: "unknown error"}")
                }
            } catch (_: CancellationException) {
                _kaliInstallProgress.value = KaliInstallProgress(
                    stage = KaliInstallStage.IDLE,
                    message = "Download paused — partial progress kept for resume.",
                )
                _kaliStatus.value = kaliManager.status()
                emitToast("Kali download paused")
            }
        }
    }

    fun cancelKaliInstall() {
        kaliManager.cancelInstall()
        kaliInstallJob?.cancel()
        kaliInstallJob = null
    }

    fun saveVaultSecret(alias: String, providerLabel: String, description: String, secretPlaintext: String) {
        val cleanAlias = KeystoreVaultManager.sanitizeAlias(alias)
        if (cleanAlias.isBlank() || secretPlaintext.isBlank()) {
            emitToast("Enter both an alias and secret value")
            return
        }
        viewModelScope.launch {
            val stored = vaultManager.storeSecret(cleanAlias, secretPlaintext)
            if (stored) {
                repo.upsertVaultMeta(
                    VaultEntryMeta(
                        alias = cleanAlias,
                        providerLabel = providerLabel.ifBlank { "Custom" },
                        description = description.ifBlank { "Encrypted API credential" },
                        updatedAt = System.currentTimeMillis(),
                    ),
                )
                emitToast("Stored blind handle ${KeystoreVaultManager.blindHandle(cleanAlias)}")
            } else {
                emitToast("Failed to encrypt secret in Keystore")
            }
        }
    }

    fun deleteVaultSecret(alias: String) {
        viewModelScope.launch {
            vaultManager.deleteSecret(alias)
            repo.deleteVaultMeta(alias)
            emitToast("Deleted @sec:$alias")
        }
    }

    fun isAgenticEnabled(): Boolean = AgenticAccessibilityService.isServiceEnabled(getApplication())

    fun completeOnboarding() {
        viewModelScope.launch {
            settingsStore.setOnboardingComplete(true)
            val primary = _selectedPrimaryModel.value
            val draft = _selectedDraftModel.value
            if (primary != null) {
                settingsStore.setPrimaryModel(primary.uriString, primary.name)
                settingsStore.setDraftModel(draft?.uriString.orEmpty(), draft?.name.orEmpty())
                if (IridiumNativeBridge.isNativeLoaded) {
                    loadLlamaModelInternal(primary, draft, settings.value.openClPrefillEnabled, silent = false)
                }
            }
            emitToast("Iridium Forge workspace ready")
        }
    }

    fun reopenOnboarding() {
        viewModelScope.launch {
            settingsStore.setOnboardingComplete(false)
        }
    }

    fun viewModelScopeLaunch(block: suspend () -> Unit) {
        viewModelScope.launch { block() }
    }

    fun emitToast(msg: String) {
        _toastEvents.tryEmit(msg)
    }

    fun loadSelectedLlamaModels() {
        val primary = _selectedPrimaryModel.value
        if (primary == null) {
            emitToast("Select a primary .gguf model first")
            return
        }
        val draft = _selectedDraftModel.value
        val useOpenCl = settings.value.openClPrefillEnabled
        viewModelScope.launch {
            settingsStore.setPrimaryModel(primary.uriString, primary.name)
            settingsStore.setDraftModel(draft?.uriString.orEmpty(), draft?.name.orEmpty())
            loadLlamaModelInternal(primary, draft, useOpenCl, silent = false)
        }
    }

    private suspend fun loadLlamaModelInternal(
        primary: GgufModelItem,
        draft: GgufModelItem?,
        useOpenCl: Boolean,
        silent: Boolean,
    ) = withContext(Dispatchers.IO) {
        ForgeRuntimeState.markLoading(primary.name, draft?.name.orEmpty())
        val hasGpu = IridiumNativeBridge.hasGpuBackend()
        val gpuLayers = if (useOpenCl && hasGpu) 32 else 0
        val app = getApplication<Application>()
        val uri = Uri.parse(primary.uriString)
        var loadSource = "direct"
        var rc = -2
        var directError = ""

        // 1. Prefer real filesystem path (/storage/emulated/0/...) so llama.cpp can fopen()/mmap natively
        val directPath = GgufModelScanner.resolveRealPath(app, uri)
        val draftDirectPath = draft?.let { GgufModelScanner.resolveRealPath(app, Uri.parse(it.uriString)) }
        if (!directPath.isNullOrBlank()) {
            rc = IridiumNativeBridge.loadLlamaModel(directPath, nCtx = 2048, nThreads = 4, nGpuLayers = gpuLayers)
            if (rc != 0) {
                directError = "${IridiumNativeBridge.llamaStatus()} [path=$directPath]"
            }
        } else {
            val allFiles = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                android.os.Environment.isExternalStorageManager()
            } else {
                true
            }
            directError = "Direct path unreadable (allFilesAccess=$allFiles)"
        }

        // 2. Fallback to detached SAF ParcelFileDescriptor (/proc/self/fd/<fd>) on secondary volumes
        if (rc != 0) {
            loadSource = "fd"
            rc = runCatching {
                val pfd = if (uri.scheme == "file" && uri.path != null) {
                    ParcelFileDescriptor.open(File(uri.path!!), ParcelFileDescriptor.MODE_READ_ONLY)
                } else {
                    app.contentResolver.openFileDescriptor(uri, "r")
                }
                if (pfd != null) {
                    val detachedFd = pfd.detachFd()
                    IridiumNativeBridge.loadLlamaModelFd(detachedFd, nCtx = 2048, nThreads = 4, nGpuLayers = gpuLayers)
                } else {
                    -2
                }
            }.getOrElse { -3 }
        }

        val baseStatus = IridiumNativeBridge.llamaStatus()
        if (rc == 0) {
            val draftRc = if (!draftDirectPath.isNullOrBlank()) {
                IridiumNativeBridge.loadDraftModel(draftDirectPath)
            } else {
                IridiumNativeBridge.unloadDraftModel()
                0
            }
            val activeBaseStatus = IridiumNativeBridge.llamaStatus()
            val draftSuffix = when {
                draft != null && !draftDirectPath.isNullOrBlank() && draftRc == 0 -> " · draft: ${draft.name} (Forge spec)"
                draft != null && !draftDirectPath.isNullOrBlank() -> " · draft skipped (rc=$draftRc)"
                draft != null -> " · draft: ${draft.name} (SAF)"
                else -> ""
            }
            val statusMsg = "${primary.name} ($activeBaseStatus, via $loadSource)$draftSuffix"
            _llamaStatus.value = statusMsg
            ForgeRuntimeState.markLoaded(
                modelName = primary.name,
                draftName = draft?.name.orEmpty(),
                loadSource = loadSource,
                statusText = statusMsg,
                gpuBackend = gpuLayers > 0,
            )
        } else {
            val errDetail = if (directError.isNotBlank() && directError != baseStatus) {
                "$baseStatus | direct: $directError"
            } else {
                baseStatus
            }
            val statusMsg = "$errDetail (${primary.name})"
            _llamaStatus.value = statusMsg
            ForgeRuntimeState.markLoadFailed(
                modelName = primary.name,
                error = errDetail,
                statusText = statusMsg,
            )
        }
        if (!silent) {
            emitToast(if (rc == 0) "Loaded ${primary.name} ($loadSource)" else _llamaStatus.value)
        }
    }

    fun unloadLlamaModel() {
        viewModelScope.launch(Dispatchers.IO) {
            IridiumNativeBridge.unloadLlamaModel()
            val statusMsg = IridiumNativeBridge.llamaStatus()
            _llamaStatus.value = statusMsg
            ForgeRuntimeState.markUnloaded(statusMsg)
            emitToast("llama.cpp model unloaded")
        }
    }

    override fun onCleared() {
        kaliManager.cancelInstall()
        if (IridiumNativeBridge.isNativeLoaded) {
            runCatching { IridiumNativeBridge.nativeShutdownRuntime() }
        }
        voiceController.release()
        super.onCleared()
    }
}
