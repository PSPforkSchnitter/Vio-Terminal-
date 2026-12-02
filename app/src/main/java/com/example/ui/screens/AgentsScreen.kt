package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.datastore.AppSettings
import com.example.data.local.*
import com.example.domain.ai.AgentInstallPlan
import com.example.domain.ai.AgentRegistry
import com.example.domain.ai.AgentSupportLevel
import com.example.domain.ai.PendingToolAction
import com.example.domain.userspace.UserspaceDiagnostics
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalVioColors
import com.example.ui.theme.VioGlassCard
import com.example.ui.theme.VioStatusPill
import com.example.ui.viewmodel.AgentsViewModel
import org.json.JSONArray
import java.util.UUID

@Composable
fun AgentsScreen(
    vm: AgentsViewModel,
    activeProject: WorkspaceProjectEntity?,
    settings: AppSettings,
    onTryCommandInTerminal: (String) -> Unit
) {
    val profiles by vm.aiProfiles.collectAsStateWithLifecycle()
    val selectedProfile by vm.selectedProfile.collectAsStateWithLifecycle()
    val messages by vm.chatMessages.collectAsStateWithLifecycle()
    val isBusy by vm.isAgentBusy.collectAsStateWithLifecycle()
    val streamingDraftText by vm.streamingDraftText.collectAsStateWithLifecycle()
    val lastPromptError by vm.lastPromptError.collectAsStateWithLifecycle()
    val pendingAction by vm.pendingAction.collectAsStateWithLifecycle()
    val installedAgents by vm.installedAgents.collectAsStateWithLifecycle()
    val mcpServers by vm.mcpServers.collectAsStateWithLifecycle()
    val skills by vm.skills.collectAsStateWithLifecycle()
    val wizardPlan by vm.wizardPlan.collectAsStateWithLifecycle()
    val notice by vm.agentNotice.collectAsStateWithLifecycle()

    LaunchedEffect(activeProject?.id) {
        activeProject?.let { vm.bindProject(it.id) }
    }

    var tab by remember { mutableStateOf(0) } // 0=Agent Shell, 1=CLI Agents & Wizard, 2=MCP & Skills
    var editingProfile by remember { mutableStateOf<AiProviderProfileEntity?>(null) }

    Column(modifier = Modifier.fillMaxSize()) {
        Surface(color = LocalVioColors.current.glassSurface, tonalElevation = 2.dp) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    listOf("Agent Shell", "CLI Agents", "MCP & Skills").forEachIndexed { idx, label ->
                        SegmentedButton(
                            selected = tab == idx,
                            onClick = { tab = idx },
                            shape = SegmentedButtonDefaults.itemShape(idx, 3)
                        ) { Text(label, maxLines = 1) }
                    }
                }
                notice?.let { msg ->
                    Spacer(Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text(msg, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                        IconButton(onClick = vm::dismissNotice, modifier = Modifier.size(24.dp)) {
                            Icon(Icons.Filled.Close, contentDescription = "Dismiss", modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }

        when (tab) {
            0 -> AgentShellPane(
                profiles = profiles,
                selectedProfile = selectedProfile,
                activeProject = activeProject,
                messages = messages,
                isBusy = isBusy,
                streamingDraftText = streamingDraftText,
                lastPromptError = lastPromptError,
                pendingAction = pendingAction,
                requireApproval = settings.requireToolApproval,
                offlineMode = settings.offlineMode,
                onSelectProfile = vm::selectProfile,
                onEditProfile = { editingProfile = it },
                onNewProfile = {
                    editingProfile = AiProviderProfileEntity(
                        id = "profile_${UUID.randomUUID().toString().take(8)}",
                        name = "Custom OpenAI Endpoint",
                        providerType = "CUSTOM",
                        baseUrl = "https://api.openai.com/v1/chat/completions",
                        modelId = "gpt-4.1-mini"
                    )
                },
                onTestProfile = { vm.testProfileConnection(it) },
                onClearChat = vm::clearChat,
                onSendPrompt = { prompt ->
                    activeProject?.let { vm.sendAgentPrompt(prompt, it, settings.requireToolApproval) }
                },
                onCancelRun = vm::cancelAgentRun,
                onRetryLast = {
                    activeProject?.let { vm.retryLastPrompt(it, settings.requireToolApproval) }
                },
                onDismissError = vm::dismissLastPromptError,
                onResolveApproval = vm::resolvePendingApproval
            )
            1 -> CliAgentsManagerPane(
                agents = installedAgents,
                userspaceDiag = vm.userspaceDiagSnapshot(),
                onLaunchWizard = vm::openWizardForAgent,
                onSwitchToNativeShell = { tab = 0 }
            )
            2 -> McpAndSkillsPane(
                mcpServers = mcpServers,
                skills = skills,
                onAddMcp = vm::addOrUpdateMcpServer,
                onSyncMcp = vm::syncMcpServer,
                onToggleMcp = vm::toggleMcpServerEnabled,
                onToggleMcpTool = vm::toggleMcpTool,
                onDeleteMcp = vm::deleteMcpServer,
                onSaveSkill = vm::saveSkill,
                onImportSkillUri = vm::importSkillFromUri,
                onToggleSkill = vm::toggleSkill,
                onDeleteSkill = vm::deleteSkill
            )
        }
    }

    editingProfile?.let { prof ->
        ProfileEditorDialog(
            profile = prof,
            onDismiss = { editingProfile = null },
            onSave = { updated, rawKey ->
                vm.saveProfile(updated, rawKey)
                editingProfile = null
            },
            onTest = { updated, rawKey ->
                vm.testProfileConnection(updated, rawKey)
            },
            onDelete = {
                vm.deleteProfile(prof.id)
                editingProfile = null
            }
        )
    }

    wizardPlan?.let { plan ->
        val agent = installedAgents.firstOrNull { it.id == plan.agentId }
        if (agent != null) {
            SmartInstallWizardDialog(
                agent = agent,
                plan = plan,
                onDismiss = vm::closeWizard,
                onConfirmStage = { vm.executeWizardStaging(agent, plan) },
                onTryInTerminal = { cmd ->
                    vm.closeWizard()
                    onTryCommandInTerminal(cmd)
                },
                onUseNativeShell = {
                    vm.closeWizard()
                    tab = 0
                }
            )
        }
    }
}

@Composable
private fun AgentShellPane(
    profiles: List<AiProviderProfileEntity>,
    selectedProfile: AiProviderProfileEntity?,
    activeProject: WorkspaceProjectEntity?,
    messages: List<AgentChatMessageEntity>,
    isBusy: Boolean,
    streamingDraftText: String,
    lastPromptError: String?,
    pendingAction: PendingToolAction?,
    requireApproval: Boolean,
    offlineMode: Boolean,
    onSelectProfile: (String) -> Unit,
    onEditProfile: (AiProviderProfileEntity) -> Unit,
    onNewProfile: () -> Unit,
    onTestProfile: (AiProviderProfileEntity) -> Unit,
    onClearChat: () -> Unit,
    onSendPrompt: (String) -> Unit,
    onCancelRun: () -> Unit,
    onRetryLast: () -> Unit,
    onDismissError: () -> Unit,
    onResolveApproval: (Boolean) -> Unit
) {
    val vio = LocalVioColors.current
    var promptText by remember { mutableStateOf("") }
    var showProfileMenu by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize()) {
        // Model Profile Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(modifier = Modifier.weight(1f)) {
                OutlinedButton(onClick = { showProfileMenu = true }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = selectedProfile?.let { "${it.name} (${it.modelId})" } ?: "Select Model",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
                }
                DropdownMenu(expanded = showProfileMenu, onDismissRequest = { showProfileMenu = false }) {
                    profiles.forEach { p ->
                        DropdownMenuItem(
                            text = { Text("${p.name} • ${p.providerType}") },
                            onClick = { onSelectProfile(p.id); showProfileMenu = false }
                        )
                    }
                    HorizontalDivider()
                    DropdownMenuItem(text = { Text("+ Add Custom Model Profile") }, onClick = { showProfileMenu = false; onNewProfile() })
                }
            }
            selectedProfile?.let { prof ->
                IconButton(onClick = { onEditProfile(prof) }) { Icon(Icons.Filled.Tune, contentDescription = "Configure model") }
                IconButton(onClick = { onTestProfile(prof) }) { Icon(Icons.Filled.NetworkCheck, contentDescription = "Test connection") }
            }
            IconButton(onClick = onClearChat) { Icon(Icons.Filled.DeleteSweep, contentDescription = "Clear chat") }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            VioStatusPill("Workspace: ${activeProject?.name ?: "none"}", MaterialTheme.colorScheme.primary)
            VioStatusPill(
                if (requireApproval) "Tool Gate: ON" else "Tool Gate: Auto",
                if (requireApproval) vio.emerald else vio.amber
            )
            if (offlineMode) VioStatusPill("Offline Mode", vio.rose)
        }

        // Messages List
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (messages.isEmpty()) {
                item {
                    VioGlassCard(modifier = Modifier.fillMaxWidth()) {
                        Text("Vio AI Coding Agent Shell", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Configure an API key (OpenAI, Gemini, Anthropic, DeepSeek, OpenRouter) or a local Ollama endpoint via the Tune icon above. The agent can read files, propose diffs, run commands, inspect Git, and call enabled MCP tools inside your active workspace.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            items(messages, key = { it.id }) { msg ->
                val isUser = msg.role == "USER"
                val isTool = msg.role == "TOOL"
                VioGlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadius = 14.dp
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = when (msg.role) {
                                "USER" -> "You"
                                "TOOL" -> "Tool: ${msg.toolName}"
                                "SYSTEM" -> "System"
                                else -> selectedProfile?.name ?: "Agent"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = if (isUser) MaterialTheme.colorScheme.primary else if (isTool) vio.cyan else vio.emerald,
                            fontWeight = FontWeight.Bold
                        )
                        if (msg.approvalStatus != "NONE") {
                            Text(msg.approvalStatus, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = msg.content,
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = if (isTool) JetBrainsMonoFamily else MaterialTheme.typography.bodyMedium.fontFamily
                    )
                    if (!msg.diffPreview.isNullOrBlank() && isTool) {
                        Spacer(Modifier.height(6.dp))
                        Surface(color = vio.codeBackground, shape = MaterialTheme.shapes.small) {
                            Text(
                                text = msg.diffPreview.take(900),
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 11.sp,
                                modifier = Modifier.padding(8.dp)
                            )
                        }
                    }
                }
            }

            // Streaming Live Draft
            if (isBusy && streamingDraftText.isNotBlank()) {
                item {
                    VioGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 14.dp) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${selectedProfile?.name ?: "Agent"} (streaming...)",
                                style = MaterialTheme.typography.labelMedium,
                                color = vio.cyan,
                                fontWeight = FontWeight.Bold
                            )
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(streamingDraftText, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }

            // Error Recovery Banner
            lastPromptError?.let { err ->
                item {
                    VioGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 14.dp) {
                        Text("Request Error", style = MaterialTheme.typography.titleSmall, color = vio.rose, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(4.dp))
                        Text(err, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = onRetryLast, modifier = Modifier.testTag("agent_retry_btn")) {
                                Text("Retry")
                            }
                            selectedProfile?.let { prof ->
                                OutlinedButton(onClick = { onEditProfile(prof) }) {
                                    Text("Fix Key / Model")
                                }
                            }
                            TextButton(onClick = onDismissError) { Text("Dismiss") }
                        }
                    }
                }
            }

            // Pending Approval Diff Card
            pendingAction?.let { pending ->
                item {
                    VioGlassCard(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Permission Required: ${pending.toolName}", style = MaterialTheme.typography.titleMedium, color = if (pending.isDangerous) vio.rose else vio.amber)
                            if (pending.isDangerous) {
                                VioStatusPill("DESTRUCTIVE", vio.rose)
                            }
                        }
                        Text("Target: ${pending.targetPath}", style = MaterialTheme.typography.labelSmall)
                        pending.diffPreview?.let { diff ->
                            Spacer(Modifier.height(6.dp))
                            Surface(color = vio.codeBackground, shape = MaterialTheme.shapes.small) {
                                Text(diff.take(1500), fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, modifier = Modifier.padding(8.dp))
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(
                                onClick = { onResolveApproval(true) },
                                modifier = Modifier.weight(1f).testTag("approve_tool_btn")
                            ) { Text("Approve") }
                            OutlinedButton(
                                onClick = { onResolveApproval(false) },
                                modifier = Modifier.weight(1f).testTag("reject_tool_btn")
                            ) { Text("Reject") }
                        }
                    }
                }
            }
        }

        // Prompt Input + Cancel
        Surface(color = vio.glassSurface, tonalElevation = 3.dp) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = promptText,
                    onValueChange = { promptText = it },
                    placeholder = { Text(if (isBusy) "Streaming response..." else "Ask agent to inspect, patch, test, or commit...") },
                    enabled = !isBusy && !offlineMode,
                    maxLines = 4,
                    modifier = Modifier.weight(1f).testTag("agent_prompt_input")
                )
                if (isBusy) {
                    FilledIconButton(
                        onClick = onCancelRun,
                        colors = IconButtonDefaults.filledIconButtonColors(containerColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier.testTag("agent_cancel_btn")
                    ) {
                        Icon(Icons.Filled.Stop, contentDescription = "Cancel agent run")
                    }
                } else {
                    FilledIconButton(
                        onClick = {
                            val p = promptText
                            promptText = ""
                            onSendPrompt(p)
                        },
                        enabled = promptText.isNotBlank() && !offlineMode,
                        modifier = Modifier.testTag("agent_send_btn")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send prompt")
                    }
                }
            }
        }
    }
}

