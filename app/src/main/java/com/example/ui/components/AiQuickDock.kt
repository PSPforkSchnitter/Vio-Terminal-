package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.local.AiProviderProfileEntity
import com.example.data.local.InstalledPackageEntity
import com.example.data.local.WorkspaceProjectEntity
import com.example.domain.ai.AgentRegistry
import com.example.domain.ai.AgentSupportLevel
import com.example.domain.ai.QuickAiTool
import com.example.domain.ai.ToolPricingTier
import com.example.domain.userspace.UserspaceDiagnostics
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalVioColors
import com.example.ui.theme.VioGlassCard
import com.example.ui.theme.VioStatusPill

@Composable
fun SideAiEdgeButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val vio = LocalVioColors.current
    Surface(
        onClick = onClick,
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.94f),
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        shadowElevation = 6.dp,
        shape = RoundedCornerShape(topStart = 18.dp, bottomStart = 18.dp),
        border = BorderStroke(1.dp, vio.glassBorder),
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 56.dp)
            .testTag("side_ai_dock_btn")
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.AutoAwesome,
                contentDescription = "Quick Install AI Tools",
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = "AI",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
fun AiQuickInstallSideDrawer(
    visible: Boolean,
    userspaceDiag: UserspaceDiagnostics,
    installedPackages: List<InstalledPackageEntity> = emptyList(),
    aiProfiles: List<AiProviderProfileEntity> = emptyList(),
    activeProject: WorkspaceProjectEntity? = null,
    lastSelectedToolId: String = "quick-kilo-code",
    installProgress: Float? = null,
    installLogs: List<String> = emptyList(),
    healthStatus: String? = null,
    onDismiss: () -> Unit,
    onSelectTool: (QuickAiTool) -> Unit = {},
    onSaveProviderConfig: (
        tool: QuickAiTool,
        profileId: String,
        providerType: String,
        baseUrl: String,
        modelId: String,
        rawApiKey: String?
    ) -> Unit = { _, _, _, _, _, _ -> },
    onHealthCheck: (QuickAiTool, AiProviderProfileEntity?, String) -> Unit = { _, _, _ -> },
    onInstallAndOpen: (QuickAiTool, String?) -> Unit
) {
    val vio = LocalVioColors.current
    var filterMode by remember { mutableStateOf(0) } // 0=All, 1=Free, 2=Paid
    var searchQuery by remember { mutableStateOf("") }
    var expandedToolId by remember(lastSelectedToolId) { mutableStateOf<String?>(lastSelectedToolId) }
    var showLogs by remember { mutableStateOf(false) }

    val installedPkgNames = remember(installedPackages) { installedPackages.map { it.name }.toSet() }
    val freeCount = remember { AgentRegistry.quickAiTools.count { it.pricing == ToolPricingTier.FREE } }
    val paidCount = remember { AgentRegistry.quickAiTools.count { it.pricing == ToolPricingTier.PAID } }

    val tools = remember(filterMode, searchQuery) {
        AgentRegistry.quickAiTools
            .filter { tool ->
                when (filterMode) {
                    1 -> tool.pricing == ToolPricingTier.FREE
                    2 -> tool.pricing == ToolPricingTier.PAID
                    else -> true
                }
            }
            .filter { tool ->
                if (searchQuery.isBlank()) true
                else tool.name.contains(searchQuery, true) ||
                    tool.subtitle.contains(searchQuery, true) ||
                    tool.freeQuotaNote.contains(searchQuery, true) ||
                    tool.modelSuggestions.any { it.contains(searchQuery, true) }
            }
    }

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(),
        exit = fadeOut()
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.45f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss
                )
        ) {
            AnimatedVisibility(
                visible = visible,
                enter = slideInHorizontally(initialOffsetX = { it }),
                exit = slideOutHorizontally(targetOffsetX = { it }),
                modifier = Modifier.align(Alignment.CenterEnd)
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.98f),
                    tonalElevation = 8.dp,
                    shape = RoundedCornerShape(topStart = 24.dp, bottomStart = 24.dp),
                    modifier = Modifier
                        .fillMaxHeight()
                        .widthIn(min = 310.dp, max = 410.dp)
                        .fillMaxWidth(0.9f)
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.End))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {}
                        )
                        .testTag("ai_quick_drawer")
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(14.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(8.dp))
                                Column {
                                    Text("AI Tools Quick Dock", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                                    Text(
                                        "Workspace: ${activeProject?.name ?: "none"}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                            IconButton(onClick = { showLogs = !showLogs }) {
                                Icon(Icons.Filled.ReceiptLong, contentDescription = "Toggle install logs")
                            }
                            IconButton(onClick = onDismiss) {
                                Icon(Icons.Filled.Close, contentDescription = "Close AI Dock")
                            }
                        }

                        Spacer(Modifier.height(6.dp))
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            placeholder = { Text("Search Kilo Code, OpenCode, Groq, Gemini...") },
                            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                            trailingIcon = {
                                if (searchQuery.isNotEmpty()) {
                                    IconButton(onClick = { searchQuery = "" }) {
                                        Icon(Icons.Filled.Clear, contentDescription = "Clear search")
                                    }
                                }
                            },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("ai_dock_search_input")
                        )

                        Spacer(Modifier.height(8.dp))
                        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                            listOf(
                                "All (${AgentRegistry.quickAiTools.size})",
                                "Free ($freeCount)",
                                "Paid ($paidCount)"
                            ).forEachIndexed { idx, label ->
                                SegmentedButton(
                                    selected = filterMode == idx,
                                    onClick = { filterMode = idx },
                                    shape = SegmentedButtonDefaults.itemShape(idx, 3),
                                    modifier = Modifier.testTag("ai_dock_filter_$idx")
                                ) {
                                    Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }

                        installProgress?.let { frac ->
                            Spacer(Modifier.height(8.dp))
                            LinearProgressIndicator(
                                progress = { frac.coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth().testTag("ai_dock_progress")
                            )
                        }

                        healthStatus?.let { status ->
                            Spacer(Modifier.height(6.dp))
                            Surface(
                                color = vio.codeBackground,
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = status,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = JetBrainsMonoFamily,
                                    color = if (status.startsWith("Connected")) vio.emerald else vio.amber,
                                    modifier = Modifier.padding(8.dp)
                                )
                            }
                        }

                        if (showLogs && installLogs.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            Surface(
                                color = vio.codeBackground,
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier.fillMaxWidth().heightIn(max = 110.dp)
                            ) {
                                Text(
                                    text = installLogs.takeLast(8).joinToString("\n"),
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 10.sp,
                                    modifier = Modifier.padding(8.dp)
                                )
                            }
                        }

                        Spacer(Modifier.height(10.dp))

                        LazyColumn(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            items(tools, key = { it.id }) { tool ->
                                val (support, supportDetail) = remember(tool.id, userspaceDiag) {
                                    tool.evaluateSupport(userspaceDiag)
                                }
                                val deps = remember(tool.id, userspaceDiag, installedPkgNames) {
                                    tool.evaluateDependencies(userspaceDiag, installedPkgNames)
                                }
                                val linkedProfile = remember(aiProfiles, tool.targetProfileId) {
                                    aiProfiles.firstOrNull { it.id == tool.targetProfileId } ?: aiProfiles.firstOrNull()
                                }
                                val isExpanded = expandedToolId == tool.id
                                val isLastSelected = lastSelectedToolId == tool.id

                                VioGlassCard(
                                    modifier = Modifier.fillMaxWidth(),
                                    cornerRadius = 16.dp
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            VioStatusPill(
                                                label = if (tool.pricing == ToolPricingTier.FREE) "FREE" else "PAID",
                                                color = if (tool.pricing == ToolPricingTier.FREE) vio.emerald else vio.amber
                                            )
                                            if (isLastSelected) {
                                                VioStatusPill("ACTIVE", MaterialTheme.colorScheme.primary)
                                            }
                                        }
                                        VioStatusPill(
                                            label = support.label,
                                            color = when (support) {
                                                AgentSupportLevel.SUPPORTED -> vio.emerald
                                                AgentSupportLevel.PARTIALLY_SUPPORTED -> vio.cyan
                                                AgentSupportLevel.UNSUPPORTED -> vio.rose
                                            }
                                        )
                                    }
                                    Spacer(Modifier.height(6.dp))
                                    Text(tool.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                    Text(tool.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                                    Spacer(Modifier.height(2.dp))
                                    Text(tool.freeQuotaNote, style = MaterialTheme.typography.labelSmall, color = vio.emerald)
                                    Spacer(Modifier.height(2.dp))
                                    Text(supportDetail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

                                    Spacer(Modifier.height(6.dp))
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Button(
                                            onClick = {
                                                onSelectTool(tool)
                                                onInstallAndOpen(tool, linkedProfile?.id)
                                            },
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(12.dp))
                                                .testTag("quick_install_open_${tool.id}")
                                        ) {
                                            Icon(Icons.Filled.RocketLaunch, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text(if (tool.cliAgentId != null) "Install & Open" else "Open Workspace")
                                        }
                                        OutlinedButton(
                                            onClick = {
                                                expandedToolId = if (isExpanded) null else tool.id
                                                onSelectTool(tool)
                                            },
                                            modifier = Modifier.testTag("quick_config_${tool.id}")
                                        ) {
                                            Icon(
                                                imageVector = if (isExpanded) Icons.Filled.ExpandLess else Icons.Filled.Tune,
                                                contentDescription = "Configure ${tool.name}",
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }

                                    if (isExpanded) {
                                        Spacer(Modifier.height(10.dp))
                                        HorizontalDivider()
                                        Spacer(Modifier.height(8.dp))

                                        // Dependency checks
                                        Text("Runtime Dependencies", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                                        deps.forEach { d ->
                                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 2.dp)) {
                                                Icon(
                                                    imageVector = if (d.satisfied) Icons.Filled.CheckCircle else Icons.Filled.Warning,
                                                    contentDescription = null,
                                                    tint = if (d.satisfied) vio.emerald else vio.amber,
                                                    modifier = Modifier.size(14.dp)
                                                )
                                                Spacer(Modifier.width(6.dp))
                                                Text("${d.name}: ${d.detail}", style = MaterialTheme.typography.labelSmall)
                                            }
                                        }

                                        if (linkedProfile != null) {
                                            Spacer(Modifier.height(8.dp))
                                            var customBaseUrl by remember(linkedProfile.id) { mutableStateOf(linkedProfile.baseUrl) }
                                            var customModelId by remember(linkedProfile.id) { mutableStateOf(linkedProfile.modelId) }
                                            var rawKeyInput by remember(linkedProfile.id) { mutableStateOf("") }
                                            val hasStoredKey = linkedProfile.encryptedApiKey.isNotBlank()

                                            if (tool.modelSuggestions.isNotEmpty()) {
                                                Text("Suggested Models", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                                                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                    items(tool.modelSuggestions) { suggestion ->
                                                        FilterChip(
                                                            selected = customModelId == suggestion,
                                                            onClick = { customModelId = suggestion },
                                                            label = { Text(suggestion, fontSize = 11.sp) }
                                                        )
                                                    }
                                                }
                                            }
                                            Spacer(Modifier.height(6.dp))
                                            OutlinedTextField(
                                                value = customModelId,
                                                onValueChange = { customModelId = it },
                                                label = { Text("Model ID") },
                                                singleLine = true,
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                            Spacer(Modifier.height(6.dp))
                                            OutlinedTextField(
                                                value = customBaseUrl,
                                                onValueChange = { customBaseUrl = it },
                                                label = { Text("OpenAI-Compatible / API Endpoint URL") },
                                                singleLine = true,
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                            Spacer(Modifier.height(6.dp))
                                            OutlinedTextField(
                                                value = rawKeyInput,
                                                onValueChange = { rawKeyInput = it },
                                                label = {
                                                    Text(if (hasStoredKey) "API Key (Keystore saved • enter to replace)" else "API Key (encrypted via AndroidKeyStore)")
                                                },
                                                visualTransformation = PasswordVisualTransformation(),
                                                singleLine = true,
                                                modifier = Modifier.fillMaxWidth().testTag("quick_api_key_${tool.id}")
                                            )
                                            Spacer(Modifier.height(8.dp))
                                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                OutlinedButton(
                                                    onClick = {
                                                        onSaveProviderConfig(
                                                            tool,
                                                            linkedProfile.id,
                                                            linkedProfile.providerType,
                                                            customBaseUrl,
                                                            customModelId,
                                                            rawKeyInput.takeIf { it.isNotBlank() }
                                                        )
                                                        rawKeyInput = ""
                                                    },
                                                    modifier = Modifier.weight(1f)
                                                ) { Text("Save Key/Model") }
                                                OutlinedButton(
                                                    onClick = {
                                                        onHealthCheck(
                                                            tool,
                                                            linkedProfile.copy(baseUrl = customBaseUrl, modelId = customModelId),
                                                            rawKeyInput
                                                        )
                                                    },
                                                    modifier = Modifier.weight(1f).testTag("quick_health_${tool.id}")
                                                ) { Text("Health Check") }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
