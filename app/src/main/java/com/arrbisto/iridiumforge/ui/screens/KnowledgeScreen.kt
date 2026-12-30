package com.arrbisto.iridiumforge.ui.screens

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.arrbisto.iridiumforge.data.local.CodeSnippet
import com.arrbisto.iridiumforge.data.local.GotchaEntry
import com.arrbisto.iridiumforge.data.local.KnowledgeChunk
import com.arrbisto.iridiumforge.ui.components.CodeBlockCard
import com.arrbisto.iridiumforge.ui.components.GlassCard
import com.arrbisto.iridiumforge.ui.components.StatusPill
import com.arrbisto.iridiumforge.ui.components.SubScreenScaffold
import com.example.R
import com.example.ui.theme.CyanHairline
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.GateFail
import com.example.ui.theme.GatePass
import com.example.ui.theme.GlassDarkCyan
import com.example.ui.theme.IceWhite
import com.example.ui.theme.MistGray
import com.example.ui.theme.OledBlack

private enum class KnowledgeSubPage { HOME, RAG, SNIPPETS, HIPPOCAMPUS, GOTCHAS }

@Composable
fun KnowledgeScreen(
    knowledge: List<KnowledgeChunk>,
    snippets: List<CodeSnippet>,
    gotchas: List<GotchaEntry>,
    onResearchTopic: (String) -> Unit,
    onAddKnowledge: (String, String, String) -> Unit,
    onDeleteKnowledge: (Long) -> Unit,
    onDeleteSnippet: (Long) -> Unit,
    onDeleteGotcha: (Long) -> Unit,
    onCopiedToast: () -> Unit,
) {
    var subPage by remember { mutableStateOf(KnowledgeSubPage.HOME) }
    var researchQuery by remember { mutableStateOf("") }

    if (subPage != KnowledgeSubPage.HOME) {
        BackHandler { subPage = KnowledgeSubPage.HOME }
    }

    when (subPage) {
        KnowledgeSubPage.RAG -> {
            SubScreenScaffold(
                title = "RAG Partitions",
                subtitle = "Inspect domain_rag, ecc_vault, and self_manual chunks indexed locally.",
                onBack = { subPage = KnowledgeSubPage.HOME },
            ) {
                var newTitle by remember { mutableStateOf("") }
                var newBody by remember { mutableStateOf("") }
                GlassCard {
                    OutlinedTextField(
                        value = newTitle,
                        onValueChange = { newTitle = it },
                        label = { Text("Entry Title", color = MistGray) },
                        modifier = Modifier.fillMaxWidth().testTag("rag_title_input"),
                        colors = fieldColors(),
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = newBody,
                        onValueChange = { newBody = it },
                        label = { Text("Markdown / Technical Note", color = MistGray) },
                        minLines = 2,
                        modifier = Modifier.fillMaxWidth().testTag("rag_body_input"),
                        colors = fieldColors(),
                    )
                    Spacer(Modifier.height(10.dp))
                    Button(
                        onClick = {
                            if (newTitle.isNotBlank() && newBody.isNotBlank()) {
                                onAddKnowledge("domain_rag", newTitle, newBody)
                                newTitle = ""
                                newBody = ""
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan, contentColor = OledBlack),
                        modifier = Modifier.testTag("rag_add_btn"),
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Add to domain_rag")
                    }
                }
                Spacer(Modifier.height(12.dp))
                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(knowledge, key = { it.id }) { chunk ->
                        GlassCard {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                StatusPill(text = chunk.partition)
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    StatusPill(
                                        text = chunk.shieldStatus,
                                        color = if (chunk.shieldStatus == "CLEAN") GatePass else GateFail,
                                    )
                                    IconButton(onClick = { onDeleteKnowledge(chunk.id) }) {
                                        Icon(Icons.Default.DeleteOutline, contentDescription = "Delete chunk", tint = MistGray, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(chunk.title, style = MaterialTheme.typography.titleSmall, color = IceWhite)
                            Text(chunk.content, style = MaterialTheme.typography.bodySmall, color = MistGray)
                        }
                    }
                }
            }
        }

        KnowledgeSubPage.SNIPPETS -> {
            SubScreenScaffold(
                title = "Code Snippet Vault",
                subtitle = "Reusable IRIDIUM kernels and patterns saved from Forge or Chat.",
                onBack = { subPage = KnowledgeSubPage.HOME },
            ) {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(snippets, key = { it.id }) { snip ->
                        GlassCard {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(snip.title, style = MaterialTheme.typography.titleSmall, color = IceWhite, modifier = Modifier.weight(1f))
                                IconButton(onClick = { onDeleteSnippet(snip.id) }) {
                                    Icon(Icons.Default.DeleteOutline, contentDescription = "Delete snippet", tint = MistGray, modifier = Modifier.size(18.dp))
                                }
                            }
                            if (snip.note.isNotBlank()) {
                                Text(snip.note, style = MaterialTheme.typography.bodySmall, color = MistGray)
                                Spacer(Modifier.height(6.dp))
                            }
                            CodeBlockCard(
                                language = snip.language,
                                code = snip.code,
                                onSave = {},
                                onCopied = onCopiedToast,
                            )
                        }
                    }
                }
            }
        }

        KnowledgeSubPage.HIPPOCAMPUS -> {
            SubScreenScaffold(
                title = "Hippocampus Memories",
                subtitle = "Hardware tuning notes and learned preferences recalled during coding.",
                onBack = { subPage = KnowledgeSubPage.HOME },
            ) {
                val memories = knowledge.filter { it.partition == "hippocampus" || it.partition == "ecc_vault" }
                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(memories, key = { it.id }) { item ->
                        GlassCard {
                            StatusPill(text = item.partition)
                            Spacer(Modifier.height(6.dp))
                            Text(item.title, style = MaterialTheme.typography.titleSmall, color = IceWhite)
                            Text(item.content, style = MaterialTheme.typography.bodySmall, color = MistGray)
                        }
                    }
                }
            }
        }

        KnowledgeSubPage.GOTCHAS -> {
            SubScreenScaffold(
                title = "ADD_GOTCHA Tripwire Log",
                subtitle = "Automatic lessons logged whenever any of the 6 verification gates fails.",
                onBack = { subPage = KnowledgeSubPage.HOME },
            ) {
                if (gotchas.isEmpty()) {
                    GlassCard {
                        Text("Zero gotchas recorded", style = MaterialTheme.typography.titleSmall, color = GatePass)
                        Text("Trigger a gate check in Forge to verify error-tripwire logging.", style = MaterialTheme.typography.bodySmall, color = MistGray)
                    }
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(gotchas, key = { it.id }) { g ->
                            GlassCard {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    StatusPill(text = "GATE ${g.gateNumber} · ${g.errorCode}", color = GateFail)
                                    IconButton(onClick = { onDeleteGotcha(g.id) }) {
                                        Icon(Icons.Default.DeleteOutline, contentDescription = "Delete gotcha", tint = MistGray, modifier = Modifier.size(18.dp))
                                    }
                                }
                                Spacer(Modifier.height(6.dp))
                                Text(g.summary, style = MaterialTheme.typography.bodySmall, color = IceWhite)
                                Text("Fix: ${g.fixHint}", style = MaterialTheme.typography.bodySmall, color = ElectricCyan)
                            }
                        }
                    }
                }
            }
        }

        KnowledgeSubPage.HOME -> {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .background(OledBlack)
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item { Spacer(Modifier.height(4.dp)) }

                item {
                    val previewPainter = if (LocalInspectionMode.current) painterResource(R.drawable.img_knowledge_hero) else null
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(16f / 6.8f)
                            .clip(RoundedCornerShape(20.dp))
                            .background(GlassDarkCyan),
                    ) {
                        AsyncImage(
                            model = R.drawable.img_knowledge_hero,
                            contentDescription = "Offline RAG memory lattice",
                            placeholder = previewPainter,
                            error = previewPainter,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Brush.verticalGradient(listOf(Color.Transparent, OledBlack.copy(alpha = 0.85f)))),
                        )
                        Column(
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(16.dp),
                        ) {
                            Text("SimHash256 + Local RAG", style = MaterialTheme.typography.titleLarge, color = IceWhite)
                            Text(
                                "${knowledge.size} indexed chunks · ${snippets.size} snippets · ${gotchas.size} gotchas",
                                style = MaterialTheme.typography.labelSmall,
                                color = MistGray,
                            )
                        }
                    }
                }

                item {
                    GlassCard {
                        Text("Command Online Research", style = MaterialTheme.typography.titleMedium, color = IceWhite)
                        Text(
                            "Search ad-free docs in Browser and tap Distill to RAG to save clean notes offline.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MistGray,
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = researchQuery,
                                onValueChange = { researchQuery = it },
                                placeholder = { Text("e.g. Vulkan subpasses ARM64", color = MistGray, style = MaterialTheme.typography.bodySmall) },
                                singleLine = true,
                                modifier = Modifier.weight(1f).testTag("knowledge_research_input"),
                                colors = fieldColors(),
                            )
                            Button(
                                onClick = { onResearchTopic(researchQuery) },
                                colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan, contentColor = OledBlack),
                                modifier = Modifier.testTag("knowledge_research_btn"),
                            ) {
                                Icon(Icons.Default.Search, contentDescription = "Research topic", modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }

                item {
                    DrilldownMenuCard(
                        icon = Icons.Default.MenuBook,
                        title = "RAG Partitions",
                        subtitle = "Browse, add, or prune domain_rag, ecc_vault, and self_manual entries.",
                        badge = "${knowledge.size}",
                        tag = "kb_open_rag",
                        onClick = { subPage = KnowledgeSubPage.RAG },
                    )
                }
                item {
                    DrilldownMenuCard(
                        icon = Icons.Default.Code,
                        title = "Code Snippet Vault",
                        subtitle = "Access saved IRIDIUM kernels and reusable code blocks with instant copy.",
                        badge = "${snippets.size}",
                        tag = "kb_open_snippets",
                        onClick = { subPage = KnowledgeSubPage.SNIPPETS },
                    )
                }
                item {
                    DrilldownMenuCard(
                        icon = Icons.Default.Psychology,
                        title = "Hippocampus Memories",
                        subtitle = "Review long-term hardware rules and architectural invariants.",
                        badge = "${knowledge.count { it.partition == "hippocampus" || it.partition == "ecc_vault" }}",
                        tag = "kb_open_hippocampus",
                        onClick = { subPage = KnowledgeSubPage.HIPPOCAMPUS },
                    )
                }
                item {
                    DrilldownMenuCard(
                        icon = Icons.Default.WarningAmber,
                        title = "ADD_GOTCHA Tripwire Log",
                        subtitle = "Track automatic compiler error diagnostics to prevent repeated mistakes.",
                        badge = "${gotchas.size}",
                        tag = "kb_open_gotchas",
                        onClick = { subPage = KnowledgeSubPage.GOTCHAS },
                    )
                }
                item { Spacer(Modifier.height(16.dp)) }
            }
        }
    }
}

@Composable
fun DrilldownMenuCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    badge: String,
    tag: String,
    onClick: () -> Unit,
) {
    GlassCard(onClick = onClick, modifier = Modifier.testTag(tag)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = title, tint = ElectricCyan, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = IceWhite)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MistGray)
            }
            Spacer(Modifier.width(8.dp))
            StatusPill(text = badge)
            Spacer(Modifier.width(4.dp))
            Icon(Icons.Default.ChevronRight, contentDescription = null, tint = MistGray)
        }
    }
}

@Composable
private fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = ElectricCyan,
    unfocusedBorderColor = CyanHairline,
    focusedContainerColor = Color(0xFF020B10),
    unfocusedContainerColor = Color(0xFF020B10),
    focusedTextColor = IceWhite,
    unfocusedTextColor = IceWhite,
    cursorColor = ElectricCyan,
)
