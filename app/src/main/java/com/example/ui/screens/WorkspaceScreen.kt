package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.datastore.AppSettings
import com.example.domain.files.FileSortMode
import com.example.domain.files.SyntaxHighlighter
import com.example.domain.files.WorkspaceEntry
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalVioColors
import com.example.ui.theme.VioGlassCard
import com.example.ui.theme.VioStatusPill
import com.example.ui.viewmodel.WorkspaceViewModel

@Composable
fun WorkspaceScreen(
    vm: WorkspaceViewModel,
    settings: AppSettings,
    onEditorFontSizeChange: (Float) -> Unit,
    onAutoSaveChange: (Boolean) -> Unit
) {
    val context = LocalContext.current
    val workspaces by vm.workspaces.collectAsStateWithLifecycle()
    val activeProject by vm.activeProject.collectAsStateWithLifecycle()
    val subPath by vm.currentSubPath.collectAsStateWithLifecycle()
    val entries by vm.entries.collectAsStateWithLifecycle()
    val openTabs by vm.openTabs.collectAsStateWithLifecycle()
    val activeTabPath by vm.activeTabPath.collectAsStateWithLifecycle()
    val searchQuery by vm.searchQuery.collectAsStateWithLifecycle()
    val sortMode by vm.sortMode.collectAsStateWithLifecycle()
    val gitState by vm.gitState.collectAsStateWithLifecycle()
    val gitHubRepos by vm.gitHubRepos.collectAsStateWithLifecycle()
    val feedback by vm.feedback.collectAsStateWithLifecycle()

    var section by remember { mutableStateOf(0) } // 0=Explorer, 1=Editor, 2=Git
    var showProjectPicker by remember { mutableStateOf(false) }
    var showCreateDialog by remember { mutableStateOf<Boolean?>(null) } // true=dir, false=file
    var showNewProjDialog by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<WorkspaceEntry?>(null) }
    var deleteTarget by remember { mutableStateOf<WorkspaceEntry?>(null) }
    var copyMoveTarget by remember { mutableStateOf<Pair<WorkspaceEntry, Boolean>?>(null) } // Boolean = isMove

    val safLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            vm.addSafWorkspace(uri)
        }
    }

    LaunchedEffect(activeTabPath) {
        if (activeTabPath != null && section == 0) {
            // Keep smooth manual switch or jump to editor when user opens a file
        }
    }

    feedback?.let { msg ->
        LaunchedEffect(msg) {
            kotlinx.coroutines.delay(2500)
            vm.clearFeedback()
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Project Header & Section Tabs
        Surface(color = LocalVioColors.current.glassSurface, tonalElevation = 2.dp) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Box {
                        OutlinedButton(onClick = { showProjectPicker = true }) {
                            Icon(
                                if (activeProject?.isSafUri == true) Icons.Filled.FolderShared else Icons.Filled.Folder,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(activeProject?.name ?: "Select Project", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
                        }
                        DropdownMenu(expanded = showProjectPicker, onDismissRequest = { showProjectPicker = false }) {
                            workspaces.forEach { proj ->
                                DropdownMenuItem(
                                    text = { Text("${proj.name} ${if (proj.isSafUri) "(SAF)" else ""}") },
                                    onClick = {
                                        vm.selectProject(proj.id)
                                        showProjectPicker = false
                                    }
                                )
                            }
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text("+ New Local Project") },
                                onClick = { showProjectPicker = false; showNewProjDialog = true }
                            )
                            DropdownMenuItem(
                                text = { Text("+ Link Device Folder (SAF)") },
                                onClick = { showProjectPicker = false; safLauncher.launch(null) }
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        FilledTonalIconButton(onClick = { safLauncher.launch(null) }, modifier = Modifier.testTag("saf_link_button")) {
                            Icon(Icons.Filled.CreateNewFolder, contentDescription = "Link SAF folder")
                        }
                    }
                }

                feedback?.let { msg ->
                    Spacer(Modifier.height(4.dp))
                    Text(msg, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }

                Spacer(Modifier.height(6.dp))
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    listOf("Explorer", "Editor (${openTabs.size})", "Git").forEachIndexed { idx, label ->
                        SegmentedButton(
                            selected = section == idx,
                            onClick = { section = idx },
                            shape = SegmentedButtonDefaults.itemShape(idx, 3)
                        ) { Text(label, maxLines = 1) }
                    }
                }
            }
        }

        when (section) {
            0 -> ExplorerPane(
                subPath = subPath,
                searchQuery = searchQuery,
                sortMode = sortMode,
                entries = entries,
                onSearchChange = vm::setSearchQuery,
                onSortChange = vm::setSortMode,
                onNavigateUp = vm::navigateUp,
                onCreateFile = { showCreateDialog = false },
                onCreateDir = { showCreateDialog = true },
                onOpenEntry = { entry ->
                    vm.openFile(entry)
                    if (!entry.isDirectory) section = 1
                },
                onRename = { renameTarget = it },
                onCopy = { copyMoveTarget = it to false },
                onMove = { copyMoveTarget = it to true },
                onDelete = { deleteTarget = it }
            )
            1 -> CodeEditorPane(
                openTabs = openTabs,
                activeTabPath = activeTabPath,
                settings = settings,
                onSelectTab = vm::selectTab,
                onCloseTab = vm::closeTab,
                onContentChange = { text -> vm.updateActiveTabContent(text, settings.editorAutoSave) },
                onSave = { activeTabPath?.let { vm.saveTab(it) } },
                onUndo = vm::undoActiveTab,
                onRedo = vm::redoActiveTab,
                onReplace = vm::replaceInActiveTab,
                onFontSizeChange = onEditorFontSizeChange,
                onAutoSaveToggle = onAutoSaveChange
            )
            2 -> GitPane(
                isSaf = activeProject?.isSafUri == true,
                gitState = gitState,
                githubUsername = settings.githubUsername,
                gitHubRepos = gitHubRepos,
                onRefresh = { vm.refreshGit() },
                onInit = vm::gitInit,
                onCommit = vm::gitCommitAll,
                onCheckout = vm::gitCheckout,
                onClone = vm::gitClone,
                onPull = { vm.gitPullOrPush(false) },
                onPush = { vm.gitPullOrPush(true) },
                onConnectGitHub = vm::connectGitHubToken,
                onLoadRepos = { vm.loadGitHubRepos() }
            )
        }
    }

    // Dialogs
    showCreateDialog?.let { isDir ->
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showCreateDialog = null },
            title = { Text(if (isDir) "New Folder" else "New File") },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(if (isDir) "Folder name" else "File name (e.g. app.py)") },
                    singleLine = true
                )
            },
            confirmButton = {
                Button(onClick = { vm.createNewEntry(name, isDir); showCreateDialog = null }) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = { showCreateDialog = null }) { Text("Cancel") } }
        )
    }

    if (showNewProjDialog) {
        var projName by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showNewProjDialog = false },
            title = { Text("New Local Workspace") },
            text = {
                OutlinedTextField(
                    value = projName,
                    onValueChange = { projName = it },
                    label = { Text("Project name") },
                    singleLine = true
                )
            },
            confirmButton = {
                Button(onClick = { vm.createLocalProject(projName); showNewProjDialog = false }) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = { showNewProjDialog = false }) { Text("Cancel") } }
        )
    }

    renameTarget?.let { target ->
        var newName by remember { mutableStateOf(target.name) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Rename ${target.name}") },
            text = {
                OutlinedTextField(value = newName, onValueChange = { newName = it }, singleLine = true)
            },
            confirmButton = {
                Button(onClick = { vm.renameEntry(target, newName); renameTarget = null }) { Text("Rename") }
            },
            dismissButton = { TextButton(onClick = { renameTarget = null }) { Text("Cancel") } }
        )
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Delete ${target.name}?") },
            text = { Text("This permanently deletes '${target.relativePath}' from storage.") },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    onClick = { vm.deleteEntry(target); deleteTarget = null }
                ) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("Cancel") } }
        )
    }

    copyMoveTarget?.let { (target, isMove) ->
        var destPath by remember { mutableStateOf(if (isMove) target.relativePath else "${target.relativePath}.copy") }
        AlertDialog(
            onDismissRequest = { copyMoveTarget = null },
            title = { Text(if (isMove) "Move ${target.name}" else "Copy ${target.name}") },
            text = {
                OutlinedTextField(
                    value = destPath,
                    onValueChange = { destPath = it },
                    label = { Text("Destination relative path") },
                    singleLine = true
                )
            },
            confirmButton = {
                Button(onClick = { vm.copyOrMoveEntry(target, destPath, isMove); copyMoveTarget = null }) {
                    Text(if (isMove) "Move" else "Copy")
                }
            },
            dismissButton = { TextButton(onClick = { copyMoveTarget = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun ExplorerPane(
    subPath: String,
    searchQuery: String,
    sortMode: FileSortMode,
    entries: List<WorkspaceEntry>,
    onSearchChange: (String) -> Unit,
    onSortChange: (FileSortMode) -> Unit,
    onNavigateUp: () -> Unit,
    onCreateFile: () -> Unit,
    onCreateDir: () -> Unit,
    onOpenEntry: (WorkspaceEntry) -> Unit,
    onRename: (WorkspaceEntry) -> Unit,
    onCopy: (WorkspaceEntry) -> Unit,
    onMove: (WorkspaceEntry) -> Unit,
    onDelete: (WorkspaceEntry) -> Unit
) {
    var sortMenu by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (subPath.isNotBlank()) {
                IconButton(onClick = onNavigateUp) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Parent directory")
                }
            }
            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchChange,
                placeholder = { Text("Search files...") },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            Box {
                IconButton(onClick = { sortMenu = true }) {
                    Icon(Icons.Filled.Sort, contentDescription = "Sort files")
                }
                DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                    FileSortMode.entries.forEach { mode ->
                        DropdownMenuItem(
                            text = { Text(mode.name.replace('_', ' ')) },
                            onClick = { onSortChange(mode); sortMenu = false }
                        )
                    }
                }
            }
            IconButton(onClick = onCreateFile) { Icon(Icons.Filled.NoteAdd, contentDescription = "New file") }
            IconButton(onClick = onCreateDir) { Icon(Icons.Filled.CreateNewFolder, contentDescription = "New folder") }
        }

        if (subPath.isNotBlank()) {
            Text(
                text = "/$subPath",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
            )
        }

        if (entries.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Folder is empty", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(entries, key = { it.id }) { entry ->
                    var menuOpen by remember { mutableStateOf(false) }
                    VioGlassCard(
                        modifier = Modifier.fillMaxWidth(),
                        cornerRadius = 14.dp,
                        onClick = { onOpenEntry(entry) }
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = if (entry.isDirectory) Icons.Filled.Folder else Icons.Filled.Description,
                                contentDescription = null,
                                tint = if (entry.isDirectory) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(entry.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    if (entry.isDirectory) "Directory" else "${entry.sizeBytes} bytes",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Box {
                                IconButton(onClick = { menuOpen = true }) {
                                    Icon(Icons.Filled.MoreVert, contentDescription = "File options")
                                }
                                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                    DropdownMenuItem(text = { Text("Rename") }, onClick = { menuOpen = false; onRename(entry) })
                                    DropdownMenuItem(text = { Text("Copy to...") }, onClick = { menuOpen = false; onCopy(entry) })
                                    DropdownMenuItem(text = { Text("Move to...") }, onClick = { menuOpen = false; onMove(entry) })
                                    DropdownMenuItem(text = { Text("Delete") }, onClick = { menuOpen = false; onDelete(entry) })
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CodeEditorPane(
    openTabs: List<com.example.ui.viewmodel.EditorTabState>,
    activeTabPath: String?,
    settings: AppSettings,
    onSelectTab: (String) -> Unit,
    onCloseTab: (String) -> Unit,
    onContentChange: (String) -> Unit,
    onSave: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onReplace: (String, String, Boolean) -> Unit,
    onFontSizeChange: (Float) -> Unit,
    onAutoSaveToggle: (Boolean) -> Unit
) {
    val vio = LocalVioColors.current
    val activeTab = openTabs.firstOrNull { it.relativePath == activeTabPath } ?: openTabs.firstOrNull()
    var showFindBar by remember { mutableStateOf(false) }
    var showFoldSheet by remember { mutableStateOf(false) }
    var findQuery by remember { mutableStateOf("") }
    var replaceText by remember { mutableStateOf("") }

    if (activeTab == null) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("Select a file from Explorer to open it in Code Editor.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }

    val foldBlocks = remember(activeTab.content) { SyntaxHighlighter.detectFoldBlocks(activeTab.content) }
    val lastWord = remember(activeTab.content) { activeTab.content.takeLast(80).substringAfterLast(' ').substringAfterLast('\n') }
    val suggestions = remember(activeTab.content, lastWord) { SyntaxHighlighter.autocompleteSuggestions(activeTab.content, lastWord) }

    Column(modifier = Modifier.fillMaxSize()) {
        // Editor Tabs
        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .background(vio.glassSurface)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items(openTabs, key = { it.relativePath }) { tab ->
                FilterChip(
                    selected = tab.relativePath == activeTab.relativePath,
                    onClick = { onSelectTab(tab.relativePath) },
                    label = { Text("${tab.fileName}${if (tab.isDirty) "*" else ""}", fontFamily = JetBrainsMonoFamily, fontSize = 12.sp) },
                    trailingIcon = {
                        IconButton(onClick = { onCloseTab(tab.relativePath) }, modifier = Modifier.size(18.dp)) {
                            Icon(Icons.Filled.Close, contentDescription = "Close editor tab", modifier = Modifier.size(14.dp))
                        }
                    }
                )
            }
        }

        // Toolbar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(vio.glassSurface)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onSave) { Icon(Icons.Filled.Save, contentDescription = "Save file") }
            IconButton(onClick = onUndo, enabled = activeTab.undoStack.isNotEmpty()) { Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = "Undo") }
            IconButton(onClick = onRedo, enabled = activeTab.redoStack.isNotEmpty()) { Icon(Icons.AutoMirrored.Filled.Redo, contentDescription = "Redo") }
            IconButton(onClick = { showFindBar = !showFindBar }) { Icon(Icons.Filled.FindReplace, contentDescription = "Find and Replace") }
            IconButton(onClick = { showFoldSheet = true }) { Icon(Icons.Filled.UnfoldLess, contentDescription = "Code blocks") }
            IconButton(onClick = { onFontSizeChange(settings.editorFontSizeSp - 1f) }) { Icon(Icons.Filled.TextDecrease, contentDescription = "Smaller font") }
            IconButton(onClick = { onFontSizeChange(settings.editorFontSizeSp + 1f) }) { Icon(Icons.Filled.TextIncrease, contentDescription = "Larger font") }
            Spacer(Modifier.width(6.dp))
            Text("AutoSave", style = MaterialTheme.typography.labelSmall)
            Switch(checked = settings.editorAutoSave, onCheckedChange = onAutoSaveToggle, modifier = Modifier.padding(start = 4.dp))
        }

        if (showFindBar) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedTextField(value = findQuery, onValueChange = { findQuery = it }, label = { Text("Find") }, singleLine = true, modifier = Modifier.weight(1f))
                OutlinedTextField(value = replaceText, onValueChange = { replaceText = it }, label = { Text("Replace") }, singleLine = true, modifier = Modifier.weight(1f))
                Button(onClick = { onReplace(findQuery, replaceText, true) }) { Text("All") }
            }
        }

        if (activeTab.isTruncated) {
            Surface(color = vio.amber.copy(alpha = 0.2f), modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "Large file preview (truncated at 512 KB for responsive editing).",
                    style = MaterialTheme.typography.labelSmall,
                    color = vio.amber,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                )
            }
        }

        // Line Numbers + Syntax Highlighted Editor
        val verticalScroll = rememberScrollState()
        val lineCount = remember(activeTab.content) { activeTab.content.lines().size.coerceAtLeast(1) }
        val isDark = vio.isDark
        val visualTransformation = remember(activeTab.fileName, isDark) {
            VisualTransformation { text ->
                TransformedText(
                    SyntaxHighlighter.highlight(text.text, activeTab.fileName, isDark),
                    OffsetMapping.Identity
                )
            }
        }

        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(vio.codeBackground)
                .verticalScroll(verticalScroll)
                .padding(8.dp)
        ) {
            Column(modifier = Modifier.padding(end = 10.dp)) {
                for (ln in 1..lineCount) {
                    Text(
                        text = ln.toString().padStart(3),
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = settings.editorFontSizeSp.sp,
                        lineHeight = (settings.editorFontSizeSp * 1.45f).sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                    )
                }
            }
            BasicTextField(
                value = activeTab.content,
                onValueChange = onContentChange,
                visualTransformation = visualTransformation,
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                textStyle = TextStyle(
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = settings.editorFontSizeSp.sp,
                    lineHeight = (settings.editorFontSizeSp * 1.45f).sp,
                    color = MaterialTheme.colorScheme.onSurface
                ),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .testTag("code_editor_input")
            )
        }

        if (suggestions.isNotEmpty()) {
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(vio.glassSurface)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(suggestions) { word ->
                    SuggestionChip(
                        onClick = {
                            onContentChange(activeTab.content + word.removePrefix(lastWord))
                        },
                        label = { Text(word, fontFamily = JetBrainsMonoFamily, fontSize = 11.sp) }
                    )
                }
            }
        }
    }

    if (showFoldSheet) {
        ModalBottomSheet(onDismissRequest = { showFoldSheet = false }) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Detected Code Blocks (${foldBlocks.size})", style = MaterialTheme.typography.titleLarge)
                if (foldBlocks.isEmpty()) {
                    Text("No brace-delimited code blocks detected in this file.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    foldBlocks.take(15).forEach { block ->
                        VioGlassCard(modifier = Modifier.fillMaxWidth()) {
                            Text("Lines ${block.startLine}–${block.endLine}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            Text(block.headerPreview, fontFamily = JetBrainsMonoFamily, fontSize = 12.sp)
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun GitPane(
    isSaf: Boolean,
    gitState: com.example.domain.git.GitRepoState,
    githubUsername: String,
    gitHubRepos: List<com.example.domain.git.GitHubRepoSummary>,
    onRefresh: () -> Unit,
    onInit: () -> Unit,
    onCommit: (String) -> Unit,
    onCheckout: (String, Boolean) -> Unit,
    onClone: (String, String, String) -> Unit,
    onPull: () -> Unit,
    onPush: () -> Unit,
    onConnectGitHub: (String) -> Unit,
    onLoadRepos: () -> Unit
) {
    val vio = LocalVioColors.current
    var commitMsg by remember { mutableStateOf("") }
    var branchName by remember { mutableStateOf("") }
    var cloneUrl by remember { mutableStateOf("") }
    var patInput by remember { mutableStateOf("") }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (isSaf) {
            item {
                VioGlassCard(modifier = Modifier.fillMaxWidth()) {
                    Text("SAF Folder Selected", style = MaterialTheme.typography.titleMedium)
                    Text("JGit operates directly on POSIX paths. Create or clone a Local Workspace to use embedded Git, or clone from GitHub below.")
                }
            }
        } else if (!gitState.isRepo) {
            item {
                VioGlassCard(modifier = Modifier.fillMaxWidth()) {
                    Text("No Git Repository Found", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = onInit) {
                        Icon(Icons.Filled.AccountTree, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Initialize Git Repository (git init)")
                    }
                }
            }
        } else {
            item {
                VioGlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        VioStatusPill("Branch: ${gitState.currentBranch}", MaterialTheme.colorScheme.primary)
                        Row {
                            IconButton(onClick = onPull) { Icon(Icons.Filled.Download, contentDescription = "Git pull") }
                            IconButton(onClick = onPush) { Icon(Icons.Filled.Upload, contentDescription = "Git push") }
                            IconButton(onClick = onRefresh) { Icon(Icons.Filled.Refresh, contentDescription = "Refresh git") }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Modified: ${gitState.modifiedFiles.size} • Untracked: ${gitState.untrackedFiles.size} • Staged: ${gitState.stagedFiles.size}",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = commitMsg,
                        onValueChange = { commitMsg = it },
                        label = { Text("Commit message") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = { onCommit(commitMsg); commitMsg = "" },
                        enabled = commitMsg.isNotBlank(),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Stage All & Commit") }
                }
            }

            item {
                VioGlassCard(modifier = Modifier.fillMaxWidth()) {
                    Text("Branches", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(6.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(gitState.branches) { br ->
                            FilterChip(
                                selected = br == gitState.currentBranch,
                                onClick = { onCheckout(br, false) },
                                label = { Text(br) }
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = branchName,
                            onValueChange = { branchName = it },
                            label = { Text("New branch") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        Button(onClick = { onCheckout(branchName, true); branchName = "" }, enabled = branchName.isNotBlank()) {
                            Text("Create")
                        }
                    }
                }
            }

            if (gitState.workingDiff.isNotBlank()) {
                item {
                    VioGlassCard(modifier = Modifier.fillMaxWidth()) {
                        Text("Working Diff Viewer", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(6.dp))
                        gitState.workingDiff.lines().take(80).forEach { line ->
                            val color = when {
                                line.startsWith("+") && !line.startsWith("+++") -> vio.emerald
                                line.startsWith("-") && !line.startsWith("---") -> vio.rose
                                line.startsWith("@@") -> vio.cyan
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            }
                            Text(line, fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, color = color)
                        }
                    }
                }
            }

            if (gitState.recentCommits.isNotEmpty()) {
                item {
                    VioGlassCard(modifier = Modifier.fillMaxWidth()) {
                        Text("Recent Commits", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(6.dp))
                        gitState.recentCommits.forEach { c ->
                            Text(
                                "${c.shortHash} • ${c.message}",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                "${c.author} • ${c.dateFormatted}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.height(6.dp))
                        }
                    }
                }
            }
        }

        // Clone & GitHub Integration
        item {
            VioGlassCard(modifier = Modifier.fillMaxWidth()) {
                Text("Clone & GitHub Integration", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = cloneUrl,
                    onValueChange = { cloneUrl = it },
                    label = { Text("HTTPS Git URL to clone") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(6.dp))
                Button(
                    onClick = { onClone(cloneUrl, "", patInput); cloneUrl = "" },
                    enabled = cloneUrl.startsWith("http"),
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Clone Repository into Workspace") }

                HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))
                if (githubUsername.isNotBlank()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        VioStatusPill("GitHub: @$githubUsername", vio.emerald)
                        TextButton(onClick = onLoadRepos) { Text("Load My Repos") }
                    }
                }
                OutlinedTextField(
                    value = patInput,
                    onValueChange = { patInput = it },
                    label = { Text("GitHub Personal Access Token (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(6.dp))
                OutlinedButton(
                    onClick = { onConnectGitHub(patInput); patInput = "" },
                    enabled = patInput.isNotBlank()
                ) { Text("Verify & Save GitHub Token") }

                gitHubRepos.take(6).forEach { repo ->
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(repo.fullName, style = MaterialTheme.typography.titleMedium)
                            Text(repo.description.ifBlank { repo.defaultBranch }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        TextButton(onClick = { onClone(repo.cloneUrl, repo.fullName.substringAfter('/'), "") }) { Text("Clone") }
                    }
                }
            }
        }
    }
}
