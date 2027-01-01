package com.arrbisto.iridiumforge.ui.screens

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessibilityNew
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.arrbisto.iridiumforge.core.ForgeSettings
import com.arrbisto.iridiumforge.core.GgufModelItem
import com.arrbisto.iridiumforge.core.GgufModelScanner
import com.arrbisto.iridiumforge.core.KaliEnvironmentStatus
import com.arrbisto.iridiumforge.core.KaliInstallProgress
import com.arrbisto.iridiumforge.core.KaliInstallStage
import com.arrbisto.iridiumforge.ui.components.GlassCard
import com.arrbisto.iridiumforge.ui.components.ModelSelectorDropdowns
import com.arrbisto.iridiumforge.ui.components.StatusPill
import com.example.R
import com.example.ui.theme.CyanHairlineStrong
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.GateFail
import com.example.ui.theme.GatePass
import com.example.ui.theme.GateWarn
import com.example.ui.theme.GlassDarkCyan
import com.example.ui.theme.GlassElevated
import com.example.ui.theme.IceWhite
import com.example.ui.theme.MistGray
import com.example.ui.theme.OledBlack

@Composable
fun OnboardingWizard(
    settings: ForgeSettings,
    kaliStatus: KaliEnvironmentStatus,
    kaliProgress: KaliInstallProgress,
    discoveredModels: List<String>,
    availableModels: List<GgufModelItem>,
    selectedPrimaryModel: GgufModelItem?,
    selectedDraftModel: GgufModelItem?,
    agenticEnabled: Boolean,
    onPickModelsFolder: () -> Unit,
    onPickExportFolder: () -> Unit,
    onScanModels: () -> Unit,
    onSelectPrimaryModel: (GgufModelItem) -> Unit,
    onSelectDraftModel: (GgufModelItem?) -> Unit,
    onStageKali: () -> Unit,
    onInstallFullKali: () -> Unit,
    onCancelKaliInstall: () -> Unit,
    onFinish: () -> Unit,
) {
    val context = LocalContext.current
    val hasOverlay = Settings.canDrawOverlays(context)
    val hasAllFilesAccess = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Environment.isExternalStorageManager()
    } else {
        true
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(OledBlack)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { Spacer(Modifier.height(8.dp)) }

            item {
                val previewPainter = if (LocalInspectionMode.current) painterResource(R.drawable.img_forge_hero) else null
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 7.5f)
                        .clip(RoundedCornerShape(22.dp))
                        .background(GlassDarkCyan),
                ) {
                    AsyncImage(
                        model = R.drawable.img_forge_hero,
                        contentDescription = "Iridium Forge setup artwork",
                        placeholder = previewPainter,
                        error = previewPainter,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Brush.verticalGradient(listOf(Color.Transparent, OledBlack.copy(alpha = 0.9f)))),
                    )
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(18.dp),
                    ) {
                        StatusPill(text = "FIRST-RUN SETUP")
                        Spacer(Modifier.height(6.dp))
                        Text("Iridium Forge", style = MaterialTheme.typography.displayLarge, color = IceWhite)
                        Text(
                            "Configure folders, optional permissions, local .gguf models, and Kali ARM64 proot.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MistGray,
                        )
                    }
                }
            }

            item {
                GlassCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.FolderOpen, contentDescription = null, tint = ElectricCyan, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Storage Folders (SAF)", style = MaterialTheme.typography.titleMedium, color = IceWhite)
                        }
                    }
                    Text(
                        "Link your Offline Models folder and default Export Path. Grant All Files Access so llama.cpp can mmap multi-GB .gguf files directly without FUSE fd limits.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MistGray,
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = onPickModelsFolder,
                            border = BorderStroke(1.dp, CyanHairlineStrong),
                            modifier = Modifier.weight(1f).testTag("wizard_models_folder_btn"),
                        ) {
                            Text(if (settings.modelsFolderUri.isBlank()) "Models Folder" else "Models Linked", color = ElectricCyan)
                        }
                        OutlinedButton(
                            onClick = onPickExportFolder,
                            border = BorderStroke(1.dp, CyanHairlineStrong),
                            modifier = Modifier.weight(1f).testTag("wizard_export_folder_btn"),
                        ) {
                            Text(if (settings.exportFolderUri.isBlank()) "Export Path" else "Export Linked", color = ElectricCyan)
                        }
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = {
                                runCatching {
                                    context.startActivity(
                                        Intent(
                                            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                            Uri.parse("package:${context.packageName}"),
                                        ),
                                    )
                                }.onFailure {
                                    context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                                }
                            },
                            border = BorderStroke(1.dp, if (hasAllFilesAccess) GatePass else CyanHairlineStrong),
                            modifier = Modifier.fillMaxWidth().testTag("wizard_all_files_access_btn"),
                        ) {
                            Text(
                                text = if (hasAllFilesAccess) "All Files Access ON (Direct mmap)" else "Grant All Files Access (Direct mmap)",
                                color = if (hasAllFilesAccess) GatePass else ElectricCyan,
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = onScanModels,
                        border = BorderStroke(1.dp, CyanHairlineStrong),
                        modifier = Modifier.fillMaxWidth().testTag("wizard_scan_models_btn"),
                    ) {
                        Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(16.dp), tint = ElectricCyan)
                        Spacer(Modifier.width(6.dp))
                        Text("Auto-Scan Existing .gguf Models", color = ElectricCyan)
                    }
                    if (settings.modelsFolderUri.isNotBlank() || availableModels.isNotEmpty() || discoveredModels.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "${GgufModelScanner.formatFolderLabel(settings.modelsFolderUri)} · ${availableModels.size} .gguf file(s)",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (availableModels.isEmpty()) MistGray else GatePass,
                        )
                        Spacer(Modifier.height(10.dp))
                        ModelSelectorDropdowns(
                            availableModels = availableModels,
                            selectedPrimaryModel = selectedPrimaryModel,
                            selectedDraftModel = selectedDraftModel,
                            fallbackPrimaryName = settings.primaryModelName,
                            onSelectPrimaryModel = onSelectPrimaryModel,
                            onSelectDraftModel = onSelectDraftModel,
                            primaryTag = "wizard_primary_model_dropdown",
                            draftTag = "wizard_draft_model_dropdown",
                        )
                    }
                }
            }

            item {
                GlassCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.AccessibilityNew, contentDescription = null, tint = ElectricCyan, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Agentic Agent & Overlay", style = MaterialTheme.typography.titleMedium, color = IceWhite)
                        }
                        StatusPill(
                            text = if (agenticEnabled && hasOverlay) "READY" else "OPTIONAL",
                            color = if (agenticEnabled && hasOverlay) GatePass else GateWarn,
                        )
                    }
                    Text(
                        "Enable Accessibility and Display Over Other Apps to allow user-requested UI navigation.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MistGray,
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
                            border = BorderStroke(1.dp, CyanHairlineStrong),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(if (agenticEnabled) "Service ON" else "Accessibility", color = ElectricCyan)
                        }
                        OutlinedButton(
                            onClick = {
                                context.startActivity(
                                    Intent(
                                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                        Uri.parse("package:${context.packageName}"),
                                    ),
                                )
                            },
                            border = BorderStroke(1.dp, CyanHairlineStrong),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Default.Layers, contentDescription = null, modifier = Modifier.size(16.dp), tint = ElectricCyan)
                            Spacer(Modifier.width(4.dp))
                            Text(if (hasOverlay) "Overlay ON" else "Overlay", color = ElectricCyan)
                        }
                    }
                }
            }

            item {
                val isKaliActive = kaliProgress.stage in listOf(
                    KaliInstallStage.CHECKING_SUMS,
                    KaliInstallStage.DOWNLOADING,
                    KaliInstallStage.VERIFYING_SHA256,
                    KaliInstallStage.EXTRACTING,
                    KaliInstallStage.PROVISIONING,
                )
                val pillText = when {
                    kaliStatus.rootfsInstalled -> "READY (ACTIVE)"
                    isKaliActive -> kaliProgress.stage.name.replace('_', ' ')
                    kaliProgress.stage == KaliInstallStage.ERROR -> "ERROR"
                    kaliStatus.archiveVerified -> "VERIFIED"
                    else -> "STAGED"
                }
                val pillColor = when {
                    kaliStatus.rootfsInstalled || kaliStatus.archiveVerified -> GatePass
                    isKaliActive -> ElectricCyan
                    kaliProgress.stage == KaliInstallStage.ERROR -> GateFail
                    else -> GateWarn
                }

                GlassCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Default.Terminal, contentDescription = null, tint = ElectricCyan, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Kali ARM64 Full Rootfs (~1.5 GB)", style = MaterialTheme.typography.titleMedium, color = IceWhite)
                        }
                        StatusPill(text = pillText, color = pillColor)
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Resumable download of official Kali Rolling full arm64 rootfs with SHA-256 verification, native liblzma extraction, resolv.conf setup, and libproot.so check.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MistGray,
                    )
                    if (kaliStatus.rootfsInstalled && !isKaliActive) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = when {
                                kaliStatus.prootVerified -> "proot sanity check OK (${kaliStatus.prootCheckOutput}) · ready for bash"
                                kaliStatus.prootAvailable -> "proot binary found (${kaliStatus.prootPath})"
                                else -> "Rootfs extracted (.extracted_ok) — awaiting libproot.so"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (kaliStatus.prootAvailable) GatePass else GateWarn,
                        )
                    }
                    if (isKaliActive || kaliProgress.stage == KaliInstallStage.ERROR || kaliProgress.stage == KaliInstallStage.COMPLETED || kaliStatus.partialBytes > 0L) {
                        Spacer(Modifier.height(8.dp))
                        if (isKaliActive) {
                            if (kaliProgress.fraction > 0f && kaliProgress.stage in listOf(KaliInstallStage.DOWNLOADING, KaliInstallStage.VERIFYING_SHA256, KaliInstallStage.EXTRACTING)) {
                                LinearProgressIndicator(
                                    progress = { kaliProgress.fraction },
                                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(4.dp)).testTag("wizard_kali_progress_bar"),
                                    color = ElectricCyan,
                                    trackColor = GlassElevated,
                                )
                            } else {
                                LinearProgressIndicator(
                                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(4.dp)).testTag("wizard_kali_progress_bar"),
                                    color = ElectricCyan,
                                    trackColor = GlassElevated,
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                        }
                        Text(
                            text = kaliProgress.message,
                            style = MaterialTheme.typography.labelSmall,
                            color = when (kaliProgress.stage) {
                                KaliInstallStage.ERROR -> GateFail
                                KaliInstallStage.COMPLETED -> GatePass
                                else -> ElectricCyan
                            },
                        )
                        val verifiedHash = kaliProgress.verifiedSha256
                        if (!verifiedHash.isNullOrBlank()) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = "SHA-256: ${verifiedHash.take(16)}…",
                                style = MaterialTheme.typography.labelSmall,
                                color = GatePass,
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (isKaliActive) {
                            OutlinedButton(
                                onClick = onCancelKaliInstall,
                                border = BorderStroke(1.dp, GateFail.copy(alpha = 0.7f)),
                                modifier = Modifier.weight(1f).testTag("wizard_kali_cancel_btn"),
                            ) {
                                Text("Pause / Cancel", color = GateFail)
                            }
                        } else {
                            Button(
                                onClick = onInstallFullKali,
                                colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan, contentColor = OledBlack),
                                modifier = Modifier.weight(1f).testTag("wizard_kali_download_btn"),
                            ) {
                                Text(
                                    text = if (kaliStatus.partialBytes > 0L || kaliProgress.stage == KaliInstallStage.ERROR) "Resume Rootfs" else "Download Full",
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                        OutlinedButton(
                            onClick = onStageKali,
                            border = BorderStroke(1.dp, CyanHairlineStrong),
                            modifier = Modifier.testTag("wizard_kali_btn"),
                        ) {
                            Text("Stage", color = ElectricCyan)
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(8.dp)) }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(GlassDarkCyan)
                .padding(16.dp),
        ) {
            Button(
                onClick = onFinish,
                colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan, contentColor = OledBlack),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("wizard_enter_forge_btn"),
            ) {
                Text("Enter Iridium Forge", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            }
        }
    }
}
