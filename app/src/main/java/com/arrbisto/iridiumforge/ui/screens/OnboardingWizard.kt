package com.arrbisto.iridiumforge.ui.screens

import android.content.Intent
import android.net.Uri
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
import com.arrbisto.iridiumforge.core.KaliEnvironmentStatus
import com.arrbisto.iridiumforge.ui.components.GlassCard
import com.arrbisto.iridiumforge.ui.components.StatusPill
import com.example.R
import com.example.ui.theme.CyanHairlineStrong
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.GatePass
import com.example.ui.theme.GateWarn
import com.example.ui.theme.GlassDarkCyan
import com.example.ui.theme.IceWhite
import com.example.ui.theme.MistGray
import com.example.ui.theme.OledBlack

@Composable
fun OnboardingWizard(
    settings: ForgeSettings,
    kaliStatus: KaliEnvironmentStatus,
    discoveredModels: List<String>,
    skyDiveEnabled: Boolean,
    onPickModelsFolder: () -> Unit,
    onPickExportFolder: () -> Unit,
    onScanModels: () -> Unit,
    onStageKali: () -> Unit,
    onFinish: () -> Unit,
) {
    val context = LocalContext.current
    val hasOverlay = Settings.canDrawOverlays(context)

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
                        "Link your Offline Models folder and default Export Path without broad storage permissions.",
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
                    if (discoveredModels.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        discoveredModels.forEach { m ->
                            Text("• $m", style = MaterialTheme.typography.labelSmall, color = GatePass)
                        }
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
                            Text("SkyDive Agent & Overlay", style = MaterialTheme.typography.titleMedium, color = IceWhite)
                        }
                        StatusPill(
                            text = if (skyDiveEnabled && hasOverlay) "READY" else "OPTIONAL",
                            color = if (skyDiveEnabled && hasOverlay) GatePass else GateWarn,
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
                            Text(if (skyDiveEnabled) "Service ON" else "Accessibility", color = ElectricCyan)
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
                GlassCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Terminal, contentDescription = null, tint = ElectricCyan, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Kali Linux ARM64 proot", style = MaterialTheme.typography.titleMedium, color = IceWhite)
                        }
                        StatusPill(
                            text = if (kaliStatus.rootfsInstalled) "INSTALLED" else "STAGED",
                            color = if (kaliStatus.rootfsInstalled) GatePass else GateWarn,
                        )
                    }
                    Text(
                        "Prepares rootfs/kali-arm64 and the shared apocrypha_verifier socket workspace.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MistGray,
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = onStageKali,
                        border = BorderStroke(1.dp, CyanHairlineStrong),
                        modifier = Modifier.fillMaxWidth().testTag("wizard_kali_btn"),
                    ) {
                        Text("Prepare Kali Bootstrap Script", color = ElectricCyan)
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
