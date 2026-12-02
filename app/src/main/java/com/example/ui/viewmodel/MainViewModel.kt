package com.example.ui.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.VioTerminalApp
import com.example.core.datastore.AppSettings
import com.example.core.datastore.BackgroundConfig
import com.example.core.datastore.ThemeMode
import com.example.data.local.*
import com.example.domain.files.ProjectAnalysisSummary
import com.example.domain.linux.RuntimeDiagnostics
import com.example.domain.userspace.UserspaceDiagnostics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as VioTerminalApp
    private val repo = app.container.repository
    val userspaceRuntime = app.container.userspaceRuntime
    val prootRuntime = app.container.prootRuntime
    val terminalManager = app.container.terminalManager
    val storageBridge = app.container.storageBridge

    val settings: StateFlow<AppSettings> = repo.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppSettings())

    val environments: StateFlow<List<LinuxEnvironmentEntity>> = repo.environments
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val workspaces: StateFlow<List<WorkspaceProjectEntity>> = repo.workspaces
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val installedAgents: StateFlow<List<InstalledAgentEntity>> = repo.installedAgents
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val terminalSessions: StateFlow<List<TerminalSessionEntity>> = repo.terminalSessions
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val snippets: StateFlow<List<SnippetEntity>> = repo.snippets
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val tutorialProgress: StateFlow<List<TutorialProgressEntity>> = repo.tutorialProgress
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val auditLogs: StateFlow<List<AuditLogEntity>> = repo.auditLogs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val installedPackages: StateFlow<List<InstalledPackageEntity>> = repo.installedPackages
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _diagnostics = MutableStateFlow(prootRuntime.inspectRuntime())
    val diagnostics: StateFlow<RuntimeDiagnostics> = _diagnostics.asStateFlow()

    private val _userspaceDiagnostics = MutableStateFlow(userspaceRuntime.inspect())
    val userspaceDiagnostics: StateFlow<UserspaceDiagnostics> = _userspaceDiagnostics.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private val _projectAnalysis = MutableStateFlow<ProjectAnalysisSummary?>(null)
    val projectAnalysis: StateFlow<ProjectAnalysisSummary?> = _projectAnalysis.asStateFlow()

    private val _enabledPlugins = MutableStateFlow(
        setOf("analyzer", "error_explainer", "snippets", "command_library", "resource_monitor", "task_manager")
    )
    val enabledPlugins: StateFlow<Set<String>> = _enabledPlugins.asStateFlow()

    fun refreshDiagnostics() {
        _diagnostics.value = prootRuntime.inspectRuntime()
        _userspaceDiagnostics.value = userspaceRuntime.inspect()
    }

    fun clearStatusMessage() {
        _statusMessage.value = null
    }

    fun setThemeMode(mode: ThemeMode) = viewModelScope.launch { repo.setThemeMode(mode) }

    fun updateBackground(isDark: Boolean, config: BackgroundConfig) = viewModelScope.launch {
        repo.updateBackground(isDark, config)
    }

    fun setTerminalFontSize(size: Float) = viewModelScope.launch { repo.setTerminalFontSize(size) }
    fun setEditorFontSize(size: Float) = viewModelScope.launch { repo.setEditorFontSize(size) }
    fun setEditorAutoSave(enabled: Boolean) = viewModelScope.launch { repo.setEditorAutoSave(enabled) }
    fun setOfflineMode(enabled: Boolean) = viewModelScope.launch { repo.setOfflineMode(enabled) }
    fun setRequireToolApproval(enabled: Boolean) = viewModelScope.launch { repo.setRequireToolApproval(enabled) }
    fun setActiveDistro(id: String) = viewModelScope.launch { repo.setActiveDistroId(id) }

    fun togglePlugin(id: String) {
        _enabledPlugins.update { if (id in it) it - id else it + id }
    }

    fun saveSnippet(title: String, category: String, language: String, code: String, description: String) {
        viewModelScope.launch {
            repo.upsertSnippet(
                SnippetEntity(
                    id = "snip_${UUID.randomUUID().toString().take(8)}",
                    title = title,
                    category = category,
                    language = language,
                    code = code,
                    description = description
                )
            )
        }
    }

    fun deleteSnippet(id: String) = viewModelScope.launch { repo.deleteSnippet(id) }

    fun markTutorialLesson(lessonId: String, completed: Boolean, favorite: Boolean, output: String = "") {
        viewModelScope.launch {
            repo.upsertTutorialProgress(
                TutorialProgressEntity(
                    lessonId = lessonId,
                    completed = completed,
                    isFavorite = favorite,
                    lastAttemptOutput = output,
                    completedAt = if (completed) System.currentTimeMillis() else 0L
                )
            )
        }
    }

    fun runProjectAnalysis(project: WorkspaceProjectEntity) {
        viewModelScope.launch {
            _projectAnalysis.value = storageBridge.analyzeProject(project.rootUriOrPath, project.isSafUri)
        }
    }

    fun launchCommandInNewTerminal(command: String) {
        val envId = settings.value.activeDistroId
        val activeEnv = environments.value.firstOrNull { it.id == envId }
        val tabId = terminalManager.createSession(
            environmentId = envId,
            envVarsJson = activeEnv?.envVarsJson ?: "{}",
            pathOverride = activeEnv?.pathOverride ?: ""
        )
        if (command.isNotBlank()) {
            terminalManager.sendCommand(tabId, command)
        }
    }

    fun saveSessionSnapshot(tabId: String) {
        val tab = terminalManager.tabs.value.firstOrNull { it.id == tabId } ?: return
        viewModelScope.launch {
            repo.upsertTerminalSession(
                TerminalSessionEntity(
                    id = tab.id,
                    title = tab.title,
                    distroId = tab.environmentId,
                    workingDir = tab.workingDir,
                    transcript = tab.output.takeLast(12_000),
                    commandHistoryJson = JSONArray(tab.history).toString()
                )
            )
            _statusMessage.value = "Session ${tab.title} saved to history"
        }
    }

    fun exportConfigBundle(destUri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val skillsList = repo.skills.first()
                val snippetsList = repo.snippets.first()
                val mcpList = repo.mcpServers.first()
                val root = JSONObject().apply {
                    put("app", "Vio Terminal")
                    put("exportedAt", System.currentTimeMillis())
                    put("themeMode", settings.value.themeMode.name)
                    put("activeDistroId", settings.value.activeDistroId)
                    put("skills", JSONArray().apply {
                        skillsList.forEach { s ->
                            put(JSONObject().put("id", s.id).put("name", s.name).put("format", s.format).put("description", s.description).put("instructions", s.instructions).put("enabled", s.enabled))
                        }
                    })
                    put("snippets", JSONArray().apply {
                        snippetsList.forEach { s ->
                            put(JSONObject().put("id", s.id).put("title", s.title).put("category", s.category).put("language", s.language).put("code", s.code).put("description", s.description))
                        }
                    })
                    put("mcpServers", JSONArray().apply {
                        mcpList.forEach { m ->
                            put(JSONObject().put("id", m.id).put("name", m.name).put("transport", m.transport).put("endpointOrCommand", m.endpointOrCommand))
                        }
                    })
                }
                app.contentResolver.openOutputStream(destUri)?.use { out ->
                    out.write(root.toString(2).toByteArray(Charsets.UTF_8))
                }
                repo.logAudit("USER", "EXPORT_CONFIG", destUri.toString(), "SUCCESS", "Exported skills, snippets, and MCP metadata (secrets excluded)")
                _statusMessage.value = "Configuration exported (API secrets excluded for safety)."
            }.onFailure {
                _statusMessage.value = "Export failed: ${it.message}"
            }
        }
    }

    fun importConfigBundle(sourceUri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val text = app.contentResolver.openInputStream(sourceUri)?.bufferedReader()?.readText().orEmpty()
                val root = JSONObject(text)
                val skillsArr = root.optJSONArray("skills") ?: JSONArray()
                for (i in 0 until skillsArr.length()) {
                    val o = skillsArr.getJSONObject(i)
                    repo.upsertSkill(
                        SkillEntity(
                            id = o.optString("id", UUID.randomUUID().toString()),
                            name = o.getString("name"),
                            format = o.optString("format", "SKILL_MD"),
                            description = o.optString("description"),
                            instructions = o.getString("instructions"),
                            enabled = o.optBoolean("enabled", true),
                            isBuiltIn = false
                        )
                    )
                }
                val snipArr = root.optJSONArray("snippets") ?: JSONArray()
                for (i in 0 until snipArr.length()) {
                    val o = snipArr.getJSONObject(i)
                    repo.upsertSnippet(
                        SnippetEntity(
                            id = o.optString("id", UUID.randomUUID().toString()),
                            title = o.getString("title"),
                            category = o.optString("category", "General"),
                            language = o.optString("language", "bash"),
                            code = o.getString("code"),
                            description = o.optString("description")
                        )
                    )
                }
                repo.logAudit("USER", "IMPORT_CONFIG", sourceUri.toString(), "SUCCESS", "Imported skills & snippets")
                _statusMessage.value = "Configuration bundle imported."
            }.onFailure {
                _statusMessage.value = "Import failed: ${it.message}"
            }
        }
    }

    fun clearAuditLogs() = viewModelScope.launch { repo.clearAuditLogs() }
}
