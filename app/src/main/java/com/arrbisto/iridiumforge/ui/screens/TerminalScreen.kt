package com.arrbisto.iridiumforge.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.arrbisto.iridiumforge.core.KaliEnvironmentStatus
import com.arrbisto.iridiumforge.data.local.TerminalEntry
import com.arrbisto.iridiumforge.ui.components.GlassCard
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
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.MistGray
import com.example.ui.theme.OledBlack

private val autocompleteCommands = listOf(
    "forge-status",
    "forge-bootstrap",
    "uname -a",
    "ls -la",
    "pwd",
    "id",
    "whoami",
    "clear",
    "r2 -v",
    "apktool",
    "jadx",
    "z3",
    "unicorn",
    "sympy",
)

@Composable
fun TerminalScreen(
    status: KaliEnvironmentStatus,
    entries: List<TerminalEntry>,
    onRunCommand: (String) -> Unit,
    onRunBootstrap: () -> Unit,
    onProvisionTools: () -> Unit,
    onRefreshStatus: () -> Unit,
) {
    var cmdField by remember { mutableStateOf(TextFieldValue("")) }
    var showHotkeys by remember { mutableStateOf(false) }
    var historyIndex by remember { mutableIntStateOf(-1) }
    val listState = rememberLazyListState()

    val history = remember(entries) {
        entries.map { it.command }.filter { it.isNotBlank() && it != "clear" }
    }

    fun insertAtCursor(snippet: String) {
        val text = cmdField.text
        val start = cmdField.selection.start.coerceIn(0, text.length)
        val end = cmdField.selection.end.coerceIn(start, text.length)
        val next = text.replaceRange(start, end, snippet)
        val cursor = start + snippet.length
        cmdField = TextFieldValue(next, TextRange(cursor))
    }

    fun moveCursorBy(delta: Int) {
        val pos = (cmdField.selection.end + delta).coerceIn(0, cmdField.text.length)
        cmdField = cmdField.copy(selection = TextRange(pos))
    }

    fun historyUp() {
        if (history.isEmpty()) return
        val nextIdx = if (historyIndex == -1) history.lastIndex else (historyIndex - 1).coerceAtLeast(0)
        historyIndex = nextIdx
        val item = history[nextIdx]
        cmdField = TextFieldValue(item, TextRange(item.length))
    }

    fun historyDown() {
        if (historyIndex == -1) return
        val nextIdx = historyIndex + 1
        if (nextIdx >= history.size) {
            historyIndex = -1
            cmdField = TextFieldValue("")
        } else {
            historyIndex = nextIdx
            val item = history[nextIdx]
            cmdField = TextFieldValue(item, TextRange(item.length))
        }
    }

    fun handleTabComplete() {
        val current = cmdField.text.trimStart()
        if (current.isEmpty()) {
            insertAtCursor("  ")
            return
        }
        val match = autocompleteCommands.firstOrNull { it.startsWith(current, ignoreCase = true) && it != current }
        if (match != null) {
            cmdField = TextFieldValue(match, TextRange(match.length))
        }
    }

    fun deletePrevWord() {
        val pos = cmdField.selection.end.coerceIn(0, cmdField.text.length)
        if (pos == 0) return
        var i = pos - 1
        while (i > 0 && cmdField.text[i - 1].isWhitespace()) i--
        while (i > 0 && !cmdField.text[i - 1].isWhitespace()) i--
        val next = cmdField.text.removeRange(i, pos)
        cmdField = TextFieldValue(next, TextRange(i))
    }

    fun killToStart() {
        val pos = cmdField.selection.end.coerceIn(0, cmdField.text.length)
        val next = cmdField.text.substring(pos)
        cmdField = TextFieldValue(next, TextRange(0))
    }

    fun submitCurrent() {
        val cmd = cmdField.text.trim()
        if (cmd.isNotEmpty()) {
            onRunCommand(cmd)
            cmdField = TextFieldValue("")
            historyIndex = -1
        }
    }

    val isImeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0

    LaunchedEffect(entries.size, isImeVisible, showHotkeys) {
        if (entries.isNotEmpty()) {
            kotlinx.coroutines.delay(90)
            listState.animateScrollToItem(entries.lastIndex)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(OledBlack)
            .padding(horizontal = 12.dp),
    ) {
        Spacer(Modifier.height(6.dp))
        AnimatedVisibility(visible = !isImeVisible && !showHotkeys) {
            Column {
                GlassCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Kali ARM64 proot Co-Processor", style = MaterialTheme.typography.titleSmall, color = IceWhite)
                            Text(
                                text = when {
                                    status.rootfsInstalled && status.prootAvailable -> "Rootfs & proot active at ${status.rootfsPath}"
                                    status.rootfsInstalled -> "Rootfs extracted (.extracted_ok) — awaiting ARM64 proot binary"
                                    else -> "Bootstrap script staged — ready for rootfs install."
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MistGray,
                            )
                        }
                        StatusPill(
                            text = if (status.rootfsInstalled) "ACTIVE" else "STAGED",
                            color = if (status.rootfsInstalled) GatePass else GateWarn,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = onRunBootstrap,
                            border = BorderStroke(1.dp, CyanHairlineStrong),
                            modifier = Modifier.testTag("terminal_bootstrap_btn"),
                        ) {
                            Icon(Icons.Default.Build, contentDescription = null, tint = ElectricCyan, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Run Bootstrap", color = ElectricCyan, style = MaterialTheme.typography.labelMedium)
                        }
                        OutlinedButton(
                            onClick = onProvisionTools,
                            border = BorderStroke(1.dp, CyanHairlineStrong),
                            modifier = Modifier.testTag("terminal_provision_tools_btn"),
                        ) {
                            Icon(Icons.Default.Build, contentDescription = null, tint = GatePass, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Provision RE & Verifier Tools", color = GatePass, style = MaterialTheme.typography.labelMedium)
                        }
                        OutlinedButton(
                            onClick = onRefreshStatus,
                            border = BorderStroke(1.dp, CyanHairline),
                            modifier = Modifier.testTag("terminal_refresh_btn"),
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, tint = MistGray, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Refresh", color = MistGray, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))

                // Quick command pills
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(
                        "forge-status",
                        "uname -a",
                        "ls -la",
                        "r2 -v",
                        "apktool",
                        "jadx",
                        "z3",
                        "unicorn",
                        "clear",
                    ).forEach { quick ->
                        Surface(
                            onClick = { onRunCommand(quick) },
                            color = GlassDarkCyan,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, CyanHairline),
                            modifier = Modifier.testTag("term_quick_$quick"),
                        ) {
                            Text(
                                text = quick,
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 11.sp,
                                color = ElectricCyan,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(Color(0xFF02090D), RoundedCornerShape(14.dp))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (entries.isEmpty()) {
                item {
                    Text(
                        text = "forge@arm64:~$ Ready.\nTap '+' beside the command box for arrows, Ctrl+C, Tab, and Linux hotkeys.",
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp,
                        color = MistGray,
                    )
                }
            } else {
                items(entries, key = { it.id }) { e ->
                    Column {
                        Text(
                            text = "forge@arm64:~$ ${e.command}",
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 11.5.sp,
                            color = ElectricCyan,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = e.output,
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                            color = if (e.exitCode == 0) IceWhite else GateFail,
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(6.dp))

        // Compact horizontal Linux Hotkeys Drawer opened by the '+' button
        AnimatedVisibility(visible = showHotkeys) {
            Surface(
                color = GlassElevated,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, CyanHairlineStrong),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp)
                    .testTag("terminal_hotkeys_panel"),
            ) {
                Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        HotkeyIconButton(
                            icon = Icons.Default.KeyboardArrowUp,
                            desc = "History Up",
                            tag = "hotkey_up",
                            onClick = ::historyUp,
                        )
                        HotkeyIconButton(
                            icon = Icons.Default.KeyboardArrowDown,
                            desc = "History Down",
                            tag = "hotkey_down",
                            onClick = ::historyDown,
                        )
                        HotkeyIconButton(
                            icon = Icons.AutoMirrored.Filled.ArrowBack,
                            desc = "Cursor Left",
                            tag = "hotkey_left",
                            onClick = { moveCursorBy(-1) },
                        )
                        HotkeyIconButton(
                            icon = Icons.AutoMirrored.Filled.ArrowForward,
                            desc = "Cursor Right",
                            tag = "hotkey_right",
                            onClick = { moveCursorBy(1) },
                        )
                        HotkeyChip("Tab", "hotkey_tab", onClick = ::handleTabComplete)
                        HotkeyChip("Esc", "hotkey_esc") { cmdField = TextFieldValue("") }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        HotkeyChip("Ctrl+C", "hotkey_ctrl_c", accent = GateFail) {
                            val aborted = cmdField.text
                            cmdField = TextFieldValue("")
                            historyIndex = -1
                            onRunCommand("echo '^C ${aborted.take(24)}'")
                        }
                        HotkeyChip("Ctrl+L", "hotkey_ctrl_l") {
                            onRunCommand("clear")
                        }
                        HotkeyChip("Ctrl+D", "hotkey_ctrl_d") {
                            cmdField = TextFieldValue("")
                            historyIndex = -1
                        }
                        HotkeyChip("Ctrl+Z", "hotkey_ctrl_z") {
                            onRunCommand("echo '[stopped]'")
                        }
                        HotkeyChip("Ctrl+A", "hotkey_ctrl_a") {
                            cmdField = cmdField.copy(selection = TextRange(0))
                        }
                        HotkeyChip("Ctrl+E", "hotkey_ctrl_e") {
                            cmdField = cmdField.copy(selection = TextRange(cmdField.text.length))
                        }
                        HotkeyChip("Ctrl+U", "hotkey_ctrl_u", onClick = ::killToStart)
                        HotkeyChip("Ctrl+W", "hotkey_ctrl_w", onClick = ::deletePrevWord)
                        HotkeyChip("|", "hotkey_pipe") { insertAtCursor(" | ") }
                        HotkeyChip("/", "hotkey_slash") { insertAtCursor("/") }
                        HotkeyChip("~", "hotkey_tilde") { insertAtCursor("~/") }
                        HotkeyChip("-", "hotkey_dash") { insertAtCursor("-") }
                        HotkeyChip(">", "hotkey_redir") { insertAtCursor(" > ") }
                        HotkeyChip(">>", "hotkey_append") { insertAtCursor(" >> ") }
                        HotkeyChip("&&", "hotkey_and") { insertAtCursor(" && ") }
                        HotkeyChip("sudo", "hotkey_sudo") { insertAtCursor("sudo ") }
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Surface(
                onClick = { showHotkeys = !showHotkeys },
                color = if (showHotkeys) CyanGlow else GlassDarkCyan,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, if (showHotkeys) CyanHairlineStrong else CyanHairline),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("terminal_hotkeys_toggle_btn"),
            ) {
                Icon(
                    imageVector = if (showHotkeys) Icons.Default.Close else Icons.Default.Add,
                    contentDescription = if (showHotkeys) "Hide Linux hotkeys" else "Show Linux hotkeys",
                    tint = ElectricCyan,
                    modifier = Modifier.padding(12.dp).size(20.dp),
                )
            }
            OutlinedTextField(
                value = cmdField,
                onValueChange = { cmdField = it },
                placeholder = { Text("Enter shell command…", color = MistGray, style = MaterialTheme.typography.labelMedium) },
                singleLine = true,
                textStyle = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFontFamily, color = IceWhite),
                modifier = Modifier
                    .weight(1f)
                    .testTag("terminal_cmd_input"),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = ElectricCyan,
                    unfocusedBorderColor = CyanHairline,
                    focusedContainerColor = Color(0xFF020B10),
                    unfocusedContainerColor = Color(0xFF020B10),
                    cursorColor = ElectricCyan,
                ),
            )
            IconButton(
                onClick = ::submitCurrent,
                modifier = Modifier.testTag("terminal_run_btn"),
            ) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Execute command", tint = ElectricCyan)
            }
        }
    }
}

@Composable
private fun HotkeyIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    desc: String,
    tag: String,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        color = GlassDarkCyan,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, CyanHairline),
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .testTag(tag),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = desc,
            tint = ElectricCyan,
            modifier = Modifier.padding(10.dp).size(18.dp),
        )
    }
}

@Composable
private fun HotkeyChip(
    label: String,
    tag: String,
    accent: Color = ElectricCyan,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        color = if (accent == GateFail) accent.copy(alpha = 0.14f) else GlassDarkCyan,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, if (accent == GateFail) accent.copy(alpha = 0.5f) else CyanHairline),
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .testTag(tag),
    ) {
        Text(
            text = label,
            fontFamily = JetBrainsMonoFontFamily,
            fontSize = 11.sp,
            color = accent,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
        )
    }
}
