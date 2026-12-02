package com.example.ui.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.data.repository.CommandLibraryCatalog
import com.example.ui.components.AiQuickInstallSideDrawer
import com.example.ui.components.SideAiEdgeButton
import com.example.ui.screens.*
import com.example.ui.theme.LocalVioColors
import com.example.ui.theme.VioBackgroundContainer
import com.example.ui.theme.VioGlassCard
import com.example.ui.theme.VioTerminalTheme
import com.example.ui.viewmodel.AgentsViewModel
import com.example.ui.viewmodel.LinuxViewModel
import com.example.ui.viewmodel.MainViewModel
import com.example.ui.viewmodel.WorkspaceViewModel

object VioRoutes {
    const val HOME = "home"
    const val TERMINAL = "terminal"
    const val WORKSPACE = "workspace"
    const val AGENTS = "agents"
    const val LINUX = "linux"
    const val TUTORIALS = "tutorials"
    const val TOOLS = "tools"
    const val SETTINGS = "settings"
}

private data class NavDestinationItem(
    val route: String,
    val label: String,
    val icon: ImageVector
)

private val primaryDestinations = listOf(
    NavDestinationItem(VioRoutes.HOME, "Home", Icons.Filled.Home),
    NavDestinationItem(VioRoutes.TERMINAL, "Terminal", Icons.Filled.Terminal),
    NavDestinationItem(VioRoutes.WORKSPACE, "Workspace", Icons.Filled.Code),
    NavDestinationItem(VioRoutes.AGENTS, "Agents", Icons.Filled.SmartToy),
    NavDestinationItem(VioRoutes.LINUX, "Packages", Icons.Filled.Inventory2)
)