@Composable
private fun CliAgentsManagerPane(
    agents: List<InstalledAgentEntity>,
    userspaceDiag: UserspaceDiagnostics,
    onLaunchWizard: (InstalledAgentEntity) -> Unit,
    onSwitchToNativeShell: () -> Unit
) {
    val vio = LocalVioColors.current
    LazyColumn(
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            VioGlassCard(modifier = Modifier.fillMaxWidth()) {
                Text("AI Coding CLI Agents & Smart Installer", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Install & configure external coding CLIs inside \$PREFIX via the 10-step Smart Installation Wizard, or use Vio's native Agent Shell right away without PRoot.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        items(agents, key = { it.id }) { agent ->
            val support = remember(agent.id, userspaceDiag) {
                AgentRegistry.buildInstallPlan(agent.id, null, userspaceDiag).supportLevel
            }
            VioGlassCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(agent.name, style = MaterialTheme.typography.titleMedium)
                        Text("${agent.packageName} • ${agent.distroId}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        val statusColor = when (agent.status) {
                            "INSTALLED" -> vio.emerald
                            "STAGED" -> vio.cyan
                            else -> vio.amber
                        }
                        VioStatusPill(agent.status, statusColor)
                        VioStatusPill(
                            label = support.label,
                            color = when (support) {
                                AgentSupportLevel.SUPPORTED -> vio.emerald
                                AgentSupportLevel.PARTIALLY_SUPPORTED -> vio.cyan
                                AgentSupportLevel.UNSUPPORTED -> vio.rose
                            }
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(agent.compatibilityNote, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (agent.lastLog.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(agent.lastLog, style = MaterialTheme.typography.labelSmall, color = vio.cyan)
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { onLaunchWizard(agent) },
                        modifier = Modifier.weight(1f).testTag("wizard_btn_${agent.id}")
                    ) { Text("Install Wizard") }
                    OutlinedButton(onClick = onSwitchToNativeShell) { Text("Native Shell") }
                }
            }
        }
    }
}

@Composable
private fun McpAndSkillsPane(
    mcpServers: List<McpServerEntity>,
    skills: List<SkillEntity>,
    onAddMcp: (String, String, String, String, String) -> Unit,
    onSyncMcp: (McpServerEntity) -> Unit,
    onToggleMcp: (McpServerEntity) -> Unit,
    onToggleMcpTool: (McpServerEntity, String) -> Unit,
    onDeleteMcp: (String) -> Unit,
    onSaveSkill: (String, String, String, String, String) -> Unit,
    onImportSkillUri: (Uri) -> Unit,
    onToggleSkill: (SkillEntity) -> Unit,
    onDeleteSkill: (String) -> Unit
) {
    val vio = LocalVioColors.current
    var showAddMcp by remember { mutableStateOf(false) }
    var showAddSkill by remember { mutableStateOf(false) }

    val skillFileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onImportSkillUri(uri)
    }

    LazyColumn(
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // MCP Section
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("MCP Servers (${mcpServers.size})", style = MaterialTheme.typography.titleLarge)
                Button(onClick = { showAddMcp = true }) { Text("+ Add MCP") }
            }
        }

        if (mcpServers.isEmpty()) {
            item {
                VioGlassCard(modifier = Modifier.fillMaxWidth()) {
                    Text("No MCP servers configured. Add an HTTP JSON-RPC endpoint or stdio command to expose external tools to Vio Agent Shell.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        } else {
            items(mcpServers, key = { it.id }) { server ->
                val tools = remember(server.toolsJson) {
                    runCatching {
                        val arr = JSONArray(server.toolsJson)
                        List(arr.length()) { arr.getJSONObject(it).getString("name") }
                    }.getOrDefault(emptyList())
                }
                val disabled = remember(server.disabledToolsJson) {
                    runCatching {
                        val arr = JSONArray(server.disabledToolsJson)
                        List(arr.length()) { arr.getString(it) }.toSet()
                    }.getOrDefault(emptySet())
                }

                VioGlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("${server.name} (${server.transport})", style = MaterialTheme.typography.titleMedium)
                            Text(server.endpointOrCommand, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(checked = server.enabled, onCheckedChange = { onToggleMcp(server) })
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        VioStatusPill(server.status, if (server.status == "CONNECTED") vio.emerald else vio.amber)
                        TextButton(onClick = { onSyncMcp(server) }) { Text("Test & Sync") }
                        TextButton(onClick = { onDeleteMcp(server.id) }) { Text("Remove", color = vio.rose) }
                    }
                    if (tools.isNotEmpty()) {
                        Text("Tools (${tools.size}):", style = MaterialTheme.typography.labelMedium)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(tools) { tName ->
                                FilterChip(
                                    selected = tName !in disabled,
                                    onClick = { onToggleMcpTool(server, tName) },
                                    label = { Text(tName, fontFamily = JetBrainsMonoFamily, fontSize = 11.sp) }
                                )
                            }
                        }
                    }
                    if (server.lastLogs.isNotBlank()) {
                        Text(server.lastLogs, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }

        // Skills Section
        item {
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("AI Skills (${skills.size})", style = MaterialTheme.typography.titleLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = { skillFileLauncher.launch(arrayOf("text/*")) }) { Text("Import") }
                    Button(onClick = { showAddSkill = true }) { Text("+ Create") }
                }
            }
        }

        items(skills, key = { it.id }) { skill ->
            VioGlassCard(modifier = Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(skill.name, style = MaterialTheme.typography.titleMedium)
                        Text(skill.format, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                    Switch(checked = skill.enabled, onCheckedChange = { onToggleSkill(skill) })
                }
                Spacer(Modifier.height(4.dp))
                Text(skill.description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                Surface(color = vio.codeBackground, shape = MaterialTheme.shapes.small) {
                    Text(skill.instructions.take(260), fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, modifier = Modifier.padding(8.dp))
                }
                if (!skill.isBuiltIn) {
                    TextButton(onClick = { onDeleteSkill(skill.id) }) { Text("Delete Skill", color = vio.rose) }
                }
            }
        }
    }

    if (showAddMcp) {
        var name by remember { mutableStateOf("") }
        var transport by remember { mutableStateOf("HTTP") }
        var endpoint by remember { mutableStateOf("http://127.0.0.1:3000/mcp") }
        var args by remember { mutableStateOf("") }
        var env by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddMcp = false },
            title = { Text("Add MCP Server") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Server Name") }, singleLine = true)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = transport == "HTTP", onClick = { transport = "HTTP" }, label = { Text("HTTP") })
                        FilterChip(selected = transport == "STDIO", onClick = { transport = "STDIO" }, label = { Text("STDIO") })
                    }
                    OutlinedTextField(
                        value = endpoint,
                        onValueChange = { endpoint = it },
                        label = { Text(if (transport == "HTTP") "MCP Endpoint URL" else "Command (e.g. npx)") },
                        singleLine = true
                    )
                    if (transport == "STDIO") {
                        OutlinedTextField(value = args, onValueChange = { args = it }, label = { Text("Args (comma-separated)") }, singleLine = true)
                    }
                    OutlinedTextField(value = env, onValueChange = { env = it }, label = { Text("Headers/Env (KEY=VAL per line)") }, maxLines = 3)
                }
            },
            confirmButton = {
                Button(onClick = { onAddMcp(name.ifBlank { "MCP Server" }, transport, endpoint, args, env); showAddMcp = false }) { Text("Save & Sync") }
            },
            dismissButton = { TextButton(onClick = { showAddMcp = false }) { Text("Cancel") } }
        )
    }

    if (showAddSkill) {
        var name by remember { mutableStateOf("") }
        var format by remember { mutableStateOf("SKILL_MD") }
        var desc by remember { mutableStateOf("") }
        var instr by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddSkill = false },
            title = { Text("Create AI Skill") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Skill Name") }, singleLine = true)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(listOf("SKILL_MD", "AGENTS_MD", "CLAUDE_MD", "CURSORRULES")) { fmt ->
                            FilterChip(selected = format == fmt, onClick = { format = fmt }, label = { Text(fmt) })
                        }
                    }
                    OutlinedTextField(value = desc, onValueChange = { desc = it }, label = { Text("Summary") }, singleLine = true)
                    OutlinedTextField(value = instr, onValueChange = { instr = it }, label = { Text("Markdown Instructions") }, minLines = 4, maxLines = 6)
                }
            },
            confirmButton = {
                Button(onClick = { onSaveSkill(name.ifBlank { "Custom Skill" }, format, desc, instr, ""); showAddSkill = false }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showAddSkill = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun ProfileEditorDialog(
    profile: AiProviderProfileEntity,
    onDismiss: () -> Unit,
    onSave: (AiProviderProfileEntity, String?) -> Unit,
    onTest: (AiProviderProfileEntity, String) -> Unit,
    onDelete: () -> Unit
) {
    var name by remember { mutableStateOf(profile.name) }
    var provider by remember { mutableStateOf(profile.providerType) }
    var baseUrl by remember { mutableStateOf(profile.baseUrl) }
    var modelId by remember { mutableStateOf(profile.modelId) }
    var rawApiKey by remember { mutableStateOf("") }
    var temperature by remember { mutableStateOf(profile.temperature) }
    var sysPrompt by remember { mutableStateOf(profile.systemPrompt) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Configure AI Profile") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Profile Name") }, singleLine = true)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(listOf("OPENAI", "GEMINI", "ANTHROPIC", "DEEPSEEK", "OPENROUTER", "CUSTOM")) { p ->
                        FilterChip(selected = provider == p, onClick = { provider = p }, label = { Text(p) })
                    }
                }
                OutlinedTextField(value = baseUrl, onValueChange = { baseUrl = it }, label = { Text("API URL") }, singleLine = true)
                OutlinedTextField(value = modelId, onValueChange = { modelId = it }, label = { Text("Model ID") }, singleLine = true)
                OutlinedTextField(
                    value = rawApiKey,
                    onValueChange = { rawApiKey = it },
                    label = { Text("API Key (leave blank to keep existing)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true
                )
                Text("Temperature: ${String.format("%.2f", temperature)}", style = MaterialTheme.typography.labelSmall)
                Slider(value = temperature, onValueChange = { temperature = it }, valueRange = 0f..1.5f)
                OutlinedTextField(value = sysPrompt, onValueChange = { sysPrompt = it }, label = { Text("System Prompt") }, maxLines = 3)
                Text("Last test: ${profile.lastTestedStatus}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(onClick = {
                    val updated = profile.copy(name = name, providerType = provider, baseUrl = baseUrl, modelId = modelId, temperature = temperature, systemPrompt = sysPrompt)
                    onTest(updated, rawApiKey)
                }) { Text("Test") }
                Button(onClick = {
                    val updated = profile.copy(name = name, providerType = provider, baseUrl = baseUrl, modelId = modelId, temperature = temperature, systemPrompt = sysPrompt)
                    onSave(updated, rawApiKey.takeIf { it.isNotBlank() })
                }) { Text("Save") }
            }
        },
        dismissButton = {
            Row {
                if (!profile.id.startsWith("profile-")) {
                    TextButton(onClick = onDelete) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                }
                TextButton(onClick = onDismiss) { Text("Close") }
            }
        }
    )
}

