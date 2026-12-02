package com.example.ui.viewmodel

import android.app.Application
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.VioTerminalApp
import com.example.data.local.WorkspaceProjectEntity
import com.example.domain.files.FileSortMode
import com.example.domain.files.WorkspaceEntry
import com.example.domain.git.GitHubRepoSummary
import com.example.domain.git.GitRepoState
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

data class EditorTabState(
    val relativePath: String,
    val fileName: String,
    val content: String,
    val originalContent: String,
    val isTruncated: Boolean = false,
    val undoStack: List<String> = emptyList(),
    val redoStack: List<String> = emptyList()
) {
    val isDirty: Boolean get() = content != originalContent
}

class WorkspaceViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as VioTerminalApp
    private val repo = app.container.repository
    val storageBridge = app.container.storageBridge
    val gitManager = app.container.gitManager
    private val gitHubApi = app.container.gitHubApiClient

    val workspaces: StateFlow<List<WorkspaceProjectEntity>> = repo.workspaces
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _activeProjectId = MutableStateFlow("vio-starter")
    val activeProject: StateFlow<WorkspaceProjectEntity?> = combine(workspaces, _activeProjectId) { list, id ->
        list.firstOrNull { it.id == id } ?: list.firstOrNull()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private val _currentSubPath = MutableStateFlow("")
    val currentSubPath: StateFlow<String> = _currentSubPath.asStateFlow()

    private val _sortMode = MutableStateFlow(FileSortMode.TYPE)
    val sortMode: StateFlow<FileSortMode> = _sortMode.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _entries = MutableStateFlow<List<WorkspaceEntry>>(emptyList())
    val entries: StateFlow<List<WorkspaceEntry>> = _entries.asStateFlow()

    private val _openTabs = MutableStateFlow<List<EditorTabState>>(emptyList())
    val openTabs: StateFlow<List<EditorTabState>> = _openTabs.asStateFlow()

    private val _activeTabPath = MutableStateFlow<String?>(null)
    val activeTabPath: StateFlow<String?> = _activeTabPath.asStateFlow()

    private val _gitState = MutableStateFlow(GitRepoState(isRepo = false))
    val gitState: StateFlow<GitRepoState> = _gitState.asStateFlow()

    private val _gitHubRepos = MutableStateFlow<List<GitHubRepoSummary>>(emptyList())
    val gitHubRepos: StateFlow<List<GitHubRepoSummary>> = _gitHubRepos.asStateFlow()

    private val _feedback = MutableStateFlow<String?>(null)
    val feedback: StateFlow<String?> = _feedback.asStateFlow()

    init {
        viewModelScope.launch {
            activeProject.filterNotNull().collectLatest { proj ->
                refreshEntries(proj)
                refreshGit(proj)
            }
        }
    }

    fun clearFeedback() { _feedback.value = null }

    fun selectProject(projectId: String) {
        _activeProjectId.value = projectId
        _currentSubPath.value = ""
        _searchQuery.value = ""
    }

    fun addSafWorkspace(treeUri: Uri) {
        viewModelScope.launch {
            val doc = DocumentFile.fromTreeUri(app, treeUri)
            val name = doc?.name ?: "SAF Folder"
            val id = "saf_${UUID.randomUUID().toString().take(8)}"
            val entity = WorkspaceProjectEntity(
                id = id,
                name = name,
                rootUriOrPath = treeUri.toString(),
                isSafUri = true
            )
            repo.upsertWorkspace(entity)
            _activeProjectId.value = id
            _currentSubPath.value = ""
            repo.logAudit("USER", "MOUNT_SAF", name, "ALLOWED", treeUri.toString())
            _feedback.value = "Linked device folder: $name"
        }
    }

    fun createLocalProject(name: String) {
        if (name.isBlank()) return
        viewModelScope.launch {
            val clean = name.trim().replace(Regex("[^A-Za-z0-9._-]"), "_")
            val dir = File(app.filesDir, "workspaces/$clean").apply { mkdirs() }
            File(dir, "README.md").writeText("# $clean\n")
            val id = "proj_${UUID.randomUUID().toString().take(8)}"
            repo.upsertWorkspace(
                WorkspaceProjectEntity(id = id, name = clean, rootUriOrPath = dir.absolutePath, isSafUri = false)
            )
            _activeProjectId.value = id
            _currentSubPath.value = ""
            _feedback.value = "Created workspace $clean"
        }
    }

    fun refreshCurrentDirectory() {
        activeProject.value?.let { proj ->
            viewModelScope.launch { refreshEntries(proj) }
        }
    }

    private suspend fun refreshEntries(proj: WorkspaceProjectEntity) {
        val q = _searchQuery.value
        _entries.value = if (q.isNotBlank()) {
            storageBridge.searchFiles(proj.rootUriOrPath, proj.isSafUri, q)
        } else {
            storageBridge.listRootEntries(proj.rootUriOrPath, proj.isSafUri, _currentSubPath.value, _sortMode.value)
        }
    }

    fun navigateInto(subPath: String) {
        _currentSubPath.value = subPath
        refreshCurrentDirectory()
    }

    fun navigateUp() {
        val curr = _currentSubPath.value
        if (curr.isBlank()) return
        _currentSubPath.value = if (curr.contains('/')) curr.substringBeforeLast('/') else ""
        refreshCurrentDirectory()
    }

    fun setSortMode(mode: FileSortMode) {
        _sortMode.value = mode
        refreshCurrentDirectory()
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
        refreshCurrentDirectory()
    }

    fun openFile(entry: WorkspaceEntry) {
        if (entry.isDirectory) {
            navigateInto(entry.relativePath)
            return
        }
        val existing = _openTabs.value.firstOrNull { it.relativePath == entry.relativePath }
        if (existing != null) {
            _activeTabPath.value = existing.relativePath
            return
        }
        val proj = activeProject.value ?: return
        viewModelScope.launch {
            storageBridge.readTextFile(proj.rootUriOrPath, proj.isSafUri, entry.relativePath).fold(
                onSuccess = { res ->
                    val tab = EditorTabState(
                        relativePath = entry.relativePath,
                        fileName = entry.name,
                        content = res.content,
                        originalContent = res.content,
                        isTruncated = res.isTruncated
                    )
                    _openTabs.update { it + tab }
                    _activeTabPath.value = tab.relativePath
                },
                onFailure = { _feedback.value = "Open failed: ${it.message}" }
            )
        }
    }

    fun selectTab(path: String) { _activeTabPath.value = path }

    fun closeTab(path: String) {
        _openTabs.update { it.filterNot { t -> t.relativePath == path } }
        if (_activeTabPath.value == path) {
            _activeTabPath.value = _openTabs.value.lastOrNull()?.relativePath
        }
    }

    fun updateActiveTabContent(newText: String, autoSave: Boolean) {
        val path = _activeTabPath.value ?: return
        _openTabs.update { list ->
            list.map { tab ->
                if (tab.relativePath == path && tab.content != newText) {
                    tab.copy(
                        undoStack = (tab.undoStack + tab.content).takeLast(40),
                        redoStack = emptyList(),
                        content = newText
                    )
                } else tab
            }
        }
        if (autoSave) saveTab(path, silent = true)
    }

    fun undoActiveTab() {
        val path = _activeTabPath.value ?: return
        _openTabs.update { list ->
            list.map { tab ->
                if (tab.relativePath == path && tab.undoStack.isNotEmpty()) {
                    val prev = tab.undoStack.last()
                    tab.copy(
                        content = prev,
                        undoStack = tab.undoStack.dropLast(1),
                        redoStack = (tab.redoStack + tab.content).takeLast(40)
                    )
                } else tab
            }
        }
    }

    fun redoActiveTab() {
        val path = _activeTabPath.value ?: return
        _openTabs.update { list ->
            list.map { tab ->
                if (tab.relativePath == path && tab.redoStack.isNotEmpty()) {
                    val next = tab.redoStack.last()
                    tab.copy(
                        content = next,
                        redoStack = tab.redoStack.dropLast(1),
                        undoStack = (tab.undoStack + tab.content).takeLast(40)
                    )
                } else tab
            }
        }
    }

    fun replaceInActiveTab(find: String, replace: String, replaceAll: Boolean) {
        if (find.isEmpty()) return
        val path = _activeTabPath.value ?: return
        val tab = _openTabs.value.firstOrNull { it.relativePath == path } ?: return
        val updated = if (replaceAll) tab.content.replace(find, replace) else tab.content.replaceFirst(find, replace)
        updateActiveTabContent(updated, autoSave = false)
    }

    fun saveTab(path: String, silent: Boolean = false) {
        val proj = activeProject.value ?: return
        val tab = _openTabs.value.firstOrNull { it.relativePath == path } ?: return
        viewModelScope.launch {
            storageBridge.writeTextFile(proj.rootUriOrPath, proj.isSafUri, tab.relativePath, tab.content).fold(
                onSuccess = {
                    _openTabs.update { list ->
                        list.map { if (it.relativePath == path) it.copy(originalContent = tab.content) else it }
                    }
                    if (!silent) {
                        repo.logAudit("USER", "SAVE_FILE", tab.relativePath, "SUCCESS", "${tab.content.length} chars")
                        _feedback.value = "Saved ${tab.fileName}"
                    }
                    refreshGit(proj)
                },
                onFailure = { if (!silent) _feedback.value = "Save failed: ${it.message}" }
            )
        }
    }

    fun createNewEntry(name: String, isDir: Boolean) {
        val proj = activeProject.value ?: return
        if (name.isBlank()) return
        val rel = if (_currentSubPath.value.isBlank()) name.trim() else "${_currentSubPath.value}/${name.trim()}"
        viewModelScope.launch {
            storageBridge.createFileOrDir(proj.rootUriOrPath, proj.isSafUri, rel, isDir).fold(
                onSuccess = {
                    refreshEntries(proj)
                    _feedback.value = "Created $name"
                },
                onFailure = { _feedback.value = "Create failed: ${it.message}" }
            )
        }
    }

    fun renameEntry(entry: WorkspaceEntry, newName: String) {
        val proj = activeProject.value ?: return
        viewModelScope.launch {
            storageBridge.renameEntry(proj.rootUriOrPath, proj.isSafUri, entry.relativePath, newName).fold(
                onSuccess = {
                    refreshEntries(proj)
                    _feedback.value = "Renamed to $newName"
                },
                onFailure = { _feedback.value = "Rename failed: ${it.message}" }
            )
        }
    }

    fun deleteEntry(entry: WorkspaceEntry) {
        val proj = activeProject.value ?: return
        viewModelScope.launch {
            storageBridge.deleteEntry(proj.rootUriOrPath, proj.isSafUri, entry.relativePath).fold(
                onSuccess = {
                    closeTab(entry.relativePath)
                    refreshEntries(proj)
                    repo.logAudit("USER", "DELETE_FILE", entry.relativePath, "SUCCESS", "Deleted")
                    _feedback.value = "Deleted ${entry.name}"
                },
                onFailure = { _feedback.value = "Delete failed: ${it.message}" }
            )
        }
    }

    fun copyOrMoveEntry(entry: WorkspaceEntry, destRelativePath: String, move: Boolean) {
        val proj = activeProject.value ?: return
        val dest = destRelativePath.trim().trimStart('/')
        if (dest.isBlank()) return
        viewModelScope.launch {
            storageBridge.copyOrMoveEntry(proj.rootUriOrPath, proj.isSafUri, entry.relativePath, dest, move).fold(
                onSuccess = {
                    if (move) closeTab(entry.relativePath)
                    refreshEntries(proj)
                    repo.logAudit("USER", if (move) "MOVE_FILE" else "COPY_FILE", dest, "SUCCESS", "From ${entry.relativePath}")
                    _feedback.value = if (move) "Moved to $dest" else "Copied to $dest"
                },
                onFailure = { _feedback.value = "Operation failed: ${it.message}" }
            )
        }
    }

    // Git Operations
    fun refreshGit(proj: WorkspaceProjectEntity? = activeProject.value) {
        if (proj == null || proj.isSafUri) {
            _gitState.value = GitRepoState(isRepo = false)
            return
        }
        viewModelScope.launch {
            _gitState.value = gitManager.inspectRepo(File(proj.rootUriOrPath))
        }
    }

    fun gitInit() {
        val proj = activeProject.value ?: return
        if (proj.isSafUri) { _feedback.value = "Git requires a local workspace path."; return }
        viewModelScope.launch {
            gitManager.initRepo(File(proj.rootUriOrPath)).fold(
                onSuccess = { _feedback.value = it; refreshGit(proj) },
                onFailure = { _feedback.value = "Git init failed: ${it.message}" }
            )
        }
    }

    fun gitCommitAll(message: String) {
        val proj = activeProject.value ?: return
        if (proj.isSafUri) return
        viewModelScope.launch {
            gitManager.stageAllAndCommit(File(proj.rootUriOrPath), message).fold(
                onSuccess = {
                    repo.logAudit("GIT", "COMMIT", proj.name, "SUCCESS", it)
                    _feedback.value = it
                    refreshGit(proj)
                },
                onFailure = { _feedback.value = "Commit failed: ${it.message}" }
            )
        }
    }

    fun gitCheckout(branch: String, create: Boolean) {
        val proj = activeProject.value ?: return
        if (proj.isSafUri) return
        viewModelScope.launch {
            gitManager.createOrCheckoutBranch(File(proj.rootUriOrPath), branch, create).fold(
                onSuccess = { _feedback.value = it; refreshGit(proj) },
                onFailure = { _feedback.value = "Checkout failed: ${it.message}" }
            )
        }
    }

    fun gitClone(url: String, folderName: String, rawToken: String) {
        viewModelScope.launch {
            val clean = folderName.ifBlank { url.substringAfterLast('/').removeSuffix(".git").ifBlank { "cloned-repo" } }
            val dest = File(app.filesDir, "workspaces/$clean")
            val token = rawToken.ifBlank { repo.decryptSecret(repo.settings.first().githubTokenEncrypted) }
            _feedback.value = "Cloning $url..."
            gitManager.cloneRepo(url, dest, token).fold(
                onSuccess = {
                    val id = "proj_${UUID.randomUUID().toString().take(8)}"
                    repo.upsertWorkspace(WorkspaceProjectEntity(id = id, name = clean, rootUriOrPath = dest.absolutePath, isSafUri = false))
                    _activeProjectId.value = id
                    _feedback.value = it
                },
                onFailure = { _feedback.value = "Clone failed: ${it.message}" }
            )
        }
    }

    fun gitPullOrPush(isPush: Boolean) {
        val proj = activeProject.value ?: return
        if (proj.isSafUri) return
        viewModelScope.launch {
            val token = repo.decryptSecret(repo.settings.first().githubTokenEncrypted)
            val res = if (isPush) gitManager.push(File(proj.rootUriOrPath), token) else gitManager.pull(File(proj.rootUriOrPath), token)
            res.fold(
                onSuccess = { _feedback.value = it; refreshGit(proj) },
                onFailure = { _feedback.value = "Git sync failed: ${it.message}" }
            )
        }
    }

    fun connectGitHubToken(rawToken: String) {
        viewModelScope.launch {
            gitHubApi.verifyTokenAndGetUser(rawToken).fold(
                onSuccess = { user ->
                    repo.setGitHubCredentials(rawToken, user)
                    _feedback.value = "Connected GitHub as @$user"
                    loadGitHubRepos(rawToken)
                },
                onFailure = { _feedback.value = "GitHub auth failed: ${it.message}" }
            )
        }
    }

    fun loadGitHubRepos(rawTokenOverride: String = "") {
        viewModelScope.launch {
            val token = rawTokenOverride.ifBlank { repo.decryptSecret(repo.settings.first().githubTokenEncrypted) }
            if (token.isBlank()) return@launch
            gitHubApi.listUserRepos(token).onSuccess { _gitHubRepos.value = it }
        }
    }
}
