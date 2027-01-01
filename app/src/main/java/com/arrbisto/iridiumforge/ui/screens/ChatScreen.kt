package com.arrbisto.iridiumforge.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.arrbisto.iridiumforge.core.BinaryInspectionResult
import com.arrbisto.iridiumforge.data.local.ChatMessageEntity
import com.arrbisto.iridiumforge.ui.components.CodeBlockCard
import com.arrbisto.iridiumforge.ui.components.StatusPill
import com.example.ui.theme.CyanGlow
import com.example.ui.theme.CyanHairline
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
import java.util.Locale

@Composable
fun ChatScreen(
    messages: List<ChatMessageEntity>,
    streamingText: String?,
    routerMode: String,
    activeVoice: String,
    isSpeaking: Boolean,
    isListening: Boolean,
    isDuplexActive: Boolean,
    voiceStatus: String,
    pendingAttachment: BinaryInspectionResult?,
    loadedModelName: String = "",
    isModelLoaded: Boolean = false,
    isModelLoading: Boolean = false,
    tokensPerSec: Float = 0f,
    modelLoadError: String? = null,
    onSwitchRouterMode: (String) -> Unit,
    onAttachClick: () -> Unit,
    onClearAttachment: () -> Unit,
    onSendMessage: (String, Boolean) -> Unit,
    onSpeakMessage: (String) -> Unit,
    onStopSpeaking: () -> Unit,
    onStartPtt: () -> Unit,
    onToggleDuplex: (Boolean) -> Unit,
    onSaveSnippet: (String, String, String) -> Unit,
    onCopyToast: () -> Unit,
    onClearChat: () -> Unit,
) {
    val context = LocalContext.current
    var input by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    val micPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            onStartPtt()
        }
    }

    val isImeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0

    LaunchedEffect(messages.size, streamingText, isImeVisible) {
        val total = messages.size + if (streamingText != null) 1 else 0
        if (total > 0) {
            listState.animateScrollToItem(total - 1)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(OledBlack),
    ) {
        // Router Mode + Voice Status bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(GlassDarkCyan.copy(alpha = 0.7f))
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("Offline", "Vision", "Online").forEach { mode ->
                    val selected = mode == routerMode
                    Surface(
                        onClick = { onSwitchRouterMode(mode) },
                        color = if (selected) CyanGlow else Color.Transparent,
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, if (selected) CyanHairlineStrong else CyanHairline),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("router_mode_${mode.lowercase()}"),
                    ) {
                        Text(
                            text = mode,
                            color = if (selected) ElectricCyan else MistGray,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusPill(text = activeVoice, color = if (isListening || isSpeaking) GatePass else ElectricCyan)
                IconButton(onClick = onClearChat, modifier = Modifier.testTag("chat_clear_btn")) {
                    Icon(Icons.Default.DeleteOutline, contentDescription = "Clear chat", tint = MistGray, modifier = Modifier.size(18.dp))
                }
            }
        }

        // Compact loaded GGUF model & live tok/s telemetry strip
        if (routerMode == "Offline") {
            val dotColor = when {
                isModelLoaded -> GatePass
                isModelLoading -> GateWarn
                !modelLoadError.isNullOrBlank() -> GateFail
                else -> MistGray
            }
            val modelLabel = when {
                isModelLoaded && loadedModelName.isNotBlank() -> loadedModelName
                isModelLoading && loadedModelName.isNotBlank() -> "Loading $loadedModelName…"
                !modelLoadError.isNullOrBlank() -> "Load failed: ${modelLoadError.take(42)}"
                else -> "No GGUF loaded (System → AI Router)"
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF031018))
                    .padding(horizontal = 12.dp, vertical = 5.dp)
                    .testTag("chat_model_status_bar"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(dotColor),
                    )
                    Text(
                        text = modelLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isModelLoaded) IceWhite else if (!modelLoadError.isNullOrBlank()) GateFail else MistGray,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (tokensPerSec > 0f) {
                    Spacer(Modifier.width(8.dp))
                    Surface(
                        color = CyanGlow,
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, CyanHairlineStrong),
                        modifier = Modifier.testTag("chat_tok_per_sec_badge"),
                    ) {
                        Text(
                            text = String.format(Locale.US, "%.1f tok/s", tokensPerSec),
                            style = MaterialTheme.typography.labelSmall,
                            color = ElectricCyan,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
            }
        }

        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(messages, key = { it.id }) { msg ->
                ChatBubble(
                    role = msg.role,
                    text = msg.text,
                    attachmentName = msg.attachmentName,
                    routerMode = msg.routerMode,
                    onSpeak = { onSpeakMessage(msg.text) },
                    onSaveCode = { lang, code -> onSaveSnippet("AI $lang snippet", lang, code) },
                    onCopied = onCopyToast,
                )
            }
            if (streamingText != null) {
                item {
                    ChatBubble(
                        role = "assistant",
                        text = streamingText.ifBlank { "Thinking…" },
                        attachmentName = null,
                        routerMode = routerMode,
                        onSpeak = {},
                        onSaveCode = { _, _ -> },
                        onCopied = {},
                    )
                }
            }
        }

        if (pendingAttachment != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(GlassElevated)
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "Attached: ${pendingAttachment.fileName} (${pendingAttachment.formatLabel})",
                    style = MaterialTheme.typography.labelSmall,
                    color = ElectricCyan,
                )
                IconButton(onClick = onClearAttachment) {
                    Icon(Icons.Default.Close, contentDescription = "Remove attachment", tint = MistGray, modifier = Modifier.size(18.dp))
                }
            }
        }

        // Voice status & composer dock
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(GlassDarkCyan)
                .padding(horizontal = 10.dp, vertical = 8.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = voiceStatus,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isListening || isDuplexActive) GatePass else MistGray,
                )
                if (isSpeaking) {
                    Text(
                        text = "Stop audio",
                        style = MaterialTheme.typography.labelSmall,
                        color = ElectricCyan,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clickable(onClick = onStopSpeaking)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                IconButton(
                    onClick = onAttachClick,
                    modifier = Modifier.testTag("chat_attach_btn"),
                ) {
                    Icon(Icons.Default.Add, contentDescription = "Attach file or screenshot", tint = ElectricCyan)
                }
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    placeholder = { Text("Ask for a kernel, debug a gate…", color = MistGray, style = MaterialTheme.typography.bodySmall) },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("chat_input_field"),
                    maxLines = 4,
                    shape = RoundedCornerShape(16.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = ElectricCyan,
                        unfocusedBorderColor = CyanHairline,
                        focusedContainerColor = Color(0xFF020B10),
                        unfocusedContainerColor = Color(0xFF020B10),
                        focusedTextColor = IceWhite,
                        unfocusedTextColor = IceWhite,
                        cursorColor = ElectricCyan,
                    ),
                )
                // Push-to-Talk mic button
                IconButton(
                    onClick = {
                        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                        if (granted) onStartPtt() else micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    },
                    modifier = Modifier.testTag("chat_ptt_mic_btn"),
                ) {
                    Icon(
                        imageVector = if (isListening) Icons.Default.Stop else Icons.Default.Mic,
                        contentDescription = "Push to talk voice input",
                        tint = if (isListening) GatePass else ElectricCyan,
                    )
                }
                // Hands-free Duplex toggle
                IconButton(
                    onClick = { onToggleDuplex(!isDuplexActive) },
                    modifier = Modifier.testTag("chat_duplex_toggle_btn"),
                ) {
                    Icon(
                        imageVector = Icons.Default.GraphicEq,
                        contentDescription = "Hands-free duplex conversation",
                        tint = if (isDuplexActive) GatePass else MistGray,
                    )
                }
                IconButton(
                    onClick = {
                        if (input.isNotBlank()) {
                            onSendMessage(input, false)
                            input = ""
                        }
                    },
                    modifier = Modifier.testTag("chat_send_btn"),
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send message", tint = ElectricCyan)
                }
            }
        }
    }
}

