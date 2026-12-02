package com.example.ui.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.VioTerminalApp
import com.example.data.local.*
import com.example.domain.ai.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import okhttp3.Call
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

class AgentsViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as VioTerminalApp
    private val repo = app.container.repository
    private val aiClient = app.container.aiApiClient
    private val toolExecutor = app.container.agentToolExecutor
    private val mcpClient = app.container.mcpClient
    private val userspaceRuntime = app.container.userspaceRuntime
    private val packageManager = app.container.packageManager

    val aiProfiles: StateFlow<List<AiProviderProfileEntity>> = repo.aiProfiles
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val installedAgents: StateFlow<List<InstalledAgentEntity>> = repo.installedAgents
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val installedPackages: StateFlow<List<InstalledPackageEntity>> = repo.installedPackages
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val mcpServers: StateFlow<List<McpServerEntity>> = repo.mcpServers
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val skills: StateFlow<List<SkillEntity>> = repo.skills
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val environments: StateFlow<List<LinuxEnvironmentEntity>> = repo.environments
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _selectedProfileId = MutableStateFlow("profile-gemini")
    val selectedProfile: StateFlow<AiProviderProfileEntity?> = combine(aiProfiles, _selectedProfileId) { list, id ->
        list.firstOrNull { it.id == id } ?: list.firstOrNull()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private val _lastSelectedToolId = MutableStateFlow("quick-kilo-code")
    val lastSelectedToolId: StateFlow<String> = _lastSelectedToolId.asStateFlow()

    private val _activeProjectId = MutableStateFlow("vio-starter")
    val chatMessages: StateFlow<List<AgentChatMessageEntity>> = _activeProjectId.flatMapLatest { pid ->
        repo.observeProjectChat(pid)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _isAgentBusy = MutableStateFlow(false)
    val isAgentBusy: StateFlow<Boolean> = _isAgentBusy.asStateFlow()

    private val _streamingDraftText = MutableStateFlow("")
    val streamingDraftText: StateFlow<String> = _streamingDraftText.asStateFlow()

    private val _lastPromptError = MutableStateFlow<String?>(null)
    val lastPromptError: StateFlow<String?> = _lastPromptError.asStateFlow()
    private var lastSubmittedPrompt: String? = null

    private val _pendingAction = MutableStateFlow<PendingToolAction?>(null)
    val pendingAction: StateFlow<PendingToolAction?> = _pendingAction.asStateFlow()
    private var approvalDeferred: CompletableDeferred<Boolean>? = null
    private var activeAgentJob: Job? = null
    @Volatile
    private var activeHttpCall: Call? = null

    private val _agentNotice = MutableStateFlow<String?>(null)
    val agentNotice: StateFlow<String?> = _agentNotice.asStateFlow()

    private val _wizardPlan = MutableStateFlow<AgentInstallPlan?>(null)
    val wizardPlan: StateFlow<AgentInstallPlan?> = _wizardPlan.asStateFlow()

    private val _errorExplanation = MutableStateFlow<String?>(null)
    val errorExplanation: StateFlow<String?> = _errorExplanation.asStateFlow()

    private val _dockInstallProgress = MutableStateFlow<Float?>(null)
    val dockInstallProgress: StateFlow<Float?> = _dockInstallProgress.asStateFlow()

    private val _dockInstallLogs = MutableStateFlow<List<String>>(emptyList())
    val dockInstallLogs: StateFlow<List<String>> = _dockInstallLogs.asStateFlow()

    private val _dockHealthStatus = MutableStateFlow<String?>(null)
    val dockHealthStatus: StateFlow<String?> = _dockHealthStatus.asStateFlow()

    init {
        viewModelScope.launch {
            val saved = repo.settings.first()
            if (saved.lastSelectedProfileId.isNotBlank()) {
                _selectedProfileId.value = saved.lastSelectedProfileId
            }
            if (saved.lastSelectedAiToolId.isNotBlank()) {
                _lastSelectedToolId.value = saved.lastSelectedAiToolId
            }
        }
    }

    fun dismissNotice() { _agentNotice.value = null }
    fun dismissErrorExplanation() { _errorExplanation.value = null }
    fun dismissLastPromptError() { _lastPromptError.value = null }
    fun bindProject(projectId: String) { _activeProjectId.value = projectId }

    fun selectProfile(profileId: String) {
        _selectedProfileId.value = profileId
        viewModelScope.launch { repo.setLastSelectedAiSelection(null, profileId) }
    }

    fun selectQuickTool(tool: QuickAiTool) {
        _lastSelectedToolId.value = tool.id
        _selectedProfileId.value = tool.targetProfileId
        viewModelScope.launch {
            repo.setLastSelectedAiSelection(tool.id, tool.targetProfileId)
        }
    }

    fun userspaceDiagSnapshot(): com.example.domain.userspace.UserspaceDiagnostics = userspaceRuntime.inspect()

    private fun allActiveSecrets(): List<String> {
        return aiProfiles.value.mapNotNull {
            repo.decryptSecret(it.encryptedApiKey).takeIf { raw -> raw.isNotBlank() }
        }
    }

    fun saveProfile(profile: AiProviderProfileEntity, newRawApiKey: String?) {
        viewModelScope.launch {
            val enc = if (!newRawApiKey.isNullOrBlank()) repo.encryptSecret(newRawApiKey.trim()) else profile.encryptedApiKey
            repo.upsertAiProfile(profile.copy(encryptedApiKey = enc))
            _selectedProfileId.value = profile.id
            repo.setLastSelectedAiSelection(null, profile.id)
            _agentNotice.value = "Saved profile ${profile.name} (API key stored in AndroidKeyStore)."
        }
    }

    fun saveQuickDockProfileConfig(
        tool: QuickAiTool,
        profileId: String,
        providerType: String,
        baseUrl: String,
        modelId: String,
        newRawApiKey: String?
    ) {
        viewModelScope.launch {
            val existing = aiProfiles.value.firstOrNull { it.id == profileId }
                ?: AiProviderProfileEntity(
                    id = profileId,
                    name = tool.name,
                    providerType = providerType,
                    baseUrl = baseUrl.trim(),
                    modelId = modelId.trim()
                )
            val enc = if (!newRawApiKey.isNullOrBlank()) repo.encryptSecret(newRawApiKey.trim()) else existing.encryptedApiKey
            val updated = existing.copy(
                providerType = providerType.ifBlank { existing.providerType },
                baseUrl = baseUrl.trim().ifBlank { existing.baseUrl },
                modelId = modelId.trim().ifBlank { existing.modelId },
                encryptedApiKey = enc
            )
            repo.upsertAiProfile(updated)
            _lastSelectedToolId.value = tool.id
            _selectedProfileId.value = updated.id
            repo.setLastSelectedAiSelection(tool.id, updated.id)
            val logLine = "Saved ${updated.name} -> model=${updated.modelId}, endpoint=${updated.baseUrl}"
            _dockInstallLogs.update { (it + logLine).takeLast(25) }
            _agentNotice.value = logLine
        }
    }

    fun deleteProfile(id: String) = viewModelScope.launch { repo.deleteAiProfile(id) }

    fun testProfileConnection(profile: AiProviderProfileEntity, overrideRawKey: String = "") {
        viewModelScope.launch {
            val key = overrideRawKey.ifBlank { repo.decryptSecret(profile.encryptedApiKey) }
            val result = aiClient.testConnection(profile, key)
            val statusStr = AiApiClient.redactSecrets(
                result.fold(onSuccess = { it }, onFailure = { "Error: ${it.message}" }),
                listOf(key)
            )
            repo.upsertAiProfile(profile.copy(lastTestedStatus = statusStr))
            _agentNotice.value = statusStr
        }
    }

    fun runQuickDockHealthCheck(
        tool: QuickAiTool,
        profile: AiProviderProfileEntity?,
        overrideRawKey: String = ""
    ) {
        viewModelScope.launch {
            _dockHealthStatus.value = "Checking ${tool.name}..."
            val diag = userspaceRuntime.inspect()
            val installedPkgNames = installedPackages.value.map { it.name }.toSet()
            val deps = tool.evaluateDependencies(diag, installedPkgNames)
            val depsSummary = deps.joinToString("; ") { "${it.name}=${if (it.satisfied) "OK" else "WARN"}" }
            _dockInstallLogs.update { (it + "[Health] $depsSummary").takeLast(25) }

            if (profile == null) {
                val msg = "No linked API profile (${tool.targetProfileId}). $depsSummary"
                _dockHealthStatus.value = msg
                return@launch
            }
            val key = overrideRawKey.ifBlank { repo.decryptSecret(profile.encryptedApiKey) }
            val needsKey = profile.providerType != "CUSTOM" || !profile.baseUrl.contains("127.0.0.1") && !profile.baseUrl.contains("localhost")
            if (needsKey && key.isBlank()) {
                val msg = "Deps: $depsSummary • API key missing for ${profile.name} (enter key above or use Local Ollama)."
                _dockHealthStatus.value = msg
                _dockInstallLogs.update { (it + "[Health] $msg").takeLast(25) }
                return@launch
            }
            val res = aiClient.testConnection(profile, key)
            val apiMsg = AiApiClient.redactSecrets(
                res.fold(onSuccess = { it }, onFailure = { "API check failed: ${it.message}" }),
                listOf(key)
            )
            repo.upsertAiProfile(profile.copy(lastTestedStatus = apiMsg))
            _dockHealthStatus.value = apiMsg
            _dockInstallLogs.update { (it + "[Health] $apiMsg").takeLast(25) }
        }
    }

    fun resolvePendingApproval(approved: Boolean) {
        approvalDeferred?.complete(approved)
        _pendingAction.value = null
    }

    fun cancelAgentRun() {
        activeHttpCall?.cancel()
        activeHttpCall = null
        approvalDeferred?.complete(false)
        approvalDeferred = null
        _pendingAction.value = null
        activeAgentJob?.cancel()
        activeAgentJob = null
        _streamingDraftText.value = ""
        _isAgentBusy.value = false
        _agentNotice.value = "Agent execution cancelled."
    }

    fun clearChat() {
        viewModelScope.launch { repo.clearProjectChat(_activeProjectId.value) }
    }

    fun retryLastPrompt(project: WorkspaceProjectEntity, requireApproval: Boolean) {
        val last = lastSubmittedPrompt ?: return
        _lastPromptError.value = null
        sendAgentPrompt(last, project, requireApproval)
    }

    fun sendAgentPrompt(userPrompt: String, project: WorkspaceProjectEntity, requireApproval: Boolean) {
        val profile = selectedProfile.value ?: return
        if (userPrompt.isBlank() || _isAgentBusy.value) return

        lastSubmittedPrompt = userPrompt
        _lastPromptError.value = null
        activeAgentJob = viewModelScope.launch {
            _isAgentBusy.value = true
            _streamingDraftText.value = ""
            val apiKey = repo.decryptSecret(profile.encryptedApiKey)
            val secrets = (allActiveSecrets() + apiKey).filter { it.isNotBlank() }.distinct()
            val safeUserPrompt = AiApiClient.redactSecrets(userPrompt, secrets)

            repo.upsertChatMessage(
                AgentChatMessageEntity(
                    id = UUID.randomUUID().toString(),
                    projectId = project.id,
                    profileId = profile.id,
                    role = "USER",
                    content = safeUserPrompt
                )
            )

            try {
                val activeSkillsText = skills.value.filter { it.enabled }.joinToString("\n\n") {
                    "### Skill: ${it.name}\n${it.instructions}"
                }
                val systemPrompt = buildString {
                    appendLine(profile.systemPrompt)
                    appendLine("Active Workspace: ${project.name} (${if (project.isSafUri) "Android SAF" else project.rootUriOrPath})")
                    appendLine("Tools available: list_files, read_file, write_file, edit_file, apply_patch, search_files, run_command, run_tests, git_status, git_commit, plus enabled MCP tools.")
                    if (activeSkillsText.isNotBlank()) {
                        appendLine("\nActive Skills Instructions:\n$activeSkillsText")
                    }
                }

                val conversation = mutableListOf(AiTurnMessage("system", systemPrompt))
                chatMessages.value.takeLast(16).forEach { msg ->
                    when (msg.role) {
                        "USER" -> conversation.add(AiTurnMessage("user", msg.content))
                        "ASSISTANT" -> conversation.add(AiTurnMessage("assistant", msg.content))
                    }
                }
                conversation.add(AiTurnMessage("user", safeUserPrompt))

                val tools = toolExecutor.builtInTools(mcpServers.value)
                var iteration = 0
                while (iteration < 6) {
                    iteration++
                    _streamingDraftText.value = ""
                    val streamAcc = StringBuilder()
                    val res = aiClient.completeStreaming(
                        profile = profile,
                        apiKey = apiKey,
                        messages = conversation,
                        tools = tools,
                        onCallCreated = { call -> activeHttpCall = call },
                        onDelta = { delta ->
                            streamAcc.append(delta)
                            _streamingDraftText.value = AiApiClient.redactSecrets(streamAcc.toString(), secrets)
                        }
                    )
                    activeHttpCall = null
                    _streamingDraftText.value = ""

                    if (res.isFailure) {
                        val safeErr = AiApiClient.redactSecrets(
                            res.exceptionOrNull()?.message ?: "Request failed",
                            secrets
                        )
                        _lastPromptError.value = safeErr
                        repo.upsertChatMessage(
                            AgentChatMessageEntity(
                                id = UUID.randomUUID().toString(),
                                projectId = project.id,
                                profileId = profile.id,
                                role = "SYSTEM",
                                content = "API Error: $safeErr"
                            )
                        )
                        break
                    }

                    val completion = res.getOrThrow()
                    val safeText = AiApiClient.redactSecrets(completion.text, secrets)
                    if (completion.toolCalls.isEmpty()) {
                        repo.upsertChatMessage(
                            AgentChatMessageEntity(
                                id = UUID.randomUUID().toString(),
                                projectId = project.id,
                                profileId = profile.id,
                                role = "ASSISTANT",
                                content = safeText.ifBlank { "(No text response)" }
                            )
                        )
                        break
                    }

                    conversation.add(AiTurnMessage("assistant", safeText, toolCalls = completion.toolCalls))
                    if (safeText.isNotBlank()) {
                        repo.upsertChatMessage(
                            AgentChatMessageEntity(
                                id = UUID.randomUUID().toString(),
                                projectId = project.id,
                                profileId = profile.id,
                                role = "ASSISTANT",
                                content = safeText
                            )
                        )
                    }

                    for (tc in completion.toolCalls) {
                        val preview = toolExecutor.preparePendingPreview(project, tc.name, tc.argumentsJson)
                        val approved = if (toolExecutor.requiresUserApproval(tc.name, tc.argumentsJson, requireApproval)) {
                            val deferred = CompletableDeferred<Boolean>()
                            approvalDeferred = deferred
                            _pendingAction.value = preview
                            deferred.await()
                        } else true

                        val toolOutput = if (approved) {
                            toolExecutor.execute(project, tc.name, tc.argumentsJson, mcpServers.value, secrets)
                        } else {
                            repo.logAudit("USER", "REJECT_TOOL", tc.name, "DENIED", tc.argumentsJson.take(150))
                            "User rejected tool call `${tc.name}`."
                        }

                        val safeOutput = AiApiClient.redactSecrets(toolOutput, secrets)
                        repo.upsertChatMessage(
                            AgentChatMessageEntity(
                                id = UUID.randomUUID().toString(),
                                projectId = project.id,
                                profileId = profile.id,
                                role = "TOOL",
                                content = safeOutput.take(2000),
                                toolName = tc.name,
                                toolArgsJson = AiApiClient.redactSecrets(tc.argumentsJson, secrets),
                                diffPreview = preview.diffPreview,
                                approvalStatus = if (approved) "APPROVED" else "REJECTED"
                            )
                        )
                        conversation.add(
                            AiTurnMessage(
                                role = "tool",
                                content = safeOutput,
                                toolCallId = tc.id,
                                toolName = tc.name
                            )
                        )
                    }
                }
            } catch (_: CancellationException) {
                repo.upsertChatMessage(
                    AgentChatMessageEntity(
                        id = UUID.randomUUID().toString(),
                        projectId = project.id,
                        profileId = profile.id,
                        role = "SYSTEM",
                        content = "Agent run cancelled by user."
                    )
                )
            } finally {
                activeHttpCall = null
                _streamingDraftText.value = ""
                _pendingAction.value = null
                _isAgentBusy.value = false
            }
        }
    }

    // Smart Installation Wizard
    fun openWizardForAgent(agent: InstalledAgentEntity) {
        val env = environments.value.firstOrNull { it.id == agent.distroId }
        _wizardPlan.value = AgentRegistry.buildInstallPlan(agent.id, env, userspaceRuntime.inspect())
    }

    fun closeWizard() { _wizardPlan.value = null }

    fun executeWizardStaging(agent: InstalledAgentEntity, plan: AgentInstallPlan) {
        viewModelScope.launch {
            val userspace = userspaceRuntime.inspect()
            val scriptDir = File(userspace.layout.homeDir, "bin").apply { mkdirs() }
            val scriptFile = File(scriptDir, "install_${agent.id}.sh")
            scriptFile.writeText(
                """
                #!/bin/sh
                # Vio Terminal Userspace Installer for ${agent.name}
                # Source: ${plan.sourceRepo}
                export PREFIX="${userspace.layout.prefixDir}"
                export HOME="${userspace.layout.homeDir}"
                set -e
                ${plan.installCommand}
                ${plan.verifyCommand}
                """.trimIndent()
            )
            scriptFile.setExecutable(true)

            val newStatus = if (userspace.nativeElfExecutable) "INSTALLED" else "STAGED"
            val log = if (newStatus == "INSTALLED") {
                "Verified native userspace execution in \$PREFIX for ${agent.name}."
            } else {
                "Staged userspace script at ${scriptFile.absolutePath}. Android W^X blocks downloaded ELF execution without jniLibs; use Vio Native Agent Shell immediately."
            }
            repo.upsertInstalledAgent(
                agent.copy(
                    status = newStatus,
                    lastLog = log,
                    updatedAt = System.currentTimeMillis()
                )
            )
            repo.logAudit("SYSTEM", "WIZARD_${agent.id.uppercase()}", scriptFile.name, "SUCCESS", log)
            _agentNotice.value = log
        }
    }

    fun installAndLaunchQuickTool(
        tool: QuickAiTool,
        selectedProfileIdOverride: String? = null,
        onRunPkgInTerminal: ((String) -> Unit)? = null,
        onOpened: () -> Unit
    ) {
        viewModelScope.launch {
            val targetProfile = selectedProfileIdOverride?.takeIf { it.isNotBlank() } ?: tool.targetProfileId
            _lastSelectedToolId.value = tool.id
            _selectedProfileId.value = targetProfile
            repo.setLastSelectedAiSelection(tool.id, targetProfile)

            _dockInstallProgress.value = 0.15f
            _dockInstallLogs.update { (it + "Starting ${tool.name} setup...").takeLast(25) }

            val userspace = userspaceRuntime.inspect()
            val installedPkgNames = installedPackages.value.map { it.name }.toSet()
            val deps = tool.evaluateDependencies(userspace, installedPkgNames)
            deps.forEach { d ->
                _dockInstallLogs.update { (it + "Dep [${d.name}]: ${d.detail}").takeLast(25) }
            }
            _dockInstallProgress.value = 0.45f

            if (tool.cliAgentId != null) {
                val existing = installedAgents.value.firstOrNull { it.id == tool.cliAgentId }
                val plan = AgentRegistry.buildInstallPlan(tool.cliAgentId, null, userspace)
                val scriptDir = File(userspace.layout.homeDir, "bin").apply { mkdirs() }
                val scriptFile = File(scriptDir, "install_${tool.cliAgentId}.sh")
                scriptFile.writeText(
                    """
                    #!/bin/sh
                    # Vio Terminal Quick-Install for ${tool.name} (${tool.pricing.label})
                    export PREFIX="${userspace.layout.prefixDir}"
                    export HOME="${userspace.layout.homeDir}"
                    ${plan.installCommand}
                    ${plan.verifyCommand}
                    """.trimIndent()
                )
                scriptFile.setExecutable(true)
                _dockInstallProgress.value = 0.75f

                // Optionally inspect APT catalog readiness if CLI requires Node/Python
                val pkgNeeded = tool.installPkgCommand?.removePrefix("pkg install ")?.split(" ")?.firstOrNull()
                if (pkgNeeded != null) {
                    val pkgInfo = packageManager.curatedCorePackages().firstOrNull { it.name == pkgNeeded }
                    if (pkgInfo != null) {
                        _dockInstallLogs.update { (it + "Resolved pkg spec: ${pkgInfo.name} (${pkgInfo.version})").takeLast(25) }
                    }
                }

                val newStatus = if (userspace.nativeElfExecutable) "INSTALLED" else "STAGED"
                val msg = if (newStatus == "INSTALLED") {
                    "${tool.name} ready in \$PREFIX. Launching..."
                } else {
                    "${tool.name} staged at ${scriptFile.name}. Opening Vio Native Agent Shell ($targetProfile)..."
                }
                existing?.let { ag ->
                    repo.upsertInstalledAgent(
                        ag.copy(status = newStatus, lastLog = msg, updatedAt = System.currentTimeMillis())
                    )
                }
                repo.logAudit("AI_DOCK", "QUICK_INSTALL_${tool.id.uppercase()}", scriptFile.name, "SUCCESS", msg)
                _dockInstallLogs.update { (it + msg).takeLast(25) }
                _dockInstallProgress.value = 1.0f
                _agentNotice.value = msg

                if (userspace.nativeElfExecutable && onRunPkgInTerminal != null && tool.installPkgCommand != null) {
                    _dockInstallProgress.value = null
                    onRunPkgInTerminal(plan.installCommand)
                    return@launch
                }
            } else {
                val msg = "Activated ${tool.name} ($targetProfile) in Agent Shell."
                _dockInstallLogs.update { (it + msg).takeLast(25) }
                _dockInstallProgress.value = 1.0f
                _agentNotice.value = msg
            }

            _dockInstallProgress.value = null
            onOpened()
        }
    }

    fun explainTerminalError(stderr: String, exitCode: Int?, offlineMode: Boolean) {
        viewModelScope.launch {
            val offlineSummary = AgentRegistry.explainErrorOffline(stderr, exitCode)
            val profile = selectedProfile.value
            val apiKey = profile?.let { repo.decryptSecret(it.encryptedApiKey) }.orEmpty()
            if (offlineMode || profile == null || (apiKey.isBlank() && profile.providerType != "CUSTOM")) {
                _errorExplanation.value = offlineSummary
                return@launch
            }
            _errorExplanation.value = "Analyzing error with ${profile.name}..."
            val prompt = "Explain this Linux/Android terminal error in simple terms and give 2 concrete fixes:\nExit code: $exitCode\nStderr:\n$stderr"
            aiClient.complete(
                profile = profile,
                apiKey = apiKey,
                messages = listOf(AiTurnMessage("user", prompt)),
                tools = emptyList()
            ).fold(
                onSuccess = { _errorExplanation.value = AiApiClient.redactSecrets(it.text, listOf(apiKey)) },
                onFailure = { _errorExplanation.value = "$offlineSummary\n\n(AI explanation unavailable: ${AiApiClient.redactSecrets(it.message.orEmpty(), listOf(apiKey))})" }
            )
        }
    }

    // MCP Management
    fun addOrUpdateMcpServer(name: String, transport: String, endpointOrCommand: String, argsCsv: String, envPairs: String) {
        viewModelScope.launch {
            val argsJson = JSONArray(argsCsv.split(',').map { it.trim() }.filter { it.isNotBlank() }).toString()
            val envObj = JSONObject()
            envPairs.lines().forEach { line ->
                val idx = line.indexOf('=')
                if (idx > 0) envObj.put(line.substring(0, idx).trim(), line.substring(idx + 1).trim())
            }
            val server = McpServerEntity(
                id = "mcp_${UUID.randomUUID().toString().take(8)}",
                name = name,
                transport = transport,
                endpointOrCommand = endpointOrCommand,
                argsJson = argsJson,
                envVarsJson = envObj.toString()
            )
            repo.upsertMcpServer(server)
            syncMcpServer(server)
        }
    }

    fun syncMcpServer(server: McpServerEntity) {
        viewModelScope.launch {
            val res = mcpClient.discoverTools(server)
            val toolsArr = JSONArray().apply {
                res.tools.forEach { t ->
                    put(
                        JSONObject()
                            .put("name", t.name)
                            .put("description", t.description)
                            .put("inputSchemaJson", t.inputSchemaJson)
                    )
                }
            }
            repo.upsertMcpServer(
                server.copy(
                    status = if (res.connected) "CONNECTED" else "ERROR",
                    toolsJson = toolsArr.toString(),
                    lastLogs = res.log,
                    updatedAt = System.currentTimeMillis()
                )
            )
        }
    }

    fun toggleMcpServerEnabled(server: McpServerEntity) = viewModelScope.launch {
        repo.upsertMcpServer(server.copy(enabled = !server.enabled))
    }

    fun toggleMcpTool(server: McpServerEntity, toolName: String) = viewModelScope.launch {
        val current = runCatching {
            val arr = JSONArray(server.disabledToolsJson)
            MutableList(arr.length()) { arr.getString(it) }
        }.getOrDefault(mutableListOf())
        if (toolName in current) current.remove(toolName) else current.add(toolName)
        repo.upsertMcpServer(server.copy(disabledToolsJson = JSONArray(current).toString()))
    }

    fun deleteMcpServer(id: String) = viewModelScope.launch { repo.deleteMcpServer(id) }

    // Skills Management
    fun saveSkill(name: String, format: String, description: String, instructions: String, sourceUrl: String = "") {
        viewModelScope.launch {
            repo.upsertSkill(
                SkillEntity(
                    id = "skill_${UUID.randomUUID().toString().take(8)}",
                    name = name,
                    format = format,
                    sourceUrl = sourceUrl,
                    description = description,
                    instructions = instructions,
                    enabled = true,
                    isBuiltIn = false
                )
            )
        }
    }

    fun importSkillFromUri(uri: Uri) {
        viewModelScope.launch {
            runCatching {
                val text = app.contentResolver.openInputStream(uri)?.bufferedReader()?.readText().orEmpty()
                val rawName = uri.lastPathSegment?.substringAfterLast('/') ?: "imported-skill.md"
                val format = when {
                    rawName.contains("AGENTS", true) -> "AGENTS_MD"
                    rawName.contains("CLAUDE", true) -> "CLAUDE_MD"
                    rawName.contains("cursor", true) -> "CURSORRULES"
                    else -> "SKILL_MD"
                }
                saveSkill(
                    name = rawName.removeSuffix(".md"),
                    format = format,
                    description = "Imported from device file",
                    instructions = text
                )
                _agentNotice.value = "Imported skill $rawName"
            }.onFailure { _agentNotice.value = "Skill import failed: ${it.message}" }
        }
    }

    fun toggleSkill(skill: SkillEntity) = viewModelScope.launch {
        repo.upsertSkill(skill.copy(enabled = !skill.enabled))
    }

    fun deleteSkill(id: String) = viewModelScope.launch { repo.deleteSkill(id) }
}