@Composable
private fun SmartInstallWizardDialog(
    agent: InstalledAgentEntity,
    plan: AgentInstallPlan,
    onDismiss: () -> Unit,
    onConfirmStage: () -> Unit,
    onTryInTerminal: (String) -> Unit,
    onUseNativeShell: () -> Unit
) {
    val vio = LocalVioColors.current
    var showTutorial by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Smart Installer: ${agent.name}") },
        text = {
            LazyColumn(
                modifier = Modifier.heightIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (!showTutorial) {
                    items(plan.steps) { step ->
                        Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth()) {
                            Icon(
                                imageVector = if (step.passed) Icons.Filled.CheckCircle else Icons.Filled.Warning,
                                contentDescription = null,
                                tint = if (step.passed) vio.emerald else vio.amber,
                                modifier = Modifier.size(18.dp).padding(top = 2.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text("${step.number}. ${step.title}", style = MaterialTheme.typography.titleMedium)
                                Text(step.detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                step.commandPreview?.let { cmd ->
                                    Text(cmd, fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                    }
                } else {
                    item {
                        Text(plan.tutorialTitle, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.height(6.dp))
                        plan.tutorialSteps.forEachIndexed { idx, txt ->
                            Text("${idx + 1}. $txt", style = MaterialTheme.typography.bodyMedium)
                            Spacer(Modifier.height(4.dp))
                        }
                    }
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (!showTutorial) {
                    Button(onClick = {
                        onConfirmStage()
                        showTutorial = true
                    }) { Text("Approve & Stage") }
                } else {
                    Button(onClick = onUseNativeShell) { Text("Open Native Shell") }
                    OutlinedButton(onClick = { onTryInTerminal(plan.installCommand) }) { Text("Terminal") }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}
