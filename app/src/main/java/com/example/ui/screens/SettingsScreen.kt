package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.core.datastore.AppSettings
import com.example.core.datastore.BackgroundConfig
import com.example.core.datastore.ThemeMode
import com.example.ui.theme.LocalVioColors
import com.example.ui.theme.VioBackgroundContainer
import com.example.ui.theme.VioGlassCard

@Composable
fun SettingsScreen(
    settings: AppSettings,
    onBack: () -> Unit,
    onThemeModeChange: (ThemeMode) -> Unit,
    onUpdateBackground: (Boolean, BackgroundConfig) -> Unit,
    onOfflineModeChange: (Boolean) -> Unit,
    onRequireApprovalChange: (Boolean) -> Unit,
    onExportConfig: (Uri) -> Unit,
    onImportConfig: (Uri) -> Unit
) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val vio = LocalVioColors.current
    var editingDarkBg by remember { mutableStateOf(vio.isDark) }
    val activeBg = if (editingDarkBg) settings.darkBackground else settings.lightBackground

    // Zero-permission Android Photo Picker for custom background
    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            onUpdateBackground(editingDarkBg, activeBg.copy(uri = uri.toString(), scale = 1f, offsetX = 0f, offsetY = 0f))
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri -> if (uri != null) onExportConfig(uri) }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) onImportConfig(uri) }

    Column(modifier = Modifier.fillMaxSize()) {
        Surface(color = vio.glassSurface, tonalElevation = 2.dp) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
                Text("Appearance, Background & Security", style = MaterialTheme.typography.titleLarge)
            }
        }

        LazyColumn(
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Theme Switcher
            item {
                VioGlassCard(modifier = Modifier.fillMaxWidth()) {
                    Text("Theme Mode", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        ThemeMode.entries.forEachIndexed { idx, mode ->
                            SegmentedButton(
                                selected = settings.themeMode == mode,
                                onClick = { onThemeModeChange(mode) },
                                shape = SegmentedButtonDefaults.itemShape(idx, ThemeMode.entries.size)
                            ) { Text(mode.name) }
                        }
                    }
                }
            }

            // Custom Background Photo Editor (Dark & Light separate)
            item {
                VioGlassCard(modifier = Modifier.fillMaxWidth()) {
                    Text("Custom Background Image", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Pick a photo and customize crop, zoom, position, opacity, blur, and dim separately for Dark and Light themes.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        SegmentedButton(
                            selected = editingDarkBg,
                            onClick = { editingDarkBg = true },
                            shape = SegmentedButtonDefaults.itemShape(0, 2)
                        ) { Text("Dark Theme BG") }
                        SegmentedButton(
                            selected = !editingDarkBg,
                            onClick = { editingDarkBg = false },
                            shape = SegmentedButtonDefaults.itemShape(1, 2)
                        ) { Text("Light Theme BG") }
                    }
                    Spacer(Modifier.height(10.dp))

                    // Interactive Crop / Pan / Zoom Preview
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(170.dp)
                            .clip(MaterialTheme.shapes.medium)
                            .border(1.dp, vio.glassBorder, MaterialTheme.shapes.medium)
                            .pointerInput(editingDarkBg, activeBg) {
                                detectTransformGestures { _, pan, zoom, _ ->
                                    val newScale = (activeBg.scale * zoom).coerceIn(0.6f, 3.5f)
                                    val newX = (activeBg.offsetX + pan.x).coerceIn(-600f, 600f)
                                    val newY = (activeBg.offsetY + pan.y).coerceIn(-600f, 600f)
                                    onUpdateBackground(editingDarkBg, activeBg.copy(scale = newScale, offsetX = newX, offsetY = newY))
                                }
                            }
                    ) {
                        VioBackgroundContainer(bgConfig = activeBg) {
                            VioGlassCard(
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .padding(16.dp)
                            ) {
                                Text("Drag / Pinch to Position", style = MaterialTheme.typography.titleMedium)
                                Text("Sample glass panel readability check", style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                photoPickerLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Filled.PhotoLibrary, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Choose Photo")
                        }
                        if (activeBg.uri.isNotBlank()) {
                            OutlinedButton(onClick = {
                                onUpdateBackground(editingDarkBg, BackgroundConfig())
                            }) { Text("Reset") }
                        }
                    }

                    Spacer(Modifier.height(8.dp))
                    SliderRow("Scale / Zoom", activeBg.scale, 0.6f..3.0f) {
                        onUpdateBackground(editingDarkBg, activeBg.copy(scale = it))
                    }
                    SliderRow("Image Opacity", activeBg.opacity, 0.05f..1.0f) {
                        onUpdateBackground(editingDarkBg, activeBg.copy(opacity = it))
                    }
                    SliderRow("Blur (Android 12+)", activeBg.blurDp, 0f..24f) {
                        onUpdateBackground(editingDarkBg, activeBg.copy(blurDp = it))
                    }
                    SliderRow("Contrast Dim Overlay", activeBg.dimAlpha, 0f..0.85f) {
                        onUpdateBackground(editingDarkBg, activeBg.copy(dimAlpha = it))
                    }
                }
            }

            // Security & Execution Controls
            item {
                VioGlassCard(modifier = Modifier.fillMaxWidth()) {
                    Text("Security & Runtime Controls", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("AI Tool & Diff Approval Gate")
                            Text("Require confirmation before AI writes files or runs shell commands.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(checked = settings.requireToolApproval, onCheckedChange = onRequireApprovalChange)
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Offline Mode")
                            Text("Disable cloud API calls and rootfs downloads; use local tools & tutorials.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(checked = settings.offlineMode, onCheckedChange = onOfflineModeChange)
                    }
                }
            }

            // Import / Export
            item {
                VioGlassCard(modifier = Modifier.fillMaxWidth()) {
                    Text("Import / Export Configurations", style = MaterialTheme.typography.titleMedium)
                    Text("Transfer Skills, Snippets, and MCP server definitions safely (API keys are never exported).", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { exportLauncher.launch("vio-terminal-bundle.json") }, modifier = Modifier.weight(1f)) {
                            Text("Export JSON")
                        }
                        OutlinedButton(onClick = { importLauncher.launch(arrayOf("application/json", "*/*")) }, modifier = Modifier.weight(1f)) {
                            Text("Import JSON")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SliderRow(label: String, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.labelMedium)
            Text(String.format("%.2f", value), style = MaterialTheme.typography.labelSmall)
        }
        Slider(value = value, onValueChange = onChange, valueRange = range)
    }
}
