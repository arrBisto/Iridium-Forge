package com.arrbisto.iridiumforge.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.LibraryBooks
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Chat
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.LibraryBooks
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.arrbisto.iridiumforge.ui.ForgeTab
import com.example.ui.theme.CyanGlow
import com.example.ui.theme.CyanHairline
import com.example.ui.theme.CyanHairlineStrong
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.GlassDarkCyan
import com.example.ui.theme.GlassElevated
import com.example.ui.theme.IceWhite
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.MistGray
import com.example.ui.theme.OledBlack

@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    highlighted: Boolean = false,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(18.dp)
    val borderColor = if (highlighted) CyanHairlineStrong else CyanHairline
    val bgBrush = if (highlighted) {
        Brush.verticalGradient(listOf(GlassElevated, GlassDarkCyan))
    } else {
        Brush.verticalGradient(listOf(GlassDarkCyan, GlassDarkCyan.copy(alpha = 0.78f)))
    }
    val clickMod = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(bgBrush, shape)
            .border(BorderStroke(1.dp, borderColor), shape)
            .then(clickMod)
            .padding(16.dp),
        content = content,
    )
}

@Composable
fun StatusPill(
    text: String,
    color: Color = ElectricCyan,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        color = color.copy(alpha = 0.14f),
        shape = RoundedCornerShape(50),
        border = BorderStroke(1.dp, color.copy(alpha = 0.48f)),
    ) {
        Text(
            text = text,
            color = color,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

@Composable
fun FrostedTopBar(
    currentTab: ForgeTab,
    onImportFile: () -> Unit,
    onImportFolder: () -> Unit,
    onImportApk: () -> Unit,
    onImportPhoto: () -> Unit,
    onImportDoc: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    listOf(
                        OledBlack,
                        GlassDarkCyan.copy(alpha = 0.92f),
                    ),
                ),
            )
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(RoundedCornerShape(50))
                            .background(ElectricCyan),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = currentTab.label,
                        style = MaterialTheme.typography.headlineMedium,
                        color = IceWhite,
                        maxLines = 1,
                    )
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = currentTab.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MistGray,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Box {
                Surface(
                    onClick = { menuOpen = true },
                    shape = RoundedCornerShape(14.dp),
                    color = CyanGlow,
                    border = BorderStroke(1.dp, CyanHairlineStrong),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("import_dropdown_button"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Import",
                            style = MaterialTheme.typography.labelLarge,
                            color = ElectricCyan,
                        )
                        Spacer(Modifier.width(4.dp))
                        Icon(
                            imageVector = Icons.Default.KeyboardArrowDown,
                            contentDescription = "Open quick-load menu",
                            tint = ElectricCyan,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }

                DropdownMenu(
                    expanded = menuOpen,
                    onDismissRequest = { menuOpen = false },
                    modifier = Modifier
                        .background(GlassElevated)
                        .border(1.dp, CyanHairlineStrong, RoundedCornerShape(12.dp)),
                ) {
                    ImportDropdownRow(
                        icon = Icons.Default.InsertDriveFile,
                        title = "File / Binary / Model",
                        subtitle = "Load any source file, binary, or offline .gguf model via zero-copy mmap.",
                        tag = "import_file_item",
                    ) {
                        menuOpen = false
                        onImportFile()
                    }
                    ImportDropdownRow(
                        icon = Icons.Default.FolderOpen,
                        title = "Project / Game Folder",
                        subtitle = "Select an entire directory tree to scan, deduplicate, and lift into IRIDIUM.",
                        tag = "import_folder_item",
                    ) {
                        menuOpen = false
                        onImportFolder()
                    }
                    ImportDropdownRow(
                        icon = Icons.Default.PhoneAndroid,
                        title = "Installed Phone App (APK)",
                        subtitle = "Inspect and repackage any installed Android app straight from device storage.",
                        tag = "import_apk_item",
                    ) {
                        menuOpen = false
                        onImportApk()
                    }
                    ImportDropdownRow(
                        icon = Icons.Default.Image,
                        title = "Photo / UI Screenshot",
                        subtitle = "Analyze an image or game UI layout using vision models for IRIDIUM code.",
                        tag = "import_photo_item",
                    ) {
                        menuOpen = false
                        onImportPhoto()
                    }
                    ImportDropdownRow(
                        icon = Icons.Default.MenuBook,
                        title = "Knowledge Document",
                        subtitle = "Ingest a local PDF, Markdown, or SDK manual into your offline RAG brain.",
                        tag = "import_doc_item",
                    ) {
                        menuOpen = false
                        onImportDoc()
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        HorizontalDivider(color = CyanHairline, thickness = 1.dp)
    }
}

@Composable
private fun ImportDropdownRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    tag: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .width(300.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .testTag(tag),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = title,
            tint = ElectricCyan,
            modifier = Modifier
                .padding(top = 2.dp)
                .size(20.dp),
        )
        Spacer(Modifier.width(12.dp))
        Column {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = IceWhite,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MistGray,
                lineHeight = 16.sp,
            )
        }
    }
}

