package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessibilityNew
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.arrbisto.iridiumforge.core.AgenticAccessibilityService
import com.arrbisto.iridiumforge.ui.ForgeTab
import com.arrbisto.iridiumforge.ui.ForgeViewModel
import com.arrbisto.iridiumforge.ui.components.FrostedBottomNavBar
import com.arrbisto.iridiumforge.ui.components.FrostedTopBar
import com.arrbisto.iridiumforge.ui.components.StatusPill
import com.arrbisto.iridiumforge.ui.screens.BrowserScreen
import com.arrbisto.iridiumforge.ui.screens.ChatScreen
import com.arrbisto.iridiumforge.ui.screens.ForgeScreen
import com.arrbisto.iridiumforge.ui.screens.KnowledgeScreen
import com.arrbisto.iridiumforge.ui.screens.OnboardingWizard
import com.arrbisto.iridiumforge.ui.screens.SystemVaultScreen
import com.arrbisto.iridiumforge.ui.screens.TerminalScreen
import com.example.ui.theme.CyanHairlineStrong
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.GlassElevated
import com.example.ui.theme.IceWhite
import com.example.ui.theme.IridiumForgeTheme
import com.example.ui.theme.MistGray
import com.example.ui.theme.OledBlack

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            IridiumForgeTheme {
                IridiumForgeApp()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun IridiumForgeApp(vm: ForgeViewModel = viewModel()) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val currentTab by vm.selectedTab.collectAsStateWithLifecycle()
    val irSource by vm.irSource.collectAsStateWithLifecycle()
    val compileResult by vm.compileResult.collectAsStateWithLifecycle()
    val activeArtifact by vm.activeArtifact.collectAsStateWithLifecycle()
    val recentArtifacts by vm.recentArtifacts.collectAsStateWithLifecycle()
    val knowledge by vm.knowledge.collectAsStateWithLifecycle()
    val snippets by vm.snippets.collectAsStateWithLifecycle()
    val messages by vm.messages.collectAsStateWithLifecycle()
    val streamingText by vm.chatStreamingText.collectAsStateWithLifecycle()
    val pendingAttachment by vm.pendingAttachment.collectAsStateWithLifecycle()
    val vaultEntries by vm.vaultEntries.collectAsStateWithLifecycle()
    val gotchas by vm.gotchas.collectAsStateWithLifecycle()
    val terminalEntries by vm.terminalEntries.collectAsStateWithLifecycle()
    val kaliStatus by vm.kaliStatus.collectAsStateWithLifecycle()
    val kaliProgress by vm.kaliInstallProgress.collectAsStateWithLifecycle()
    val blockedAds by vm.blockedAdsCount.collectAsStateWithLifecycle()
    val browserUrl by vm.browserUrl.collectAsStateWithLifecycle()
    val installedApps by vm.installedApps.collectAsStateWithLifecycle()
    val showAppsSheet by vm.showInstalledAppsSheet.collectAsStateWithLifecycle()
    val discoveredModels by vm.discoveredModels.collectAsStateWithLifecycle()
    val availableModels by vm.availableModels.collectAsStateWithLifecycle()
    val selectedPrimaryModel by vm.selectedPrimaryModel.collectAsStateWithLifecycle()
    val selectedDraftModel by vm.selectedDraftModel.collectAsStateWithLifecycle()
    val llamaStatus by vm.llamaStatus.collectAsStateWithLifecycle()
    val runtimeState by vm.runtimeState.collectAsStateWithLifecycle()
    val agenticSnapshot by AgenticAccessibilityService.snapshot.collectAsStateWithLifecycle()

    val isSpeaking by vm.voiceController.isSpeaking.collectAsStateWithLifecycle()
    val isListening by vm.voiceController.isListening.collectAsStateWithLifecycle()
    val isDuplexActive by vm.voiceController.isDuplexActive.collectAsStateWithLifecycle()
    val voiceStatus by vm.voiceController.statusText.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    var pendingExportMode by remember { mutableStateOf("raw_iridium") }

    LaunchedEffect(Unit) {
        vm.toastEvents.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    // SAF & Zero-Permission Pickers
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.inspectImportedUri(uri, "forge")
    }
    val docPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.inspectImportedUri(uri, "knowledge")
    }
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) vm.inspectImportedUri(uri, "photo")
    }
    val modelsFolderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) vm.saveModelsFolder(uri)
    }
    val exportFolderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) vm.saveExportFolder(uri)
    }
    val projectFolderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            vm.saveExportFolder(uri)
            vm.emitToast("Project folder mapped for workspace scan")
        }
    }
    val exportFileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) vm.exportCurrentBundleToUri(uri, pendingExportMode)
    }

    if (!settings.onboardingComplete) {
        OnboardingWizard(
            settings = settings,
            kaliStatus = kaliStatus,
            kaliProgress = kaliProgress,
            discoveredModels = discoveredModels,
            availableModels = availableModels,
            selectedPrimaryModel = selectedPrimaryModel,
            selectedDraftModel = selectedDraftModel,
            agenticEnabled = vm.isAgenticEnabled(),
            onPickModelsFolder = { modelsFolderPicker.launch(null) },
            onPickExportFolder = { exportFolderPicker.launch(null) },
            onScanModels = vm::scanDeviceModels,
            onSelectPrimaryModel = vm::selectPrimaryModel,
            onSelectDraftModel = vm::selectDraftModel,
            onStageKali = vm::stageOrExtractKali,
            onInstallFullKali = vm::startFullKaliInstall,
            onCancelKaliInstall = vm::cancelKaliInstall,
            onFinish = vm::completeOnboarding,
        )
        return
    }

    val isImeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0

    Scaffold(
        containerColor = OledBlack,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            FrostedTopBar(
                currentTab = currentTab,
                onImportFile = { filePicker.launch(arrayOf("*/*")) },
                onImportFolder = { projectFolderPicker.launch(null) },
                onImportApk = vm::openInstalledAppsPicker,
                onImportPhoto = {
                    photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                },
                onImportDoc = { docPicker.launch(arrayOf("application/pdf", "text/*")) },
            )
        },
        bottomBar = {
            if (!isImeVisible) {
                FrostedBottomNavBar(
                    currentTab = currentTab,
                    onSelectTab = vm::selectTab,
                )
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(OledBlack)
                .padding(
                    top = innerPadding.calculateTopPadding(),
                    bottom = if (isImeVisible) 0.dp else innerPadding.calculateBottomPadding(),
                )
                .imePadding(),
        ) {
            when (currentTab) {
                ForgeTab.FORGE -> ForgeScreen(
                    activeArtifact = activeArtifact,
                    irSource = irSource,
                    compileResult = compileResult,
                    recentArtifacts = recentArtifacts,
                    onIrSourceChange = vm::updateIrSource,
                    onSelectPreset = vm::loadCookbookPreset,
                    onRunVerify = vm::runSixGateVerification,
                    onExportBundle = { mode ->
                        pendingExportMode = mode
                        exportFileLauncher.launch("iridium_forge_$mode.ir")
                    },
                    onPushGitHub = {
                        vm.updateBrowserUrl("https://github.com")
                        vm.selectTab(ForgeTab.BROWSER)
                        vm.emitToast("Sign into GitHub to push converted files")
                    },
                    onImportQuick = { filePicker.launch(arrayOf("*/*")) },
                )

                ForgeTab.CHAT -> ChatScreen(
                    messages = messages,
                    streamingText = streamingText,
                    routerMode = settings.routerMode,
                    activeVoice = settings.activeVoice,
                    isSpeaking = isSpeaking,
                    isListening = isListening,
                    isDuplexActive = isDuplexActive,
                    voiceStatus = voiceStatus,
                    pendingAttachment = pendingAttachment,
                    loadedModelName = runtimeState.modelName,
                    isModelLoaded = runtimeState.isLoaded,
                    isModelLoading = runtimeState.isLoading,
                    tokensPerSec = runtimeState.tokensPerSec,
                    modelLoadError = runtimeState.lastError,
                    onSwitchRouterMode = { mode ->
                        vm.viewModelScopeLaunch { vm.settingsStore.setRouterMode(mode) }
                    },
                    onAttachClick = { filePicker.launch(arrayOf("*/*")) },
                    onClearAttachment = vm::clearPendingAttachment,
                    onSendMessage = vm::sendChatMessage,
                    onSpeakMessage = vm.voiceController::speak,
                    onStopSpeaking = vm.voiceController::stopSpeaking,
                    onStartPtt = {
                        vm.voiceController.startPushToTalk { transcript ->
                            vm.sendChatMessage(transcript, speakReply = true)
                        }
                    },
                    onToggleDuplex = { enabled ->
                        vm.voiceController.toggleDuplex(enabled) { transcript ->
                            vm.sendChatMessage(transcript, speakReply = true)
                        }
                    },
                    onSaveSnippet = { title, lang, code -> vm.saveSnippet(title, lang, code) },
                    onCopyToast = { vm.emitToast("Copied snippet to clipboard") },
                    onClearChat = { vm.viewModelScopeLaunch { vm.repo.clearChat() } },
                )

                ForgeTab.BROWSER -> BrowserScreen(
                    url = browserUrl,
                    adBlockEnabled = settings.adBlockEnabled,
                    blockedCount = blockedAds,
                    onUrlChange = vm::updateBrowserUrl,
                    onAdBlocked = vm::incrementBlockedAdCount,
                    onDistillPage = vm::distillWebPageToRag,
                    onGitHubPushRequested = {
                        pendingExportMode = "github_push"
                        exportFileLauncher.launch("iridium_forge_github_bundle.ir")
                    },
                )

                ForgeTab.KNOWLEDGE -> KnowledgeScreen(
                    knowledge = knowledge,
                    snippets = snippets,
                    gotchas = gotchas,
                    onResearchTopic = vm::researchTopicInBrowser,
                    onAddKnowledge = vm::addKnowledgeChunk,
                    onDeleteKnowledge = { id -> vm.viewModelScopeLaunch { vm.repo.deleteKnowledge(id) } },
                    onDeleteSnippet = { id -> vm.viewModelScopeLaunch { vm.repo.deleteSnippet(id) } },
                    onDeleteGotcha = { id -> vm.viewModelScopeLaunch { vm.repo.deleteGotcha(id) } },
                    onCopiedToast = { vm.emitToast("Copied snippet to clipboard") },
                )

                ForgeTab.TERMINAL -> TerminalScreen(
                    status = kaliStatus,
                    entries = terminalEntries,
                    onRunCommand = vm::runTerminalCommand,
                    onRunBootstrap = { vm.runKaliBootstrap("forge-bootstrap install") },
                    onProvisionTools = vm::provisionKaliReTools,
                    onRefreshStatus = vm::refreshKaliStatus,
                )

                ForgeTab.SYSTEM -> SystemVaultScreen(
                    settings = settings,
                    vaultEntries = vaultEntries,
                    voiceProfiles = vm.voiceController.profiles,
                    agenticSnapshot = agenticSnapshot,
                    agenticEnabled = vm.isAgenticEnabled(),
                    llamaStatus = llamaStatus,
                    availableModels = availableModels,
                    selectedPrimaryModel = selectedPrimaryModel,
                    selectedDraftModel = selectedDraftModel,
                    onPickModelsFolder = { modelsFolderPicker.launch(null) },
                    onRescanModels = vm::scanDeviceModels,
                    onSelectPrimaryModel = vm::selectPrimaryModel,
                    onSelectDraftModel = vm::selectDraftModel,
                    onLoadSelectedModels = vm::loadSelectedLlamaModels,
                    onUnloadLlamaModel = vm::unloadLlamaModel,
                    onAddSecret = vm::saveVaultSecret,
                    onDeleteSecret = vm::deleteVaultSecret,
                    onUpdateRouterMode = { mode -> vm.viewModelScopeLaunch { vm.settingsStore.setRouterMode(mode) } },
                    onUpdateOnlineConfig = { ep, m, al ->
                        vm.viewModelScopeLaunch {
                            vm.settingsStore.setOnlineConfig(ep, m, al)
                            vm.emitToast("Online route saved")
                        }
                    },
                    onToggleSpeculative = { v -> vm.viewModelScopeLaunch { vm.settingsStore.setSpeculativeDraft(v) } },
                    onToggleOpenCl = { v -> vm.viewModelScopeLaunch { vm.settingsStore.setOpenClPrefill(v) } },
                    onToggleAdBlock = { v -> vm.viewModelScopeLaunch { vm.settingsStore.setAdBlockEnabled(v) } },
                    onSelectVoice = { id -> vm.viewModelScopeLaunch { vm.settingsStore.setActiveVoice(id) } },
                    onPreviewVoice = vm.voiceController::speak,
                    onToggleAgenticOverlay = { v -> vm.viewModelScopeLaunch { vm.settingsStore.setAgenticOverlay(v) } },
                    onReopenOnboarding = vm::reopenOnboarding,
                )
            }

            // Floating Agentic status pill
            if (settings.agenticOverlayActive) {
                Surface(
                    color = GlassElevated,
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(1.dp, CyanHairlineStrong),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 8.dp, end = 12.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Default.AccessibilityNew, contentDescription = null, tint = ElectricCyan, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Agentic", style = MaterialTheme.typography.labelSmall, color = ElectricCyan)
                    }
                }
            }
        }
    }

    if (showAppsSheet) {
        ModalBottomSheet(
            onDismissRequest = vm::dismissInstalledAppsPicker,
            containerColor = GlassElevated,
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text("Installed Phone Apps (APK)", style = MaterialTheme.typography.titleLarge, color = IceWhite)
                Text("Pick an installed app to inspect its APK header via zero-copy FileChannel.", style = MaterialTheme.typography.bodySmall, color = MistGray)
                Spacer(Modifier.height(10.dp))
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().height(360.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(installedApps, key = { it.packageName }) { app ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { vm.importInstalledApk(app) }
                                .padding(vertical = 8.dp, horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                Icon(Icons.Default.PhoneAndroid, contentDescription = null, tint = ElectricCyan, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(10.dp))
                                Column {
                                    Text(app.label, style = MaterialTheme.typography.titleSmall, color = IceWhite)
                                    Text(app.packageName, style = MaterialTheme.typography.labelSmall, color = MistGray)
                                }
                            }
                            StatusPill(text = app.sizeMb)
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}
