package com.arrbisto.iridiumforge.ui.screens

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessibilityNew
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.arrbisto.iridiumforge.core.AgenticSnapshot
import com.arrbisto.iridiumforge.core.ForgeSettings
import com.arrbisto.iridiumforge.core.GgufModelItem
import com.arrbisto.iridiumforge.core.GgufModelScanner
import com.arrbisto.iridiumforge.core.IridiumNativeBridge
import com.arrbisto.iridiumforge.core.KeystoreVaultManager
import com.arrbisto.iridiumforge.core.VoiceProfile
import com.arrbisto.iridiumforge.data.local.VaultEntryMeta
import com.arrbisto.iridiumforge.ui.components.GlassCard
import com.arrbisto.iridiumforge.ui.components.StatusPill
import com.arrbisto.iridiumforge.ui.components.SubScreenScaffold
import com.example.ui.theme.CyanHairline
import com.example.ui.theme.CyanHairlineStrong
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.GatePass
import com.example.ui.theme.GateWarn
import com.example.ui.theme.GlassDarkCyan
import com.example.ui.theme.GlassElevated
import com.example.ui.theme.IceWhite
import com.example.ui.theme.MistGray
import com.example.ui.theme.OledBlack

private enum class SystemSubPage { HOME, VAULT, AI_ROUTER, VOICE, AGENTIC, TELEMETRY }

