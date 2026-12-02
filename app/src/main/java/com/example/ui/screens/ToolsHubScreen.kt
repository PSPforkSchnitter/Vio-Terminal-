package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.local.*
import com.example.data.repository.CommandLibraryCatalog
import com.example.domain.files.ProjectAnalysisSummary
import com.example.domain.linux.RootFSManager
import com.example.domain.linux.RuntimeDiagnostics
import com.example.domain.terminal.TerminalSessionManager
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalVioColors
import com.example.ui.theme.VioGlassCard
import com.example.ui.theme.VioStatusPill

@Composable
fun ToolsHubScreen(
    diagnostics: RuntimeDiagnostics,
    rootFsManager: RootFSManager,
    terminalManager: TerminalSessionManager,
    snippets: List<SnippetEntity>,
    auditLogs: List<AuditLogEntity>,
    activeProject: WorkspaceProjectEntity?,
    projectAnalysis: ProjectAnalysisSummary?,
    enabledPlugins: Set<String>,
    onBack: () -> Unit,
    onRunCommandInTerminal: (String) -> Unit,
    onAnalyzeProject: (WorkspaceProjectEntity) -> Unit,
    onSaveSnippet: (String, String, String, String, String) -> Unit,
    onDeleteSnippet: (String) -> Unit,
    onTogglePlugin: (String) -> Unit,
    onClearAuditLogs: () -> Unit,
    onExplainCustomError: (String) -> Unit
) {
    BackHandler(onBack = onBack)
    val vio = LocalVioColors.current
    val terminalTabs by terminalManager.tabs.collectAsStateWithLifecycle()
    var section by remember { mutableStateOf(0) } // 0=Monitor & Tasks, 1=Commands & Snippets, 2=Analyzer & Audit
    var cmdSearch by remember { mutableStateOf("") }
    var showAddSnippet by remember { mutableStateOf(false) }
    var errorPaste by remember { mutableStateOf("") }

    Column(modifier = Modifier.fillMaxSize()) {
        Surface(color = vio.glassSurface, tonalElevation = 2.dp) {
            Column(modifier = Modifier.padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                    Text("Developer Tools & Security", style = MaterialTheme.typography.titleLarge)
                }
                Spacer(Modifier.height(6.dp))
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    listOf("Monitor", "Commands", "Analyzer").forEachIndexed { idx, label ->
                        SegmentedButton(
                            selected = section == idx,
                            onClick = { section = idx },
                            shape = SegmentedButtonDefaults.itemShape(idx, 3)
                        ) { Text(label, maxLines = 1) }
                    }
                }
            }
        }

        LazyColumn(
            contentPadding = PaddingValues(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            when (section) {
                0 -> {
                    item {
                        VioGlassCard(modifier = Modifier.fillMaxWidth()) {
                            Text("Resource Monitor", style = MaterialTheme.typography.titleMedium)
                            Spacer(Modifier.height(6.dp))
                            val ramUsed = (diagnostics.totalRamBytes - diagnostics.availableRamBytes).coerceAtLeast(0L)
                            val ramFrac = (ramUsed.toFloat() / diagnostics.totalRamBytes.coerceAtLeast(1L)).coerceIn(0f, 1f)
                            Text("System RAM: ${rootFsManager.formatSize(ramUsed)} / ${rootFsManager.formatSize(diagnostics.totalRamBytes)}")
                            LinearProgressIndicator(progress = { ramFrac }, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp))

                            val diskUsed = (diagnostics.totalStorageBytes - diagnostics.freeStorageBytes).coerceAtLeast(0L)
                            val diskFrac = (diskUsed.toFloat() / diagnostics.totalStorageBytes.coerceAtLeast(1L)).coerceIn(0f, 1f)
                            Text("Internal Storage: ${rootFsManager.formatSize(diagnostics.freeStorageBytes)} free of ${rootFsManager.formatSize(diagnostics.totalStorageBytes)}")
                            LinearProgressIndicator(progress = { diskFrac }, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp))
                            Text("CPU Cores: ${diagnostics.cpuCores} • ABI: ${diagnostics.primaryAbi}", style = MaterialTheme.typography.labelSmall)
                        }
                    }

                    item {
                        VioGlassCard(modifier = Modifier.fillMaxWidth()) {
                            Text("Task Manager (${terminalTabs.size} Active Sessions)", style = MaterialTheme.typography.titleMedium)
                            Spacer(Modifier.height(6.dp))
                            if (terminalTabs.isEmpty()) {
                                Text("No active background shell processes.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            } else {
                                terminalTabs.forEach { t ->
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text("${t.title} (${t.environmentId})", style = MaterialTheme.typography.titleMedium)
                                            Text(t.workingDir, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        VioStatusPill(if (t.isRunning) "RUNNING" else "EXITED", if (t.isRunning) vio.emerald else vio.amber)
                                        IconButton(onClick = { terminalManager.closeTab(t.id) }) {
                                            Icon(Icons.Filled.StopCircle, contentDescription = "Terminate task", tint = vio.rose)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    item {
                        VioGlassCard(modifier = Modifier.fillMaxWidth()) {
                            Text("AI Error Explainer", style = MaterialTheme.typography.titleMedium)
                            Spacer(Modifier.height(6.dp))
                            OutlinedTextField(
                                value = errorPaste,
                                onValueChange = { errorPaste = it },
                                label = { Text("Paste stderr or exit log") },
                                minLines = 2,
                                maxLines = 4,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(Modifier.height(6.dp))
                            Button(onClick = { onExplainCustomError(errorPaste) }, enabled = errorPaste.isNotBlank()) {
                                Text("Analyze Error")
                            }
                        }
                    }

                    item {
                        VioGlassCard(modifier = Modifier.fillMaxWidth()) {
                            Text("Plugin Modules", style = MaterialTheme.typography.titleMedium)
                            listOf(
                                "analyzer" to "AI Project Analyzer",
                                "error_explainer" to "AI Error Explainer",
                                "snippets" to "Snippet Manager",
                                "command_library" to "Command Library",
                                "resource_monitor" to "Resource Monitor",
                                "task_manager" to "Task Manager"
                            ).forEach { (id, title) ->
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                    Text(title, modifier = Modifier.weight(1f))
                                    Switch(checked = id in enabledPlugins, onCheckedChange = { onTogglePlugin(id) })
                                }
                            }
                        }
                    }
                }
                1 -> {
                    item {
                        OutlinedTextField(
                            value = cmdSearch,
                            onValueChange = { cmdSearch = it },
                            label = { Text("Search Command Library...") },
                            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    val cmds = CommandLibraryCatalog.entries.filter {
                        cmdSearch.isBlank() || it.command.contains(cmdSearch, true) || it.summary.contains(cmdSearch, true)
                    }
                    items(cmds, key = { it.command }) { c ->
                        VioGlassCard(modifier = Modifier.fillMaxWidth()) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                Text(c.command, fontFamily = JetBrainsMonoFamily, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                                VioStatusPill(c.category, MaterialTheme.colorScheme.secondary)
                            }
                            Text(c.summary, style = MaterialTheme.typography.bodyMedium)
                            Spacer(Modifier.height(4.dp))
                            Text(c.example, fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, color = vio.emerald)
                            Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                                TextButton(onClick = { onRunCommandInTerminal(c.example) }) { Text("Run in Terminal") }
                            }
                        }
                    }
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Saved Snippets (${snippets.size})", style = MaterialTheme.typography.titleLarge)
                            Button(onClick = { showAddSnippet = true }) { Text("+ Snippet") }
                        }
                    }
                    items(snippets, key = { it.id }) { s ->
                        VioGlassCard(modifier = Modifier.fillMaxWidth()) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                Text("${s.title} (${s.language})", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                                IconButton(onClick = { onDeleteSnippet(s.id) }) { Icon(Icons.Filled.Delete, contentDescription = "Delete snippet", tint = vio.rose) }
                            }
                            Text(s.description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.height(4.dp))
                            Text(s.code, fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
                            TextButton(onClick = { onRunCommandInTerminal(s.code) }) { Text("Run Snippet") }
                        }
                    }
                }
                2 -> {
                    item {
                        VioGlassCard(modifier = Modifier.fillMaxWidth()) {
                            Text("AI Project Analyzer", style = MaterialTheme.typography.titleMedium)
                            Text("Active project: ${activeProject?.name ?: "None"}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.height(8.dp))
                            Button(
                                onClick = { activeProject?.let(onAnalyzeProject) },
                                enabled = activeProject != null
                            ) { Text("Scan Structure & Issues") }

                            projectAnalysis?.let { pa ->
                                Spacer(Modifier.height(10.dp))
                                Text("Files: ${pa.totalFiles} • Dirs: ${pa.totalDirectories} • Size: ${rootFsManager.formatSize(pa.totalSizeBytes)}")
                                Text("Git repo: ${pa.hasGitRepo} • .gitignore: ${pa.hasGitIgnore} • TODOs/FIXMEs: ${pa.todoCount}")
                                if (pa.manifestsDetected.isNotEmpty()) {
                                    Text("Manifests: ${pa.manifestsDetected.joinToString(", ")}", color = vio.cyan)
                                }
                                if (pa.languageCounts.isNotEmpty()) {
                                    Spacer(Modifier.height(4.dp))
                                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        items(pa.languageCounts.entries.toList()) { (ext, count) ->
                                            VioStatusPill(".$ext: $count", MaterialTheme.colorScheme.primary)
                                        }
                                    }
                                }
                                if (!pa.hasGitIgnore) {
                                    Text("Warning: Missing .gitignore — risk of committing secrets or build caches.", color = vio.amber)
                                }
                            }
                        }
                    }

                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Security Audit Log (${auditLogs.size})", style = MaterialTheme.typography.titleLarge)
                            TextButton(onClick = onClearAuditLogs) { Text("Clear") }
                        }
                    }
                    items(auditLogs.take(40), key = { it.id }) { log ->
                        VioGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("${log.actor} • ${log.action}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                VioStatusPill(log.status, if (log.status == "ERROR" || log.status == "DENIED") vio.rose else vio.emerald)
                            }
                            Text(log.target, fontFamily = JetBrainsMonoFamily, fontSize = 11.sp)
                            Text(log.details, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }

    if (showAddSnippet) {
        var title by remember { mutableStateOf("") }
        var cat by remember { mutableStateOf("Bash") }
        var lang by remember { mutableStateOf("bash") }
        var code by remember { mutableStateOf("") }
        var desc by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddSnippet = false },
            title = { Text("New Snippet") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Title") }, singleLine = true)
                    OutlinedTextField(value = cat, onValueChange = { cat = it }, label = { Text("Category") }, singleLine = true)
                    OutlinedTextField(value = code, onValueChange = { code = it }, label = { Text("Command / Code") }, minLines = 2)
                    OutlinedTextField(value = desc, onValueChange = { desc = it }, label = { Text("Description") }, singleLine = true)
                }
            },
            confirmButton = {
                Button(onClick = { onSaveSnippet(title.ifBlank { "Snippet" }, cat, lang, code, desc); showAddSnippet = false }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showAddSnippet = false }) { Text("Cancel") } }
        )
    }
}