@Composable
private fun ChatBubble(
    role: String,
    text: String,
    attachmentName: String?,
    routerMode: String,
    onSpeak: () -> Unit,
    onSaveCode: (String, String) -> Unit,
    onCopied: () -> Unit,
) {
    val isUser = role == "user"
    val align = if (isUser) Alignment.End else Alignment.Start
    val bg = if (isUser) GlassElevated else Color(0xFF030D14)
    val border = if (isUser) CyanHairlineStrong else CyanHairline

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = align,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .clip(RoundedCornerShape(16.dp))
                .background(bg)
                .padding(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (isUser) "You" else "Co-Pilot · $routerMode",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isUser) ElectricCyan else MistGray,
                )
                if (!isUser) {
                    IconButton(onClick = onSpeak) {
                        Icon(
                            Icons.Default.VolumeUp,
                            contentDescription = "Read reply aloud",
                            tint = ElectricCyan,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
            if (!attachmentName.isNullOrBlank()) {
                StatusPill(text = attachmentName)
                Spacer(Modifier.height(4.dp))
            }
            val segments = remember(text) { parseCodeSegments(text) }
            segments.forEach { seg ->
                if (seg.isCode) {
                    Spacer(Modifier.height(6.dp))
                    CodeBlockCard(
                        language = seg.lang,
                        code = seg.content,
                        onSave = { onSaveCode(seg.lang, seg.content) },
                        onCopied = onCopied,
                    )
                    Spacer(Modifier.height(6.dp))
                } else if (seg.content.isNotBlank()) {
                    Text(
                        text = seg.content,
                        style = MaterialTheme.typography.bodyMedium,
                        color = IceWhite,
                    )
                }
            }
        }
    }
}

private data class MsgSegment(val isCode: Boolean, val lang: String, val content: String)

private fun parseCodeSegments(text: String): List<MsgSegment> {
    val regex = Regex("```([a-zA-Z0-9_-]*)\\n([\\s\\S]*?)```")
    val out = mutableListOf<MsgSegment>()
    var cursor = 0
    regex.findAll(text).forEach { m ->
        if (m.range.first > cursor) {
            out += MsgSegment(false, "", text.substring(cursor, m.range.first).trim())
        }
        out += MsgSegment(true, m.groupValues[1].ifBlank { "ir" }, m.groupValues[2].trim())
        cursor = m.range.last + 1
    }
    if (cursor < text.length) {
        out += MsgSegment(false, "", text.substring(cursor).trim())
    }
    return out.ifEmpty { listOf(MsgSegment(false, "", text)) }
}
