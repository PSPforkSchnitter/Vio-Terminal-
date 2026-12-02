package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.datastore.AppSettings
import com.example.data.local.LinuxEnvironmentEntity
import com.example.domain.linux.RootFSManager
import com.example.domain.userspace.BinaryProbeStatus
import com.example.domain.userspace.UserspaceExecutionTier
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalVioColors
import com.example.ui.theme.VioGlassCard
import com.example.ui.theme.VioStatusPill
import com.example.ui.viewmodel.LinuxViewModel
import org.json.JSONObject

@Composable
fun UserspaceManagerScreen(
    vm: LinuxViewModel,
    rootFsManager: RootFSManager,
    settings: AppSettings,
    onSelectDefaultEnvironment: (String) -> Unit,
    onOpenInTerminal: () -> Unit
) {
    val userspaceDiag by vm.userspaceDiag.collectAsStateWithLifecycle()
    val repoPackages by vm.repoPackages.collectAsStateWithLifecycle()
    val installedPackages by vm.installedPackages.collectAsStateWithLifecycle()
    val repoConfig by vm.repoConfig.collectAsStateWithLifecycle()
    val pkgProgress by vm.pkgProgress.collectAsStateWithLifecycle()
    val isPkgBusy by vm.isPkgBusy.collectAsStateWithLifecycle()
    val environments by vm.environments.collectAsStateWithLifecycle()
    val installProgress by vm.installProgress.collectAsStateWithLifecycle()
    val actionLog by vm.actionLog.collectAsStateWithLifecycle()
    val prootDiag = remember { vm.prootRuntime.inspectRuntime() }
    val vio = LocalVioColors.current

    var section by remember { mutableStateOf(0) } // 0=Vio Userspace & pkg, 1=Optional PRoot
    var showRepoDialog by remember { mutableStateOf(false) }
    var showProbes by remember { mutableStateOf(false) }
    var pkgQuery by remember { mutableStateOf("") }
    var editingEnv by remember { mutableStateOf<LinuxEnvironmentEntity?>(null) }
    var inspectingEnv by remember { mutableStateOf<LinuxEnvironmentEntity?>(null) }
    var restoreTargetEnv by remember { mutableStateOf<LinuxEnvironmentEntity?>(null) }
    var confirmDeleteEnv by remember { mutableStateOf<LinuxEnvironmentEntity?>(null) }

    val restoreLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val env = restoreTargetEnv
        if (uri != null && env != null) vm.restoreEnvironment(env, uri)
        restoreTargetEnv = null
    }

    val installedNames = remember(installedPackages) { installedPackages.map { it.name }.toSet() }
    val filteredPackages = remember(repoPackages, pkgQuery) {
        repoPackages.filter {
            pkgQuery.isBlank() || it.name.contains(pkgQuery, true) || it.description.contains(pkgQuery, true)
        }.take(60)
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Surface(color = vio.glassSurface, tonalElevation = 2.dp) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    SegmentedButton(
                        selected = section == 0,
                        onClick = { section = 0 },
                        shape = SegmentedButtonDefaults.itemShape(0, 2)
                    ) { Text("Userspace & pkg") }
                    SegmentedButton(
                        selected = section == 1,
                        onClick = { section = 1 },
                        shape = SegmentedButtonDefaults.itemShape(1, 2)
                    ) { Text("Optional PRoot") }
                }
                actionLog?.let { log ->
                    Spacer(Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text(log, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                        IconButton(onClick = vm::dismissLog, modifier = Modifier.size(24.dp)) {
                            Icon(Icons.Filled.Close, contentDescription = "Dismiss", modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (section == 0) {
                // Native Vio Userspace Card
                item {
                    VioGlassCard(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Vio Native Userspace", style = MaterialTheme.typography.titleLarge)
                            VioStatusPill(
                                label = if (userspaceDiag.executionTier == UserspaceExecutionTier.NATIVE_PREFIX_ELF) "Native ELF" else "Userspace Bridge",
                                color = if (userspaceDiag.executionTier == UserspaceExecutionTier.NATIVE_PREFIX_ELF) vio.emerald else vio.cyan
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "\$PREFIX: ${userspaceDiag.layout.prefixDir}\n\$HOME: ${userspaceDiag.layout.homeDir}\nABI: ${userspaceDiag.primaryAbi} • ${userspaceDiag.libcFlavor}\nLinker: ${userspaceDiag.linkerPath}",
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                            VioStatusPill(
                                label = if (userspaceDiag.ptyNativeLibraryPresent) "PTY: libvio_pty.so" else "PTY: Pipe Fallback",
                                color = if (userspaceDiag.ptyNativeLibraryPresent) vio.emerald else vio.amber
                            )
                            VioStatusPill(
                                label = "Repo: ${repoConfig.suite}/${repoConfig.component}",
                                color = MaterialTheme.colorScheme.secondary
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            userspaceDiag.runtimeExplanation,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        pkgProgress?.let { (fraction, label) ->
                            Spacer(Modifier.height(8.dp))
                            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.height(4.dp))
                            LinearProgressIndicator(
                                progress = { fraction.coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth().testTag("pkg_install_progress")
                            )
                        }

                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    onSelectDefaultEnvironment("vio-userspace")
                                    onOpenInTerminal()
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Filled.Terminal, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Open Userspace Shell")
                            }
                            OutlinedButton(
                                onClick = vm::refreshPackageIndex,
                                enabled = !isPkgBusy && !settings.offlineMode,
                                modifier = Modifier.testTag("pkg_update_btn")
                            ) {
                                if (isPkgBusy) CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                else Text("pkg update")
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            TextButton(onClick = { showRepoDialog = true }, modifier = Modifier.testTag("pkg_repo_btn")) {
                                Text("Repo sources.list")
                            }
                            TextButton(onClick = vm::clearPkgCache) {
                                Text("Clean .deb Cache")
                            }
                            TextButton(onClick = { showProbes = !showProbes }, modifier = Modifier.testTag("toggle_tool_probes_btn")) {
                                Text(if (showProbes) "Hide Probes" else "Binary Probes (${userspaceDiag.toolProbes.size})")
                            }
                        }

                        if (showProbes && userspaceDiag.toolProbes.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            HorizontalDivider()
                            Spacer(Modifier.height(6.dp))
                            userspaceDiag.toolProbes.forEach { probe ->
                                val pColor = when (probe.status) {
                                    BinaryProbeStatus.EXECUTABLE_VERIFIED -> vio.emerald
                                    BinaryProbeStatus.HOST_ANDROID_BIN -> vio.cyan
                                    BinaryProbeStatus.UNPACKED_WX_BLOCKED -> vio.amber
                                    BinaryProbeStatus.ABSENT -> MaterialTheme.colorScheme.onSurfaceVariant
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(probe.command, fontFamily = JetBrainsMonoFamily, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                        Text(probe.detail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    VioStatusPill(probe.status.name, pColor)
                                }
                            }
                        }
                    }
                }

                // Installed Packages Summary
                if (installedPackages.isNotEmpty()) {
                    item {
                        Text("Installed in \$PREFIX (${installedPackages.size})", style = MaterialTheme.typography.titleMedium)
                    }
                    items(installedPackages, key = { "inst_${it.name}" }) { pkg ->
                        VioGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 14.dp) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("${pkg.name} ${pkg.version}", style = MaterialTheme.typography.titleMedium)
                                    Text("${pkg.filesExtracted} files • ${pkg.architecture} • ${pkg.status}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                IconButton(onClick = { vm.removeInstalledPackage(pkg) }) {
                                    Icon(Icons.Filled.DeleteOutline, contentDescription = "Remove package", tint = vio.rose)
                                }
                            }
                        }
                    }
                }

                // Searchable Package Catalog
                item {
                    OutlinedTextField(
                        value = pkgQuery,
                        onValueChange = { pkgQuery = it },
                        label = { Text("Search packages (bash, python, git, nodejs, openssh, clang...)") },
                        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("pkg_search_input")
                    )
                }

                items(filteredPackages, key = { "repo_${it.name}" }) { pkg ->
                    val already = pkg.name in installedNames
                    VioGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 14.dp) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(pkg.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                Text("${pkg.version} • ${pkg.architecture} • ${pkg.category} • ${pkg.license}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            }
                            if (already) {
                                VioStatusPill("Unpacked", vio.emerald)
                            } else {
                                Button(
                                    onClick = { vm.installUserspacePackage(pkg) },
                                    enabled = !isPkgBusy && !settings.offlineMode,
                                    modifier = Modifier.testTag("pkg_install_${pkg.name}")
                                ) { Text("Install") }
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(pkg.description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (pkg.depends.isNotEmpty()) {
                            Text("Depends: ${pkg.depends.joinToString(", ")}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            } else {
                // Optional PRoot Guest Distros
                item {
                    VioGlassCard(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Optional PRoot Environments", style = MaterialTheme.typography.titleLarge)
                            VioStatusPill(
                                label = if (prootDiag.prootBinaryFound) "PRoot Ready" else "PRoot Optional",
                                color = if (prootDiag.prootBinaryFound) vio.emerald else vio.amber
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "PRoot is NOT required for Vio Terminal's main shell. Use these optional guest rootfs distributions (Debian 13, Ubuntu 24.04, Alpine, Arch ARM) only when you explicitly want an isolated guest root filesystem.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                items(environments, key = { it.id }) { env ->
                    val prog = installProgress[env.id]
                    val isInstalled = env.status == "READY"
                    val isArchIncompatible = env.rootfsUrl == "UNSUPPORTED_ARCH"

                    VioGlassCard(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(env.name, style = MaterialTheme.typography.titleMedium)
                                Text("${env.version} • ${env.architecture} • ${env.packageManager}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            VioStatusPill(
                                label = env.status,
                                color = when {
                                    isInstalled -> vio.emerald
                                    isArchIncompatible -> vio.rose
                                    else -> MaterialTheme.colorScheme.primary
                                }
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(env.notes, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("Disk: ${rootFsManager.formatSize(env.diskUsageBytes)} • ${env.sha256}", style = MaterialTheme.typography.labelSmall)

                        if (prog != null) {
                            Spacer(Modifier.height(8.dp))
                            Text("${prog.stage}: ${prog.detail}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            if (prog.progressFraction >= 0f) {
                                LinearProgressIndicator(progress = { prog.progressFraction }, modifier = Modifier.fillMaxWidth())
                            } else {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            }
                        }

                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            if (!isInstalled) {
                                Button(
                                    onClick = { vm.installEnvironment(env) },
                                    enabled = prog == null && !isArchIncompatible && !settings.offlineMode,
                                    modifier = Modifier.weight(1f)
                                ) { Text(if (isArchIncompatible) "Unsupported ABI" else "Install Optional RootFS") }
                            } else {
                                Button(
                                    onClick = {
                                        onSelectDefaultEnvironment(env.id)
                                        onOpenInTerminal()
                                    },
                                    modifier = Modifier.weight(1f)
                                ) { Text("Open Shell") }
                                OutlinedButton(onClick = { inspectingEnv = env }) { Text("Files") }
                                OutlinedButton(onClick = { vm.backupEnvironment(env) }) { Text("Backup") }
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            TextButton(onClick = { editingEnv = env }) { Text("Env & PATH") }
                            TextButton(onClick = {
                                restoreTargetEnv = env
                                restoreLauncher.launch(arrayOf("application/gzip", "application/x-gzip", "*/*"))
                            }) { Text("Restore") }
                            if (isInstalled) {
                                TextButton(onClick = { confirmDeleteEnv = env }) { Text("Delete", color = vio.rose) }
                            }
                        }
                    }
                }
            }
        }
    }

    editingEnv?.let { env ->
        var pathText by remember { mutableStateOf(env.pathOverride) }
        val initialPairs = remember(env.envVarsJson) {
            runCatching {
                val obj = JSONObject(env.envVarsJson)
                obj.keys().asSequence().joinToString("\n") { k -> "$k=${obj.optString(k)}" }
            }.getOrDefault("HOME=/root\nTERM=xterm-256color")
        }
        var envLines by remember { mutableStateOf(initialPairs) }
        AlertDialog(
            onDismissRequest = { editingEnv = null },
            title = { Text("${env.name} Environment") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = pathText, onValueChange = { pathText = it }, label = { Text("PATH") }, maxLines = 2)
                    OutlinedTextField(value = envLines, onValueChange = { envLines = it }, label = { Text("Env Vars (KEY=VALUE)") }, minLines = 4)
                }
            },
            confirmButton = {
                Button(onClick = {
                    val map = buildMap {
                        envLines.lines().forEach { line ->
                            val idx = line.indexOf('=')
                            if (idx > 0) put(line.substring(0, idx).trim(), line.substring(idx + 1).trim())
                        }
                    }
                    vm.updateEnvVarsAndPath(env, map, pathText)
                    editingEnv = null
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { editingEnv = null }) { Text("Cancel") } }
        )
    }

    inspectingEnv?.let { env ->
        val dirs = remember(env.id) { vm.listRootfsTopDirs(env) }
        AlertDialog(
            onDismissRequest = { inspectingEnv = null },
            title = { Text("${env.name} RootFS Tree") },
            text = {
                LazyColumn(modifier = Modifier.heightIn(max = 300.dp)) {
                    items(dirs) { d -> Text(d, fontFamily = JetBrainsMonoFamily, fontSize = 12.sp) }
                }
            },
            confirmButton = { TextButton(onClick = { inspectingEnv = null }) { Text("Close") } }
        )
    }

    confirmDeleteEnv?.let { env ->
        AlertDialog(
            onDismissRequest = { confirmDeleteEnv = null },
            title = { Text("Delete ${env.name}?") },
            text = { Text("Removes optional rootfs at ${env.installPath}.") },
            confirmButton = {
                Button(colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error), onClick = {
                    vm.deleteEnvironment(env); confirmDeleteEnv = null
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDeleteEnv = null }) { Text("Cancel") } }
        )
    }

    if (showRepoDialog) {
        var repoUrl by remember(repoConfig) { mutableStateOf(repoConfig.repoUrl) }
        var suite by remember(repoConfig) { mutableStateOf(repoConfig.suite) }
        var component by remember(repoConfig) { mutableStateOf(repoConfig.component) }
        AlertDialog(
            onDismissRequest = { showRepoDialog = false },
            title = { Text("APT Repository (sources.list)") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Saved to \$PREFIX/etc/apt/sources.list. InRelease SHA-256 and optional gpgv verification check packages against trusted keys.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(value = repoUrl, onValueChange = { repoUrl = it }, label = { Text("Mirror URL") }, singleLine = true)
                    OutlinedTextField(value = suite, onValueChange = { suite = it }, label = { Text("Suite (e.g. stable)") }, singleLine = true)
                    OutlinedTextField(value = component, onValueChange = { component = it }, label = { Text("Component (e.g. main)") }, singleLine = true)
                }
            },
            confirmButton = {
                Button(onClick = {
                    vm.saveRepoConfig(repoUrl, suite, component)
                    showRepoDialog = false
                }) { Text("Save") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        vm.resetRepoConfig()
                        showRepoDialog = false
                    }) { Text("Reset") }
                    TextButton(onClick = { showRepoDialog = false }) { Text("Cancel") }
                }
            }
        )
    }
}
