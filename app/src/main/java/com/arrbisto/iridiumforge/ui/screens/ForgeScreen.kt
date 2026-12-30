package com.arrbisto.iridiumforge.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.arrbisto.iridiumforge.core.BinaryInspectionResult
import com.arrbisto.iridiumforge.core.CompileResult
import com.arrbisto.iridiumforge.core.GateStatus
import com.arrbisto.iridiumforge.core.IridiumCompilerEngine
import com.arrbisto.iridiumforge.data.local.ForgeArtifactRecord
import com.arrbisto.iridiumforge.ui.components.GlassCard
import com.arrbisto.iridiumforge.ui.components.StatusPill
import com.example.R
import com.example.ui.theme.CyanHairline
import com.example.ui.theme.CyanHairlineStrong
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.GateFail
import com.example.ui.theme.GatePass
import com.example.ui.theme.GateWarn
import com.example.ui.theme.GlassDarkCyan
import com.example.ui.theme.IceWhite
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.MistGray
import com.example.ui.theme.OledBlack

@Composable
fun ForgeScreen(
    activeArtifact: BinaryInspectionResult?,
    irSource: String,
    compileResult: CompileResult,
    recentArtifacts: List<ForgeArtifactRecord>,
    onIrSourceChange: (String) -> Unit,
    onSelectPreset: (String) -> Unit,
    onRunVerify: () -> Unit,
    onExportBundle: (String) -> Unit,
    onPushGitHub: () -> Unit,
    onImportQuick: () -> Unit,
) {
    var showDisasm by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(OledBlack)
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item { Spacer(Modifier.height(4.dp)) }

        item {
            val previewPainter = if (LocalInspectionMode.current) painterResource(R.drawable.img_forge_hero) else null
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 7.2f)
                    .clip(RoundedCornerShape(20.dp))
                    .background(GlassDarkCyan),
            ) {
                AsyncImage(
                    model = R.drawable.img_forge_hero,
                    contentDescription = "Iridium Forge ARM64 silicon pipeline",
                    placeholder = previewPainter,
                    error = previewPainter,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Transparent, OledBlack.copy(alpha = 0.88f)),
                            ),
                        ),
                )
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(16.dp),
                ) {
                    StatusPill(
                        text = if (compileResult.allPassed) "6/6 GATES VERIFIED" else "VERIFICATION REQUIRED",
                        color = if (compileResult.allPassed) GatePass else GateWarn,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "ARM64 NEON Direct-to-Silicon",
                        style = MaterialTheme.typography.titleLarge,
                        color = IceWhite,
                    )
                    Text(
                        text = "Target: armv8.2-a+simd · .ir → 16B .irx → W^X .irb",
                        style = MaterialTheme.typography.labelSmall,
                        color = MistGray,
                    )
                }
            }
        }

        item {
            GlassCard(highlighted = activeArtifact != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Memory, contentDescription = null, tint = ElectricCyan, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Zero-Copy Mmap Artifact", style = MaterialTheme.typography.titleMedium, color = IceWhite)
                    }
                    StatusPill(text = activeArtifact?.formatLabel ?: "NONE LOADED")
                }
                Spacer(Modifier.height(6.dp))
                if (activeArtifact == null) {
                    Text(
                        text = "Tap Import above to map any binary, APK, game asset, or .gguf model straight into native memory.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MistGray,
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = onImportQuick,
                        border = BorderStroke(1.dp, CyanHairlineStrong),
                        modifier = Modifier.testTag("forge_quick_import_btn"),
                    ) {
                        Icon(Icons.Default.Upload, contentDescription = null, modifier = Modifier.size(18.dp), tint = ElectricCyan)
                        Spacer(Modifier.width(6.dp))
                        Text("Load Artifact via mmap", color = ElectricCyan)
                    }
                } else {
                    Text(activeArtifact.fileName, style = MaterialTheme.typography.titleSmall, color = ElectricCyan)
                    Text(
                        text = "${activeArtifact.archLabel} · ${formatBytes(activeArtifact.byteSize)} · sha256:${activeArtifact.hashHex}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MistGray,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(activeArtifact.summary, style = MaterialTheme.typography.bodySmall, color = IceWhite)
                }
            }
        }

        item {
            GlassCard {
                Text("IRIDIUM Kernel Editor (.ir)", style = MaterialTheme.typography.titleMedium, color = IceWhite)
                Text(
                    text = "Edit sigil-typed Polish SSA code or switch cookbook templates, then run all 6 gates.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MistGray,
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    IridiumCompilerEngine.cookbookPresets.forEach { preset ->
                        Surface(
                            onClick = { onSelectPreset(preset.id) },
                            color = GlassDarkCyan,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, CyanHairline),
                            modifier = Modifier.testTag("preset_${preset.id}"),
                        ) {
                            Text(
                                text = preset.title,
                                color = ElectricCyan,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = irSource,
                    onValueChange = onIrSourceChange,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ir_source_editor"),
                    minLines = 7,
                    maxLines = 14,
                    textStyle = MaterialTheme.typography.labelMedium.copy(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp,
                        color = IceWhite,
                    ),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = ElectricCyan,
                        unfocusedBorderColor = CyanHairline,
                        focusedContainerColor = Color(0xFF020B10),
                        unfocusedContainerColor = Color(0xFF020B10),
                        cursorColor = ElectricCyan,
                    ),
                )
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Button(
                        onClick = onRunVerify,
                        colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan, contentColor = OledBlack),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("run_six_gates_btn"),
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Run 6 Gates", fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = { showDisasm = !showDisasm },
                        border = BorderStroke(1.dp, CyanHairlineStrong),
                        modifier = Modifier.testTag("toggle_disasm_btn"),
                    ) {
                        Icon(Icons.Default.Code, contentDescription = null, modifier = Modifier.size(18.dp), tint = ElectricCyan)
                        Spacer(Modifier.width(6.dp))
                        Text(if (showDisasm) "Hide .irb" else "View .irb", color = ElectricCyan)
                    }
                }
            }
        }

        if (showDisasm) {
            item {
                GlassCard {
                    Text("ARM64 NEON Disassembly Preview (.irb)", style = MaterialTheme.typography.titleMedium, color = IceWhite)
                    Text(
                        text = "Packed ${compileResult.instCount} SsaInst records (${compileResult.irxBytes.size} bytes .irx).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MistGray,
                    )
                    Spacer(Modifier.height(8.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFF020B10))
                            .padding(12.dp),
                    ) {
                        Text(
                            text = compileResult.irbDisassembly,
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 11.sp,
                            lineHeight = 16.sp,
                            color = ElectricCyan,
                        )
                    }
                }
            }
        }

        item {
            GlassCard {
                Text("6-Gate Verification Pipeline", style = MaterialTheme.typography.titleMedium, color = IceWhite)
                Text(
                    text = "Every kernel passes type, grammar, alias/bounds, SI unit, emission, and parity checks.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MistGray,
                )
                Spacer(Modifier.height(10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    compileResult.gates.forEach { gate ->
                        val (icon, tint) = when (gate.status) {
                            GateStatus.PASS -> Icons.Default.CheckCircle to GatePass
                            GateStatus.FAIL -> Icons.Default.ErrorOutline to GateFail
                            GateStatus.PENDING -> Icons.Default.Schedule to GateWarn
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(tint.copy(alpha = 0.08f))
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Icon(icon, contentDescription = gate.status.name, tint = tint, modifier = Modifier.size(18.dp).padding(top = 2.dp))
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(gate.title, style = MaterialTheme.typography.titleSmall, color = IceWhite)
                                Text(gate.detail, style = MaterialTheme.typography.bodySmall, color = MistGray)
                                if (gate.errorCode != null) {
                                    Text(
                                        text = "${gate.errorCode}: ${gate.fixHint.orEmpty()}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = GateFail,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            GlassCard {
                Text("Universal Export Packager", style = MaterialTheme.typography.titleMedium, color = IceWhite)
                Text(
                    text = "Choose how to save verified kernels via Storage Access Framework or GitHub.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MistGray,
                )
                Spacer(Modifier.height(10.dp))
                ExportModeRow(
                    title = "Raw IRIDIUM Bundle",
                    description = "Export pure .ir source, 16-byte .irx AST summary, and ARM64 .irb disassembly.",
                    tag = "export_raw_ir",
                    onClick = { onExportBundle("raw_iridium") },
                )
                Spacer(Modifier.height(8.dp))
                ExportModeRow(
                    title = "Rebuild As-Is (Drop-In)",
                    description = "Package original manifests/resources with native hot-paths replaced by .irb kernels.",
                    tag = "export_rebuild",
                    onClick = { onExportBundle("rebuild_as_is") },
                )
                Spacer(Modifier.height(8.dp))
                ExportModeRow(
                    title = "Cross-Platform Port",
                    description = "Prepare lifted NEON physics kernels for Android Vulkan/AAudio or ARM64 Linux ELF.",
                    tag = "export_port",
                    onClick = { onExportBundle("cross_platform_port") },
                )
                Spacer(Modifier.height(8.dp))
                ExportModeRow(
                    title = "Direct GitHub Push",
                    description = "Jump straight to the built-in ad-free browser to upload converted files to your repo.",
                    tag = "export_github",
                    onClick = onPushGitHub,
                )
            }
        }

        if (recentArtifacts.isNotEmpty()) {
            item {
                GlassCard {
                    Text("Recent Mapped Artifacts", style = MaterialTheme.typography.titleMedium, color = IceWhite)
                    Spacer(Modifier.height(8.dp))
                    recentArtifacts.take(5).forEach { rec ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(rec.fileName, style = MaterialTheme.typography.titleSmall, color = IceWhite)
                                Text("${rec.formatLabel} · ${rec.archLabel}", style = MaterialTheme.typography.labelSmall, color = MistGray)
                            }
                            StatusPill(
                                text = if (rec.passedGatesMask == 0x3F) "6/6" else "PARTIAL",
                                color = if (rec.passedGatesMask == 0x3F) GatePass else GateWarn,
                            )
                        }
                    }
                }
            }
        }

        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
private fun ExportModeRow(
    title: String,
    description: String,
    tag: String,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        color = Color(0xFF030D14),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, CyanHairline),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(tag),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Default.Download, contentDescription = null, tint = ElectricCyan, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, color = IceWhite)
                Text(description, style = MaterialTheme.typography.bodySmall, color = MistGray)
            }
        }
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> "%.2f MB".format(bytes / (1024f * 1024f))
    bytes >= 1024L -> "%.1f KB".format(bytes / 1024f)
    else -> "$bytes B"
}
