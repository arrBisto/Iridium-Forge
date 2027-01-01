package com.arrbisto.iridiumforge.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.arrbisto.iridiumforge.core.GgufModelItem
import com.example.ui.theme.CyanHairline
import com.example.ui.theme.CyanHairlineStrong
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.GlassDarkCyan
import com.example.ui.theme.GlassElevated
import com.example.ui.theme.IceWhite
import com.example.ui.theme.MistGray

/**
 * Shared electric-cyan frosted-glass dropdown selectors for Primary and
 * optional Speculative Draft `.gguf` models. Used identically in both the
 * Onboarding Wizard and System -> AI Router & Models so selections stay synced.
 */
@Composable
fun ModelSelectorDropdowns(
    availableModels: List<GgufModelItem>,
    selectedPrimaryModel: GgufModelItem?,
    selectedDraftModel: GgufModelItem?,
    fallbackPrimaryName: String,
    onSelectPrimaryModel: (GgufModelItem) -> Unit,
    onSelectDraftModel: (GgufModelItem?) -> Unit,
    primaryTag: String = "llama_primary_dropdown",
    draftTag: String = "llama_draft_dropdown",
) {
    var primaryExpanded by remember { mutableStateOf(false) }
    var draftExpanded by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxWidth()) {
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
                    .testTag(primaryTag),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = selectedPrimaryModel?.let { "${it.name} (${it.sizeLabel})" }
                            ?: fallbackPrimaryName.ifBlank { "No .gguf models found" },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (selectedPrimaryModel != null) IceWhite else MistGray,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        Icons.Default.ArrowDropDown,
                        contentDescription = "Choose primary model",
                        tint = ElectricCyan,
                    )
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
                    .testTag(draftTag),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 14.dp),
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
                    Icon(
                        Icons.Default.ArrowDropDown,
                        contentDescription = "Choose draft model",
                        tint = ElectricCyan,
                    )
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
    }
}