@Composable
fun SystemVaultScreen(
    settings: ForgeSettings,
    vaultEntries: List<VaultEntryMeta>,
    voiceProfiles: List<VoiceProfile>,
    agenticSnapshot: AgenticSnapshot,
    agenticEnabled: Boolean,
    llamaStatus: String,
    availableModels: List<GgufModelItem>,
    selectedPrimaryModel: GgufModelItem?,
    selectedDraftModel: GgufModelItem?,
    onPickModelsFolder: () -> Unit,
    onRescanModels: () -> Unit,
    onSelectPrimaryModel: (GgufModelItem) -> Unit,
    onSelectDraftModel: (GgufModelItem?) -> Unit,
    onLoadSelectedModels: () -> Unit,
    onUnloadLlamaModel: () -> Unit,
    onAddSecret: (String, String, String, String) -> Unit,
    onDeleteSecret: (String) -> Unit,
    onUpdateRouterMode: (String) -> Unit,
    onUpdateOnlineConfig: (String, String, String) -> Unit,
    onToggleSpeculative: (Boolean) -> Unit,
    onToggleOpenCl: (Boolean) -> Unit,
    onToggleAdBlock: (Boolean) -> Unit,
    onSelectVoice: (String) -> Unit,
    onPreviewVoice: (String) -> Unit,
    onToggleAgenticOverlay: (Boolean) -> Unit,
    onReopenOnboarding: () -> Unit,
) {
    val context = LocalContext.current
    var subPage by remember { mutableStateOf(SystemSubPage.HOME) }

    if (subPage != SystemSubPage.HOME) {
        BackHandler { subPage = SystemSubPage.HOME }
    }

    when (subPage) {
        SystemSubPage.VAULT -> {
            var alias by remember { mutableStateOf("openai_api_key") }
            var provider by remember { mutableStateOf("OpenAI-Compatible") }
            var secret by remember { mutableStateOf("") }

            SubScreenScaffold(
                title = "Blind Secret Vault",
                subtitle = "Encrypt keys in Android Keystore AES-256-GCM. AI sees only @sec:<alias>.",
                onBack = { subPage = SystemSubPage.HOME },
            ) {
                GlassCard {
                    OutlinedTextField(
                        value = alias,
                        onValueChange = { alias = it },
                        label = { Text("Alias (e.g. github_pat)", color = MistGray) },
                        modifier = Modifier.fillMaxWidth().testTag("vault_alias_input"),
                        colors = sysFieldColors(),
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = provider,
                        onValueChange = { provider = it },
                        label = { Text("Provider Label", color = MistGray) },
                        modifier = Modifier.fillMaxWidth(),
                        colors = sysFieldColors(),
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = secret,
                        onValueChange = { secret = it },
                        label = { Text("API Key / Token (Encrypted)", color = MistGray) },
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth().testTag("vault_secret_input"),
                        colors = sysFieldColors(),
                    )
                    Spacer(Modifier.height(10.dp))
                    Button(
                        onClick = {
                            onAddSecret(alias, provider, "Hardware-backed blind key", secret)
                            secret = ""
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan, contentColor = OledBlack),
                        modifier = Modifier.testTag("vault_save_btn"),
                    ) {
                        Text("Store Blind Handle")
                    }
                }
                Spacer(Modifier.height(12.dp))
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(vaultEntries, key = { it.alias }) { entry ->
                        GlassCard {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        KeystoreVaultManager.blindHandle(entry.alias),
                                        style = MaterialTheme.typography.titleSmall,
                                        color = ElectricCyan,
                                    )
                                    Text("${entry.providerLabel} · ${entry.description}", style = MaterialTheme.typography.bodySmall, color = MistGray)
                                }
                                IconButton(onClick = { onDeleteSecret(entry.alias) }) {
                                    Icon(Icons.Default.DeleteOutline, contentDescription = "Delete secret", tint = MistGray)
                                }
                            }
                        }
                    }
                }
            }
        }

        SystemSubPage.AI_ROUTER -> {
            var endpoint by remember(settings.onlineEndpointUrl) { mutableStateOf(settings.onlineEndpointUrl) }
            var model by remember(settings.onlineModelName) { mutableStateOf(settings.onlineModelName) }
            var alias by remember(settings.onlineSecretAlias) { mutableStateOf(settings.onlineSecretAlias) }
            var primaryExpanded by remember { mutableStateOf(false) }
            var draftExpanded by remember { mutableStateOf(false) }

            SubScreenScaffold(
                title = "AI Router & Models",
                subtitle = "Switch between offline llama.cpp pinning, Vision swap, and online HTTPS SSE.",
                onBack = { subPage = SystemSubPage.HOME },
            ) {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    item {
                        GlassCard {
                            Text("Active Mode: ${settings.routerMode}", style = MaterialTheme.typography.titleSmall, color = ElectricCyan)
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("Offline", "Vision", "Online").forEach { mode ->
                                    OutlinedButton(onClick = { onUpdateRouterMode(mode) }) {
                                        Text(mode, color = if (settings.routerMode == mode) ElectricCyan else MistGray)
                                    }
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                            ToggleRow("Speculative Decoding (0.5B Draft)", settings.speculativeDraftEnabled, onToggleSpeculative)
                            ToggleRow("Adreno OpenCL Prefill Offload", settings.openClPrefillEnabled, onToggleOpenCl)
                            ToggleRow("Browser adblock.mmap Filter", settings.adBlockEnabled, onToggleAdBlock)
                        }
                    }
                    item {
                        GlassCard(highlighted = true) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("llama.cpp Local Engine", style = MaterialTheme.typography.titleMedium, color = IceWhite)
                                StatusPill(
                                    text = if (IridiumNativeBridge.isNativeLoaded) "NATIVE" else "JVM",
                                    color = if (IridiumNativeBridge.isNativeLoaded) GatePass else GateWarn,
                                )
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(llamaStatus, style = MaterialTheme.typography.bodySmall, color = MistGray)
                            Spacer(Modifier.height(10.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                OutlinedButton(
                                    onClick = onPickModelsFolder,
                                    border = BorderStroke(1.dp, CyanHairlineStrong),
                                    modifier = Modifier.weight(1f).testTag("llama_select_folder_btn"),
                                ) {
                                    Icon(Icons.Default.FolderOpen, contentDescription = null, tint = ElectricCyan, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Select Models Folder", color = ElectricCyan)
                                }
                                IconButton(
                                    onClick = onRescanModels,
                                    modifier = Modifier.testTag("llama_rescan_models_btn"),
                                ) {
                                    Icon(Icons.Default.Refresh, contentDescription = "Rescan GGUF models", tint = ElectricCyan)
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "${GgufModelScanner.formatFolderLabel(settings.modelsFolderUri)} · ${availableModels.size} .gguf file(s)",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (availableModels.isEmpty()) MistGray else GatePass,
                            )

                            Spacer(Modifier.height(12.dp))
                            Text("Primary Model (.gguf)", style = MaterialTheme.typography.labelSmall, color = ElectricCyan)
                            Spacer(Modifier.height(4.dp))
                            Box(modifier = Modifier.fillMaxWidth()) {
                                Surface(
                                    onClick = { primaryExpanded = true },
                                    color = GlassDarkCyan,
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, CyanHairlineStrong),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .minimumInteractiveComponentSize()
                                        .testTag("llama_primary_dropdown"),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 14.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = selectedPrimaryModel?.let { "${it.name} (${it.sizeLabel})" }
                                                ?: settings.primaryModelName.ifBlank { "No .gguf models found" },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (selectedPrimaryModel != null) IceWhite else MistGray,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Icon(Icons.Default.ArrowDropDown, contentDescription = "Choose primary model", tint = ElectricCyan)
                                    }
                                }
                                DropdownMenu(
                                    expanded = primaryExpanded,
                                    onDismissRequest = { primaryExpanded = false },
                                    modifier = Modifier.background(GlassElevated),
                                ) {
                                    if (availableModels.isEmpty()) {
                                        DropdownMenuItem(
                                            text = { Text("Select a folder containing .gguf files", color = MistGray) },
                                            onClick = { primaryExpanded = false },
                                        )
                                    } else {
                                        availableModels.forEach { item ->
                                            DropdownMenuItem(
                                                text = {
                                                    Column {
                                                        Text(item.name, style = MaterialTheme.typography.bodySmall, color = IceWhite)
                                                        Text(item.sizeLabel, style = MaterialTheme.typography.labelSmall, color = ElectricCyan)
                                                    }
                                                },
                                                onClick = {
                                                    onSelectPrimaryModel(item)
                                                    primaryExpanded = false
                                                },
                                            )
                                        }
                                    }
                                }
                            }

                            Spacer(Modifier.height(10.dp))
                            Text("Speculative Draft Model (Optional .gguf)", style = MaterialTheme.typography.labelSmall, color = ElectricCyan)
                            Spacer(Modifier.height(4.dp))
                            Box(modifier = Modifier.fillMaxWidth()) {
                                Surface(
                                    onClick = { draftExpanded = true },
                                    color = GlassDarkCyan,
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, CyanHairline),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .minimumInteractiveComponentSize()
                                        .testTag("llama_draft_dropdown"),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 14.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = selectedDraftModel?.let { "${it.name} (${it.sizeLabel})" }
                                                ?: "None (single-model decode)",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (selectedDraftModel != null) IceWhite else MistGray,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Icon(Icons.Default.ArrowDropDown, contentDescription = "Choose draft model", tint = ElectricCyan)
                                    }
                                }
                                DropdownMenu(
                                    expanded = draftExpanded,
                                    onDismissRequest = { draftExpanded = false },
                                    modifier = Modifier.background(GlassElevated),
                                ) {
                                    DropdownMenuItem(
                                        text = { Text("None (disabled)", color = MistGray) },
                                        onClick = {
                                            onSelectDraftModel(null)
                                            draftExpanded = false
                                        },
                                    )
                                    availableModels
                                        .filterNot { it.uriString == selectedPrimaryModel?.uriString }
                                        .forEach { item ->
                                            DropdownMenuItem(
                                                text = {
                                                    Column {
                                                        Text(item.name, style = MaterialTheme.typography.bodySmall, color = IceWhite)
                                                        Text(item.sizeLabel, style = MaterialTheme.typography.labelSmall, color = ElectricCyan)
                                                    }
                                                },
                                                onClick = {
                                                    onSelectDraftModel(item)
                                                    draftExpanded = false
                                                },
                                            )
                                        }
                                }
                            }

                            Spacer(Modifier.height(12.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = onLoadSelectedModels,
                                    enabled = selectedPrimaryModel != null,
                                    colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan, contentColor = OledBlack),
                                    modifier = Modifier.weight(1f).testTag("llama_load_btn"),
                                ) {
                                    Text("Load GGUF")
                                }
                                OutlinedButton(
                                    onClick = onUnloadLlamaModel,
                                    border = BorderStroke(1.dp, CyanHairlineStrong),
                                    modifier = Modifier.testTag("llama_unload_btn"),
                                ) {
                                    Text("Unload", color = ElectricCyan)
                                }
                            }
                        }
                    }
                    item {
                        GlassCard {
                            Text("Online SSE Endpoint", style = MaterialTheme.typography.titleMedium, color = IceWhite)
                            Spacer(Modifier.height(8.dp))
                            OutlinedTextField(value = endpoint, onValueChange = { endpoint = it }, label = { Text("HTTPS URL", color = MistGray) }, modifier = Modifier.fillMaxWidth(), colors = sysFieldColors())
                            Spacer(Modifier.height(8.dp))
                            OutlinedTextField(value = model, onValueChange = { model = it }, label = { Text("Model ID", color = MistGray) }, modifier = Modifier.fillMaxWidth(), colors = sysFieldColors())
                            Spacer(Modifier.height(8.dp))
                            OutlinedTextField(value = alias, onValueChange = { alias = it }, label = { Text("Vault Alias (@sec:...)", color = MistGray) }, modifier = Modifier.fillMaxWidth(), colors = sysFieldColors())
                            Spacer(Modifier.height(10.dp))
                            Button(
                                onClick = { onUpdateOnlineConfig(endpoint, model, alias) },
                                colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan, contentColor = OledBlack),
                            ) {
                                Text("Save Online Route")
                            }
                        }
                    }
                }
            }
        }

        SystemSubPage.VOICE -> {
            SubScreenScaffold(
                title = "Expressive Voice Engine",
                subtitle = "Zero-latency profile switching mapped to Kokoro-82M embeddings & TTS prosody.",
                onBack = { subPage = SystemSubPage.HOME },
            ) {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(voiceProfiles, key = { it.id }) { p ->
                        val active = p.id == settings.activeVoice
                        GlassCard(
                            highlighted = active,
                            onClick = { onSelectVoice(p.id) },
                            modifier = Modifier.testTag("voice_${p.id}"),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("${p.displayName} (${p.id}.bin)", style = MaterialTheme.typography.titleSmall, color = IceWhite)
                                    Text(p.note, style = MaterialTheme.typography.bodySmall, color = MistGray)
                                }
                                OutlinedButton(onClick = {
                                    onSelectVoice(p.id)
                                    onPreviewVoice("Hello, this is ${p.displayName}. Iridium Forge voice engine ready.")
                                }) {
                                    Text("Test", color = ElectricCyan)
                                }
                            }
                        }
                    }
                }
            }
        }

        SystemSubPage.AGENTIC -> {
            SubScreenScaffold(
                title = "Agentic Accessibility Agent",
                subtitle = "Inspect UI node trees and run user-requested multi-step navigation flows.",
                onBack = { subPage = SystemSubPage.HOME },
            ) {
                GlassCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Accessibility Service", style = MaterialTheme.typography.titleSmall, color = IceWhite)
                        StatusPill(
                            text = if (agenticEnabled) "ENABLED" else "OFF",
                            color = if (agenticEnabled) GatePass else GateWarn,
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(agenticSnapshot.lastSummary, style = MaterialTheme.typography.bodySmall, color = MistGray)
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan, contentColor = OledBlack),
                        ) {
                            Text("Open Accessibility Settings")
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    ToggleRow("Show Floating Status Pill", settings.agenticOverlayActive, onToggleAgenticOverlay)
                    Spacer(Modifier.height(6.dp))
                    OutlinedButton(
                        onClick = {
                            val intent = Intent(
                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:${context.packageName}"),
                            )
                            context.startActivity(intent)
                        },
                    ) {
                        Text("Manage Overlay Permission", color = ElectricCyan)
                    }
                }
            }
        }

        SystemSubPage.TELEMETRY -> {
            SubScreenScaffold(
                title = "Page 0 & Hardware Telemetry",
                subtitle = "Inspect device CPU/ABI profile, native library status, and memory stats.",
                onBack = { subPage = SystemSubPage.HOME },
            ) {
                val rt = Runtime.getRuntime()
                val usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024)
                val maxMb = rt.maxMemory() / (1024 * 1024)
                GlassCard {
                    TelemetryRow("Device", "${Build.MANUFACTURER} ${Build.MODEL}")
                    TelemetryRow("Android API", "${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
                    TelemetryRow("Primary ABIs", Build.SUPPORTED_ABIS.joinToString())
                    TelemetryRow("Core Engine", IridiumNativeBridge.runtimeSummary())
                    TelemetryRow("JVM Heap", "$usedMb MB / $maxMb MB")
                    TelemetryRow("Models Path", settings.modelsFolderUri.ifBlank { "Not linked yet" })
                    TelemetryRow("Export Path", settings.exportFolderUri.ifBlank { "Not linked yet" })
                }
            }
        }

        SystemSubPage.HOME -> {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .background(OledBlack)
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item { Spacer(Modifier.height(4.dp)) }
                item {
                    DrilldownMenuCard(
                        icon = Icons.Default.Key,
                        title = "Blind Secret Vault",
                        subtitle = "Encrypt API keys and GitHub tokens in hardware-backed Keystore.",
                        badge = "${vaultEntries.size} keys",
                        tag = "sys_open_vault",
                        onClick = { subPage = SystemSubPage.VAULT },
                    )
                }
                item {
                    DrilldownMenuCard(
                        icon = Icons.Default.SmartToy,
                        title = "AI Router & Models",
                        subtitle = "Switch offline, vision, and online SSE routing plus AdBlock settings.",
                        badge = settings.routerMode,
                        tag = "sys_open_router",
                        onClick = { subPage = SystemSubPage.AI_ROUTER },
                    )
                }
                item {
                    DrilldownMenuCard(
                        icon = Icons.Default.RecordVoiceOver,
                        title = "Expressive Voice Engine",
                        subtitle = "Choose between Bella, Nicole, Nova, and Sarah voice profiles.",
                        badge = settings.activeVoice,
                        tag = "sys_open_voice",
                        onClick = { subPage = SystemSubPage.VOICE },
                    )
                }
                item {
                    DrilldownMenuCard(
                        icon = Icons.Default.AccessibilityNew,
                        title = "Agentic Accessibility Agent",
                        subtitle = "Enable node-tree inspection and floating overlay status controls.",
                        badge = if (agenticEnabled) "ON" else "OFF",
                        tag = "sys_open_agentic",
                        onClick = { subPage = SystemSubPage.AGENTIC },
                    )
                }
                item {
                    DrilldownMenuCard(
                        icon = Icons.Default.Memory,
                        title = "Page 0 & Hardware Telemetry",
                        subtitle = "Check arm64 ABI support, native .so status, and linked folders.",
                        badge = if (IridiumNativeBridge.isNativeLoaded) "NATIVE" else "JVM",
                        tag = "sys_open_telemetry",
                        onClick = { subPage = SystemSubPage.TELEMETRY },
                    )
                }
                item {
                    DrilldownMenuCard(
                        icon = Icons.Default.RestartAlt,
                        title = "Re-Run Setup Wizard",
                        subtitle = "Revisit permissions, folder links, .gguf scan, and Kali bootstrap.",
                        badge = "SETUP",
                        tag = "sys_reopen_wizard",
                        onClick = onReopenOnboarding,
                    )
                }
                item { Spacer(Modifier.height(16.dp)) }
            }
        }
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = IceWhite, modifier = Modifier.weight(1f))
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(checkedThumbColor = OledBlack, checkedTrackColor = ElectricCyan),
        )
    }
}

@Composable
private fun TelemetryRow(label: String, value: String) {
    Column(modifier = Modifier.padding(vertical = 4.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = ElectricCyan)
        Text(value, style = MaterialTheme.typography.bodySmall, color = IceWhite)
    }
}

@Composable
private fun sysFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = ElectricCyan,
    unfocusedBorderColor = CyanHairline,
    focusedContainerColor = Color(0xFF020B10),
    unfocusedContainerColor = Color(0xFF020B10),
    focusedTextColor = IceWhite,
    unfocusedTextColor = IceWhite,
    cursorColor = ElectricCyan,
)