private data class PaletteAction(
    val title: String,
    val subtitle: String,
    val onTrigger: () -> Unit
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VioAppRoot(
    mainVm: MainViewModel,
    linuxVm: LinuxViewModel,
    workspaceVm: WorkspaceViewModel,
    agentsVm: AgentsViewModel
) {
    val settings by mainVm.settings.collectAsStateWithLifecycle()
    val diagnostics by mainVm.diagnostics.collectAsStateWithLifecycle()
    val userspaceDiag by mainVm.userspaceDiagnostics.collectAsStateWithLifecycle()
    val installedPackages by mainVm.installedPackages.collectAsStateWithLifecycle()
    val environments by mainVm.environments.collectAsStateWithLifecycle()
    val workspaces by mainVm.workspaces.collectAsStateWithLifecycle()
    val activeProject by workspaceVm.activeProject.collectAsStateWithLifecycle()
    val installedAgents by mainVm.installedAgents.collectAsStateWithLifecycle()
    val recentSessions by mainVm.terminalSessions.collectAsStateWithLifecycle()
    val snippets by mainVm.snippets.collectAsStateWithLifecycle()
    val tutorialProgress by mainVm.tutorialProgress.collectAsStateWithLifecycle()
    val auditLogs by mainVm.auditLogs.collectAsStateWithLifecycle()
    val projectAnalysis by mainVm.projectAnalysis.collectAsStateWithLifecycle()
    val enabledPlugins by mainVm.enabledPlugins.collectAsStateWithLifecycle()
    val statusMessage by mainVm.statusMessage.collectAsStateWithLifecycle()
    val errorExplanation by agentsVm.errorExplanation.collectAsStateWithLifecycle()
    val aiProfiles by agentsVm.aiProfiles.collectAsStateWithLifecycle()
    val lastSelectedToolId by agentsVm.lastSelectedToolId.collectAsStateWithLifecycle()
    val dockInstallProgress by agentsVm.dockInstallProgress.collectAsStateWithLifecycle()
    val dockInstallLogs by agentsVm.dockInstallLogs.collectAsStateWithLifecycle()
    val dockHealthStatus by agentsVm.dockHealthStatus.collectAsStateWithLifecycle()

    val isDark = when (settings.themeMode) {
        com.example.core.datastore.ThemeMode.DARK -> true
        com.example.core.datastore.ThemeMode.LIGHT -> false
        com.example.core.datastore.ThemeMode.SYSTEM -> androidx.compose.foundation.isSystemInDarkTheme()
    }
    val activeBg = if (isDark) settings.darkBackground else settings.lightBackground

    VioTerminalTheme(
        themeMode = settings.themeMode,
        hasCustomBackground = activeBg.uri.isNotBlank()
    ) {
        val navController = rememberNavController()
        val backEntry by navController.currentBackStackEntryAsState()
        val currentRoute = backEntry?.destination?.route ?: VioRoutes.HOME
        var showCommandPalette by remember { mutableStateOf(false) }
        var showAiQuickDock by remember { mutableStateOf(false) }
        BackHandler(enabled = showAiQuickDock) { showAiQuickDock = false }

        fun navigatePrimary(route: String) {
            navController.navigate(route) {
                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                launchSingleTop = true
                restoreState = true
            }
        }

        val snackbarHostState = remember { SnackbarHostState() }
        LaunchedEffect(statusMessage) {
            statusMessage?.let {
                snackbarHostState.showSnackbar(it)
                mainVm.clearStatusMessage()
            }
        }

        VioBackgroundContainer(bgConfig = activeBg) {
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val useRail = maxWidth >= 600.dp

                Row(modifier = Modifier.fillMaxSize()) {
                    if (useRail) {
                        NavigationRail(
                            containerColor = LocalVioColors.current.glassSurface,
                            modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.Start))
                        ) {
                            Spacer(Modifier.height(8.dp))
                            primaryDestinations.forEach { dest ->
                                NavigationRailItem(
                                    selected = currentRoute == dest.route,
                                    onClick = { navigatePrimary(dest.route) },
                                    icon = { Icon(dest.icon, contentDescription = dest.label) },
                                    label = { Text(dest.label) }
                                )
                            }
                        }
                    }

                    Scaffold(
                        containerColor = Color.Transparent,
                        snackbarHost = { SnackbarHost(snackbarHostState) },
                        topBar = {
                            TopAppBar(
                                colors = TopAppBarDefaults.topAppBarColors(
                                    containerColor = LocalVioColors.current.glassSurface.copy(alpha = 0.86f)
                                ),
                                title = {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = when (currentRoute) {
                                                VioRoutes.HOME -> "Vio Terminal"
                                                VioRoutes.TERMINAL -> "Terminal"
                                                VioRoutes.WORKSPACE -> "Workspace"
                                                VioRoutes.AGENTS -> "AI Agents"
                                                VioRoutes.LINUX -> "Userspace & pkg"
                                                VioRoutes.TUTORIALS -> "Tutorial Center"
                                                VioRoutes.TOOLS -> "Dev Tools"
                                                VioRoutes.SETTINGS -> "Settings"
                                                else -> "Vio Terminal"
                                            },
                                            style = MaterialTheme.typography.titleLarge,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                },
                                actions = {
                                    IconButton(
                                        onClick = { showCommandPalette = true },
                                        modifier = Modifier.testTag("command_palette_btn")
                                    ) {
                                        Icon(Icons.Filled.Search, contentDescription = "Command Palette")
                                    }
                                    IconButton(
                                        onClick = { navController.navigate(VioRoutes.TUTORIALS) { launchSingleTop = true } },
                                        modifier = Modifier.testTag("nav_tutorials_btn")
                                    ) {
                                        Icon(Icons.Filled.School, contentDescription = "Tutorial Center")
                                    }
                                    IconButton(
                                        onClick = { navController.navigate(VioRoutes.TOOLS) { launchSingleTop = true } },
                                        modifier = Modifier.testTag("nav_tools_btn")
                                    ) {
                                        Icon(Icons.Filled.Build, contentDescription = "Developer Tools")
                                    }
                                    IconButton(
                                        onClick = { navController.navigate(VioRoutes.SETTINGS) { launchSingleTop = true } },
                                        modifier = Modifier.testTag("nav_settings_btn")
                                    ) {
                                        Icon(Icons.Filled.Settings, contentDescription = "Settings")
                                    }
                                }
                            )
                        },
                        bottomBar = {
                            if (!useRail) {
                                NavigationBar(
                                    containerColor = LocalVioColors.current.glassSurface.copy(alpha = 0.92f),
                                    windowInsets = WindowInsets.navigationBars
                                ) {
                                    primaryDestinations.forEach { dest ->
                                        NavigationBarItem(
                                            selected = currentRoute == dest.route,
                                            onClick = { navigatePrimary(dest.route) },
                                            icon = { Icon(dest.icon, contentDescription = dest.label) },
                                            label = { Text(dest.label, maxLines = 1) },
                                            modifier = Modifier.testTag("nav_${dest.route}")
                                        )
                                    }
                                }
                            }
                        }
                    ) { innerPadding ->
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(innerPadding)
                        ) {
                            NavHost(
                                navController = navController,
                                startDestination = VioRoutes.HOME
                            ) {
                                composable(VioRoutes.HOME) {
                                    HomeScreen(
                                        settings = settings,
                                        userspaceDiag = userspaceDiag,
                                        installedPackages = installedPackages,
                                        environments = environments,
                                        workspaces = workspaces,
                                        installedAgents = installedAgents,
                                        recentSessions = recentSessions,
                                        rootFsManager = appContainerRootFs(mainVm),
                                        onNavigateTerminal = { navigatePrimary(VioRoutes.TERMINAL) },
                                        onNavigateWorkspace = { navigatePrimary(VioRoutes.WORKSPACE) },
                                        onNavigateAgents = { navigatePrimary(VioRoutes.AGENTS) },
                                        onNavigateUserspace = { navigatePrimary(VioRoutes.LINUX) },
                                        onNavigateTutorials = { navController.navigate(VioRoutes.TUTORIALS) },
                                        onNavigateTools = { navController.navigate(VioRoutes.TOOLS) },
                                        onOpenProject = { id -> workspaceVm.selectProject(id) },
                                        onQuickLaunchCommand = { cmd -> mainVm.launchCommandInNewTerminal(cmd) }
                                    )
                                }
                                composable(VioRoutes.TERMINAL) {
                                    TerminalScreen(
                                        terminalManager = mainVm.terminalManager,
                                        settings = settings,
                                        environments = environments,
                                        savedSessions = recentSessions,
                                        onFontSizeChange = mainVm::setTerminalFontSize,
                                        onSaveSnapshot = mainVm::saveSessionSnapshot,
                                        onExplainError = { stderr, code ->
                                            agentsVm.explainTerminalError(stderr, code, settings.offlineMode)
                                        }
                                    )
                                }
                                composable(VioRoutes.WORKSPACE) {
                                    WorkspaceScreen(
                                        vm = workspaceVm,
                                        settings = settings,
                                        onEditorFontSizeChange = mainVm::setEditorFontSize,
                                        onAutoSaveChange = mainVm::setEditorAutoSave
                                    )
                                }
                                composable(VioRoutes.AGENTS) {
                                    AgentsScreen(
                                        vm = agentsVm,
                                        activeProject = activeProject,
                                        settings = settings,
                                        onTryCommandInTerminal = { cmd ->
                                            mainVm.launchCommandInNewTerminal(cmd)
                                            navigatePrimary(VioRoutes.TERMINAL)
                                        }
                                    )
                                }
                                composable(VioRoutes.LINUX) {
                                    UserspaceManagerScreen(
                                        vm = linuxVm,
                                        rootFsManager = appContainerRootFs(mainVm),
                                        settings = settings,
                                        onSelectDefaultEnvironment = mainVm::setActiveDistro,
                                        onOpenInTerminal = { navigatePrimary(VioRoutes.TERMINAL) }
                                    )
                                }
                                composable(VioRoutes.TUTORIALS) {
                                    TutorialsScreen(
                                        progressList = tutorialProgress,
                                        onBack = { navController.popBackStack() },
                                        onUpdateProgress = mainVm::markTutorialLesson,
                                        onTryCommand = { cmd ->
                                            mainVm.launchCommandInNewTerminal(cmd)
                                            navigatePrimary(VioRoutes.TERMINAL)
                                        }
                                    )
                                }
                                composable(VioRoutes.TOOLS) {
                                    ToolsHubScreen(
                                        diagnostics = diagnostics,
                                        rootFsManager = appContainerRootFs(mainVm),
                                        terminalManager = mainVm.terminalManager,
                                        snippets = snippets,
                                        auditLogs = auditLogs,
                                        activeProject = activeProject,
                                        projectAnalysis = projectAnalysis,
                                        enabledPlugins = enabledPlugins,
                                        onBack = { navController.popBackStack() },
                                        onRunCommandInTerminal = { cmd ->
                                            mainVm.launchCommandInNewTerminal(cmd)
                                            navigatePrimary(VioRoutes.TERMINAL)
                                        },
                                        onAnalyzeProject = mainVm::runProjectAnalysis,
                                        onSaveSnippet = mainVm::saveSnippet,
                                        onDeleteSnippet = mainVm::deleteSnippet,
                                        onTogglePlugin = mainVm::togglePlugin,
                                        onClearAuditLogs = mainVm::clearAuditLogs,
                                        onExplainCustomError = { err ->
                                            agentsVm.explainTerminalError(err, null, settings.offlineMode)
                                        }
                                    )
                                }
                                composable(VioRoutes.SETTINGS) {
                                    SettingsScreen(
                                        settings = settings,
                                        onBack = { navController.popBackStack() },
                                        onThemeModeChange = mainVm::setThemeMode,
                                        onUpdateBackground = mainVm::updateBackground,
                                        onOfflineModeChange = mainVm::setOfflineMode,
                                        onRequireApprovalChange = mainVm::setRequireToolApproval,
                                        onExportConfig = mainVm::exportConfigBundle,
                                        onImportConfig = mainVm::importConfigBundle
                                    )
                                }
                            }

                            // Persistent Side AI Quick-Install Edge Button
                            SideAiEdgeButton(
                                onClick = { showAiQuickDock = true },
                                modifier = Modifier
                                    .align(Alignment.CenterEnd)
                                    .padding(top = 48.dp)
                            )
                        }
                    }
                }
            }

            AiQuickInstallSideDrawer(
                visible = showAiQuickDock,
                userspaceDiag = userspaceDiag,
                installedPackages = installedPackages,
                aiProfiles = aiProfiles,
                activeProject = activeProject,
                lastSelectedToolId = lastSelectedToolId,
                installProgress = dockInstallProgress,
                installLogs = dockInstallLogs,
                healthStatus = dockHealthStatus,
                onDismiss = { showAiQuickDock = false },
                onSelectTool = agentsVm::selectQuickTool,
                onSaveProviderConfig = agentsVm::saveQuickDockProfileConfig,
                onHealthCheck = agentsVm::runQuickDockHealthCheck,
                onInstallAndOpen = { tool, profileOverride ->
                    showAiQuickDock = false
                    agentsVm.installAndLaunchQuickTool(
                        tool = tool,
                        selectedProfileIdOverride = profileOverride,
                        onRunPkgInTerminal = { cmd ->
                            mainVm.launchCommandInNewTerminal(cmd)
                            navigatePrimary(VioRoutes.TERMINAL)
                        },
                        onOpened = {
                            navigatePrimary(VioRoutes.AGENTS)
                        }
                    )
                }
            )
        }

        // Command Palette Dialog
        if (showCommandPalette) {
            var query by remember { mutableStateOf("") }
            val actions = remember(snippets, environments, workspaces) {
                buildList {
                    add(PaletteAction("Open Terminal", "Launch or switch to interactive shell") { navigatePrimary(VioRoutes.TERMINAL) })
                    add(PaletteAction("New Terminal Session", "Start a fresh shell tab") { mainVm.launchCommandInNewTerminal(""); navigatePrimary(VioRoutes.TERMINAL) })
                    add(PaletteAction("Open Workspace & Code Editor", "Browse SAF/local files & edit code") { navigatePrimary(VioRoutes.WORKSPACE) })
                    add(PaletteAction("Open AI Agent Shell", "Chat with tool-calling coding model") { navigatePrimary(VioRoutes.AGENTS) })
                    add(PaletteAction("Linux Environment Manager", "Install/manage Debian, Ubuntu, Arch, Alpine") { navigatePrimary(VioRoutes.LINUX) })
                    add(PaletteAction("Tutorial Center", "Interactive Linux, Git, MCP & AI lessons") { navController.navigate(VioRoutes.TUTORIALS) })
                    add(PaletteAction("Developer Tools & Monitor", "Resource monitor, analyzer, snippets, audit log") { navController.navigate(VioRoutes.TOOLS) })
                    add(PaletteAction("Appearance & Custom Background", "Theme, custom background photo, import/export") { navController.navigate(VioRoutes.SETTINGS) })
                    snippets.forEach { s ->
                        add(PaletteAction("Run Snippet: ${s.title}", s.code) {
                            mainVm.launchCommandInNewTerminal(s.code)
                            navigatePrimary(VioRoutes.TERMINAL)
                        })
                    }
                    CommandLibraryCatalog.entries.forEach { c ->
                        add(PaletteAction("Command: ${c.command}", c.summary) {
                            mainVm.launchCommandInNewTerminal(c.example)
                            navigatePrimary(VioRoutes.TERMINAL)
                        })
                    }
                }
            }
            val filtered = actions.filter {
                query.isBlank() || it.title.contains(query, true) || it.subtitle.contains(query, true)
            }

            AlertDialog(
                onDismissRequest = { showCommandPalette = false },
                title = { Text("Command Palette") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            placeholder = { Text("Type action, command, or snippet...") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        LazyColumn(modifier = Modifier.heightIn(max = 300.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(filtered.take(20)) { act ->
                                VioGlassCard(
                                    cornerRadius = 12.dp,
                                    onClick = {
                                        showCommandPalette = false
                                        act.onTrigger()
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(act.title, style = MaterialTheme.typography.titleMedium)
                                    Text(act.subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showCommandPalette = false }) { Text("Close") }
                }
            )
        }

        // AI Error Explainer Modal
        errorExplanation?.let { explanation ->
            AlertDialog(
                onDismissRequest = agentsVm::dismissErrorExplanation,
                title = { Text("AI Error Explainer") },
                text = { Text(explanation, style = MaterialTheme.typography.bodyMedium) },
                confirmButton = {
                    TextButton(onClick = agentsVm::dismissErrorExplanation) { Text("Got it") }
                }
            )
        }
    }
}

@Composable
private fun appContainerRootFs(mainVm: MainViewModel): com.example.domain.linux.RootFSManager {
    val app = mainVm.getApplication<com.example.VioTerminalApp>()
    return app.container.rootFsManager
}