@Composable
fun FrostedBottomNavBar(
    currentTab: ForgeTab,
    onSelectTab: (ForgeTab) -> Unit,
) {
    Surface(
        color = GlassDarkCyan.copy(alpha = 0.96f),
        border = BorderStroke(1.dp, CyanHairline),
        modifier = Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ForgeTab.entries.forEach { tab ->
                val selected = tab == currentTab
                val icon = when (tab) {
                    ForgeTab.FORGE -> if (selected) Icons.Filled.Build else Icons.Outlined.Build
                    ForgeTab.CHAT -> if (selected) Icons.Filled.Chat else Icons.Outlined.Chat
                    ForgeTab.BROWSER -> if (selected) Icons.Filled.Language else Icons.Outlined.Language
                    ForgeTab.KNOWLEDGE -> if (selected) Icons.Filled.LibraryBooks else Icons.Outlined.LibraryBooks
                    ForgeTab.TERMINAL -> if (selected) Icons.Filled.Terminal else Icons.Outlined.Terminal
                    ForgeTab.SYSTEM -> if (selected) Icons.Filled.Settings else Icons.Outlined.Settings
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (selected) CyanGlow else Color.Transparent)
                        .border(
                            width = if (selected) 1.dp else 0.dp,
                            color = if (selected) CyanHairlineStrong else Color.Transparent,
                            shape = RoundedCornerShape(14.dp),
                        )
                        .clickable { onSelectTab(tab) }
                        .padding(vertical = 6.dp)
                        .testTag("nav_${tab.route}"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = tab.label,
                        tint = if (selected) ElectricCyan else MistGray,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = tab.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (selected) ElectricCyan else MistGray,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
fun SubScreenScaffold(
    title: String,
    subtitle: String,
    onBack: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(OledBlack),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(GlassDarkCyan)
                .statusBarsPadding()
                .padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.testTag("subscreen_back_button"),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = ElectricCyan,
                )
            }
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge, color = IceWhite)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MistGray)
            }
        }
        HorizontalDivider(color = CyanHairline)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            content = content,
        )
    }
}

@Composable
fun CodeBlockCard(
    language: String,
    code: String,
    onSave: () -> Unit,
    onCopied: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = Color(0xFF030C12),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, CyanHairline),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StatusPill(text = language.uppercase())
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        onClick = onSave,
                        modifier = Modifier.testTag("code_save_pill"),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Save,
                            contentDescription = "Save snippet",
                            modifier = Modifier.size(16.dp),
                            tint = ElectricCyan,
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Save", color = ElectricCyan, style = MaterialTheme.typography.labelMedium)
                    }
                    TextButton(
                        onClick = {
                            val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cb.setPrimaryClip(ClipData.newPlainText("IRIDIUM Code", code))
                            onCopied()
                        },
                        modifier = Modifier.testTag("code_copy_pill"),
                    ) {
                        Icon(
                            imageVector = Icons.Default.ContentCopy,
                            contentDescription = "Copy snippet",
                            modifier = Modifier.size(16.dp),
                            tint = MistGray,
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Copy", color = MistGray, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = code,
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
                color = IceWhite,
            )
        }
    }
}
