package com.example

import android.app.Application
import com.example.core.datastore.SettingsDataStore
import com.example.core.security.CryptoManager
import com.example.data.local.VioDatabase
import com.example.data.repository.VioRepository
import com.example.domain.ai.AgentToolExecutor
import com.example.domain.ai.AiApiClient
import com.example.domain.ai.McpClient
import com.example.domain.files.StorageBridge
import com.example.domain.git.GitHubApiClient
import com.example.domain.git.GitManager
import com.example.domain.linux.PRootRuntime
import com.example.domain.linux.RootFSManager
import com.example.domain.terminal.TerminalSessionManager
import com.example.domain.userspace.UserspaceRuntime
import com.example.domain.userspace.VioPackageManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class AppContainer(app: Application) {
    val database: VioDatabase = VioDatabase.getInstance(app)
    val settingsStore = SettingsDataStore(app)
    val cryptoManager = CryptoManager()
    val repository = VioRepository(app, database, settingsStore, cryptoManager)
    val userspaceRuntime = UserspaceRuntime(app)
    val packageManager = VioPackageManager(app, userspaceRuntime)
    val rootFsManager = RootFSManager(app)
    val prootRuntime = PRootRuntime(app)
    val gitManager = GitManager()
    val terminalManager = TerminalSessionManager(app, userspaceRuntime, prootRuntime, packageManager, gitManager, repository)
    val storageBridge = StorageBridge(app)
    val gitHubApiClient = GitHubApiClient()
    val aiApiClient = AiApiClient()
    val mcpClient = McpClient()
    val agentToolExecutor = AgentToolExecutor(storageBridge, gitManager, mcpClient, repository, userspaceRuntime)
}

class VioTerminalApp : Application() {
    lateinit var container: AppContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        appScope.launch {
            container.userspaceRuntime.ensureUserspaceBootstrapped()
            container.repository.ensureSeeded()
        }
    }
}
