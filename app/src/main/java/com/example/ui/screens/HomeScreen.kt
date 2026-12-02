package com.example.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.datastore.AppSettings
import com.example.data.local.*
import com.example.domain.linux.RootFSManager
import com.example.domain.userspace.UserspaceDiagnostics
import com.example.domain.userspace.UserspaceExecutionTier
import com.example.ui.theme.LocalVioColors
import com.example.ui.theme.VioGlassCard
import com.example.ui.theme.VioStatusPill

@Composable
fun HomeScreen(
    settings: AppSettings,
    userspaceDiag: UserspaceDiagnostics,
    installedPackages: List<InstalledPackageEntity>,
    environments: List<LinuxEnvironmentEntity>,
    workspaces: List<WorkspaceProjectEntity>,
    installedAgents: List<InstalledAgentEntity>,
    recentSessions: List<TerminalSessionEntity>,
    rootFsManager: RootFSManager,
    onNavigateTerminal: () -> Unit,
    onNavigateWorkspace: () -> Unit,
    onNavigateAgents: () -> Unit,
    onNavigateUserspace: () -> Unit,
    onNavigateTutorials: () -> Unit,
    onNavigateTools: () -> Unit,
    onOpenProject: (String) -> Unit,
    onQuickLaunchCommand: (String) -> Unit
) {
    val vio = LocalVioColors.current
    val optionalReady = environments.count { it.status == "READY" }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Hero Greeting & Native Userspace Status
        item {
            VioGlassCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Vio Terminal",
                            style = MaterialTheme.typography.displaySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Native Android Userspace (\$PREFIX) • IDE • AI Agents",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    VioStatusPill(
                        label = if (userspaceDiag.executionTier == UserspaceExecutionTier.NATIVE_PREFIX_ELF) "Native ELF" else "Userspace",
                        color = if (userspaceDiag.executionTier == UserspaceExecutionTier.NATIVE_PREFIX_ELF) vio.emerald else vio.cyan
                    )
                }

                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    MetricTile(
                        title = "Userspace pkg",
                        value = "${installedPackages.size} unpacked",
                        sub = if (userspaceDiag.prefixBootstrapped) "\$PREFIX Ready" else "Init",
                        modifier = Modifier.weight(1f)
                    )
                    MetricTile(
                        title = "RAM Free",
                        value = rootFsManager.formatSize(userspaceDiag.availableRamBytes),
                        sub = "of ${rootFsManager.formatSize(userspaceDiag.totalRamBytes)}",
                        modifier = Modifier.weight(1f)
                    )
                    MetricTile(
                        title = "Storage Free",
                        value = rootFsManager.formatSize(userspaceDiag.freeStorageBytes),
                        sub = userspaceDiag.primaryAbi,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Quick Launch Actions
        item {
            Text(
                text = "Quick Actions",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground
            )
            Spacer(Modifier.height(8.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                item {
                    QuickActionCard(
                        icon = Icons.Filled.Terminal,
                        title = "New Terminal",
                        subtitle = "Native userspace",
                        testTag = "qa_terminal",
                        onClick = {
                            onQuickLaunchCommand("")
                            onNavigateTerminal()
                        }
                    )
                }
                item {
                    QuickActionCard(
                        icon = Icons.Filled.Inventory2,
                        title = "Packages (pkg)",
                        subtitle = "${installedPackages.size} in \$PREFIX",
                        testTag = "qa_packages",
                        onClick = onNavigateUserspace
                    )
                }
                item {
                    QuickActionCard(
                        icon = Icons.Filled.SmartToy,
                        title = "AI Agent Shell",
                        subtitle = "Code with tools",
                        testTag = "qa_agent",
                        onClick = onNavigateAgents
                    )
                }
                item {
                    QuickActionCard(
                        icon = Icons.Filled.Code,
                        title = "Code Editor",
                        subtitle = "SAF, Edit & Git",
                        testTag = "qa_workspace",
                        onClick = onNavigateWorkspace
                    )
                }
                item {
                    QuickActionCard(
                        icon = Icons.Filled.School,
                        title = "Tutorials",
                        subtitle = "Learn CLI & AI",
                        testTag = "qa_tutorials",
                        onClick = onNavigateTutorials
                    )
                }
                item {
                    QuickActionCard(
                        icon = Icons.Filled.Build,
                        title = "Dev Tools",
                        subtitle = "Monitor & Snippets",
                        testTag = "qa_tools",
                        onClick = onNavigateTools
                    )
                }
            }
        }

        // Recent Projects
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Shared & Local Projects", style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = onNavigateWorkspace) {
                    Text("Open Explorer")
                }
            }
        }

        items(workspaces.take(3), key = { it.id }) { proj ->
            VioGlassCard(
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    onOpenProject(proj.id)
                    onNavigateWorkspace()
                }
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = if (proj.isSafUri) Icons.Filled.FolderShared else Icons.Filled.Folder,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(proj.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            text = if (proj.isSafUri) "SAF Shared Android Folder" else proj.rootUriOrPath,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = "Open project")
                }
            }
        }

        // AI Agents Overview
        item {
            VioGlassCard(modifier = Modifier.fillMaxWidth(), onClick = onNavigateAgents) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("AI Coding Agents", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "OpenCode, Claude Code, Codex CLI, Gemini CLI, Aider & Native Agent Shell",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    VioStatusPill(
                        label = "${installedAgents.count { it.status != "NOT_INSTALLED" }}/${installedAgents.size} Ready",
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }

        // Optional PRoot summary
        item {
            VioGlassCard(modifier = Modifier.fillMaxWidth(), onClick = onNavigateUserspace) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Filled.Dns, contentDescription = null, tint = vio.amber)
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Optional PRoot Distros", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Debian 13, Ubuntu, Alpine, Arch ARM ($optionalReady/4 installed). Optional — main terminal runs natively without PRoot.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // Recent Terminal Sessions
        if (recentSessions.isNotEmpty()) {
            item {
                Text("Saved Terminal Sessions", style = MaterialTheme.typography.titleMedium)
            }
            items(recentSessions.take(3), key = { it.id }) { sess ->
                VioGlassCard(modifier = Modifier.fillMaxWidth(), onClick = onNavigateTerminal) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.History, contentDescription = null, tint = vio.cyan)
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("${sess.title} • ${sess.distroId}", style = MaterialTheme.typography.titleMedium)
                            Text(
                                sess.workingDir,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MetricTile(title: String, value: String, sub: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(2.dp))
            Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(sub, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun QuickActionCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    testTag: String,
    onClick: () -> Unit
) {
    VioGlassCard(
        modifier = Modifier
            .width(148.dp)
            .testTag(testTag),
        onClick = onClick
    ) {
        Icon(icon, contentDescription = title, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(26.dp))
        Spacer(Modifier.height(10.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
}
